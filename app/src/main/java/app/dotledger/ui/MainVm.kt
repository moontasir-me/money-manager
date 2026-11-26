package app.dotledger.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.dotledger.LedgerApp
import app.dotledger.data.DueEntity
import app.dotledger.data.Repo
import app.dotledger.statement.Recon
import app.dotledger.statement.Statement
import app.dotledger.statement.StatementParser
import app.dotledger.statement.StmtRow
import app.dotledger.data.TxnEntity
import app.dotledger.notify.Notifier
import app.dotledger.model.Account
import app.dotledger.model.Direction
import app.dotledger.sms.SmsParser
import app.dotledger.sms.Ussd
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainVm(app: Application) : AndroidViewModel(app) {
    val repo = (app as LedgerApp).repo
    val prefs = repo.prefs

    val txns = repo.dao.observeTxns().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val balances = repo.dao.observeLatestBalances().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val unmatched = repo.dao.observeUnmatched().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val dues = repo.dao.observeActiveDues().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allBalances = repo.dao.observeAllBalances().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val statements = repo.dao.observeStatements().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Bumped when low-balance limits change so screens re-read them. */
    var limitsVersion by mutableStateOf(0); private set
    fun lowLimit(a: Account) = prefs.lowLimit(a)
    fun setLowLimit(a: Account, paisa: Long) { prefs.setLowLimit(a, paisa); limitsVersion++ }

    // ---------- statement upload flow ----------
    sealed interface Stmt {
        data object Reading : Stmt
        data class NeedPassword(val uri: Uri, val wrong: Boolean) : Stmt
        data class PickAccount(val text: String) : Stmt
        data class Result(val account: Account, val statement: Statement, val recon: Recon, val appBalance: Long?) : Stmt
        data class Error(val message: String) : Stmt
    }
    var stmt by mutableStateOf<Stmt?>(null); private set
    fun closeStatement() { stmt = null }

    fun openStatement(uri: Uri, password: String? = null) {
        stmt = Stmt.Reading
        viewModelScope.launch {
            when (val r = repo.readStatement(getApplication<Application>().contentResolver, uri, password)) {
                is Repo.ReadResult.NeedsPassword -> stmt = Stmt.NeedPassword(uri, wrong = password != null)
                is Repo.ReadResult.Failed -> stmt = Stmt.Error(r.reason)
                is Repo.ReadResult.Ok -> {
                    val acc = StatementParser.detectAccount(r.text)
                    if (acc == null) stmt = Stmt.PickAccount(r.text) else runReconcile(acc, r.text)
                }
            }
        }
    }

    fun chooseStatementAccount(a: Account) {
        val s = stmt as? Stmt.PickAccount ?: return
        stmt = Stmt.Reading
        viewModelScope.launch { runReconcile(a, s.text) }
    }

    private suspend fun runReconcile(a: Account, text: String) {
        val st = StatementParser.parse(text, a)
        if (st.rows.isEmpty()) { stmt = Stmt.Error("No transactions found in this file"); return }
        val appBal = balances.value.filter { it.account == a.name }.maxByOrNull { it.timestamp }?.amount
        stmt = Stmt.Result(a, st, repo.reconcile(a, st), appBal)
    }

    fun addMissing(a: Account, rows: List<StmtRow>) = viewModelScope.launch {
        repo.addFromStatement(a, rows)
        (stmt as? Stmt.Result)?.let { s -> stmt = s.copy(recon = s.recon.copy(matched = s.recon.matched + rows.size, missing = s.recon.missing - rows.toSet())) }
    }
    var notifGranted by mutableStateOf(true); private set

    var smsGranted by mutableStateOf(false); private set
    var phoneGranted by mutableStateOf(false); private set
    var importing by mutableStateOf(false); private set
    var importMsg by mutableStateOf<String?>(null); private set
    var phoneMsg by mutableStateOf<String?>(null); private set
    var sims by mutableStateOf<List<Ussd.Sim>>(emptyList()); private set

    private fun has(p: String) = ContextCompat.checkSelfPermission(getApplication(), p) == PackageManager.PERMISSION_GRANTED

    fun refreshPermissions() {
        smsGranted = has(Manifest.permission.READ_SMS) && has(Manifest.permission.RECEIVE_SMS)
        phoneGranted = has(Manifest.permission.CALL_PHONE) && has(Manifest.permission.READ_PHONE_STATE)
        notifGranted = Notifier.allowed(getApplication())
        viewModelScope.launch { runCatching { repo.checkDues() }; runCatching { repo.checkStatementReminder() } }
        if (phoneGranted) {
            sims = Ussd.sims(getApplication())
            // First time: pick SIM 1 and its operator's balance code.
            if (prefs.simSubId < 0 || sims.none { it.subId == prefs.simSubId }) sims.firstOrNull()?.let { selectSim(it) }
        }
    }

    fun selectSim(s: Ussd.Sim) {
        prefs.simSubId = s.subId
        Ussd.codeFor(s.carrier)?.let { prefs.ussdCode = it }
    }

    fun import(days: Int) {
        if (importing || !smsGranted) return
        importing = true
        importMsg = "SCANNING…"
        val since = if (days <= 0) 0L else System.currentTimeMillis() - days * 86_400_000L
        viewModelScope.launch {
            try {
                val s = repo.importInbox(getApplication<Application>().contentResolver, since) { n -> importMsg = "SCANNED $n…" }
                importMsg = "${s.added} NEW · ${s.balances} BALANCE · ${s.otp} OTP SKIPPED · ${s.unmatched} UNREAD OF ${s.scanned}"
            } catch (e: Exception) {
                importMsg = "IMPORT FAILED: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                importing = false
            }
        }
    }

    fun reprocess() = viewModelScope.launch {
        val n = repo.reprocessUnmatched()
        importMsg = "$n RECOVERED FROM UNRECOGNISED"
    }

    fun clearUnmatched() = viewModelScope.launch { repo.dao.clearUnmatched() }

    fun checkPhoneBalance() {
        val code = prefs.ussdCode.trim()
        if (code.isEmpty()) { phoneMsg = "SET A USSD CODE IN SETUP"; return }
        phoneMsg = "ASKING OPERATOR…"
        Ussd.request(getApplication(), prefs.simSubId, code) { resp ->
            if (resp == null) {
                phoneMsg = "NO REPLY · TRY $code IN DIALER"
                return@request
            }
            prefs.lastUssd = resp
            val bal = SmsParser.parseUssd(resp)
            if (bal == null) {
                phoneMsg = "REPLY HAD NO BALANCE"
            } else {
                val now = System.currentTimeMillis()
                viewModelScope.launch { repo.addBalance(Account.PHONE, bal, now, "ussd:$now") }
                phoneMsg = "UPDATED"
            }
        }
    }

    fun save(t: TxnEntity, remember: Boolean) = viewModelScope.launch { repo.save(t, remember) }
    fun delete(t: TxnEntity) = viewModelScope.launch { repo.delete(t) }
    fun addManual(a: Account, d: Direction, amount: Long, cat: String, note: String) =
        viewModelScope.launch { repo.addManual(a, d, amount, cat, note, System.currentTimeMillis()) }

    fun exportCsv(uri: Uri) = viewModelScope.launch {
        importMsg = try {
            "EXPORTED ${repo.exportCsv(getApplication<Application>().contentResolver, uri)} ROWS"
        } catch (e: Exception) {
            "EXPORT FAILED"
        }
    }

    fun setTheme(mode: String) {
        prefs.setTheme(mode)
        viewModelScope.launch { runCatching { app.dotledger.widget.DuesWidget.refresh(getApplication()) } }
    }

    fun saveDue(d: DueEntity) = viewModelScope.launch { repo.saveDue(d) }
    fun markDuePaid(d: DueEntity) = viewModelScope.launch { repo.markDuePaid(d) }
    fun stopDue(d: DueEntity) = viewModelScope.launch { repo.saveDue(d.copy(active = false)) }

    fun eraseAll() = viewModelScope.launch { repo.eraseAll(); importMsg = "ALL DATA ERASED" }
}
