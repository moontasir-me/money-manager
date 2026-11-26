package app.dotledger.ui

import kotlinx.coroutines.flow.Flow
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
import app.dotledger.container
import app.dotledger.data.DueEntity
import app.dotledger.data.StatementRepository
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.sms.SmsParser
import app.dotledger.sms.Ussd
import app.dotledger.statement.Recon
import app.dotledger.statement.Statement
import app.dotledger.statement.StatementParser
import app.dotledger.statement.StmtRow
import app.dotledger.widget.DuesWidget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Single screen-level ViewModel: exposes data streams and runs user actions. */
class MainVm(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    private val ledger = c.ledger
    private val duesRepo = c.dues
    private val statementRepo = c.statements
    val prefs = c.prefs

    private fun <T> stream(flow: Flow<List<T>>) =
        flow.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val txns = stream(c.dao.observeTxns())
    val balances = stream(c.dao.observeLatestBalances())
    val allBalances = stream(c.dao.observeAllBalances())
    val unmatched = stream(c.dao.observeUnmatched())
    val dues = stream(c.dao.observeActiveDues())
    val statements = stream(c.dao.observeStatements())

    init {
        // One-time repair of data recorded by older versions (loan notices as income,
        // repayments never applied, own transfers counted twice).
        if (prefs.rebuiltFor < DATA_VERSION) {
            viewModelScope.launch {
                runCatching {
                    // DPS provider SMS (IDLC) were never stored before, so read the inbox again first.
                    if (has(Manifest.permission.READ_SMS)) {
                        val since = System.currentTimeMillis() - UPGRADE_IMPORT_DAYS * DAY_MS
                        ledger.importInbox(getApplication<Application>().contentResolver, since) {}
                    }
                    ledger.rebuild()
                }.onSuccess { prefs.rebuiltFor = DATA_VERSION }
            }
        }
    }

    // ---------- low-balance limits ----------

    private val _lowLimits = MutableStateFlow(readLimits())
    val lowLimits: StateFlow<Map<Account, Long>> = _lowLimits.asStateFlow()

    private fun readLimits() = Account.smsAccounts.associateWith { prefs.lowLimit(it) }

    fun setLowLimit(a: Account, paisa: Long) {
        prefs.setLowLimit(a, paisa)
        _lowLimits.value = readLimits()
    }

    // ---------- permissions ----------

    var smsGranted by mutableStateOf(false); private set
    var phoneGranted by mutableStateOf(false); private set
    var notifGranted by mutableStateOf(true); private set
    var sims by mutableStateOf<List<Ussd.Sim>>(emptyList()); private set

    private fun has(p: String) = ContextCompat.checkSelfPermission(getApplication(), p) == PackageManager.PERMISSION_GRANTED

    /** Called on every resume: refresh permission state and catch up on reminders. */
    fun onResume() {
        smsGranted = has(Manifest.permission.READ_SMS) && has(Manifest.permission.RECEIVE_SMS)
        phoneGranted = has(Manifest.permission.CALL_PHONE) && has(Manifest.permission.READ_PHONE_STATE)
        notifGranted = Notifier.allowed(getApplication())
        viewModelScope.launch {
            if (smsGranted && !importing) runCatching { ledger.syncRecent(getApplication<Application>().contentResolver) }
            lastSync = prefs.lastSyncAt
            runCatching { duesRepo.sendDueReminders() }
            runCatching { statementRepo.sendMonthlySummary() }
            runCatching { statementRepo.sendMonthlyReminder() }
        }
        if (phoneGranted) {
            sims = Ussd.sims(getApplication())
            // First time: pick SIM 1 and its operator's balance code.
            if (sims.none { it.subId == prefs.simSubId }) sims.firstOrNull()?.let(::selectSim)
        }
    }

    // ---------- SMS import ----------

    var importing by mutableStateOf(false); private set
    var lastSync by mutableStateOf(0L); private set
    var importMsg by mutableStateOf<String?>(null); private set

    fun import(days: Int) {
        if (importing || !smsGranted) return
        importing = true
        importMsg = "SCANNING…"
        val since = if (days <= 0) 0L else System.currentTimeMillis() - days * DAY_MS
        viewModelScope.launch {
            importMsg = try {
                val s = ledger.importInbox(getApplication<Application>().contentResolver, since) { importMsg = "SCANNED $it…" }
                ledger.rebuild()
                "${s.added} NEW · ${s.balances} BALANCE · ${s.otp} OTP SKIPPED · ${s.unmatched} UNREAD OF ${s.scanned}"
            } catch (e: Exception) {
                "IMPORT FAILED: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                importing = false
            }
        }
    }

    fun reprocess() = viewModelScope.launch {
        val recovered = ledger.reprocessUnmatched()
        ledger.rebuild()
        importMsg = "$recovered RECOVERED"
    }
    fun clearUnmatched() = viewModelScope.launch { ledger.clearUnmatched() }

    /** Re-reads all stored entries with the current rules (loans, DPS, transfers, categories). */
    fun rebuild() = viewModelScope.launch {
        importMsg = "CHECKING…"
        importMsg = runCatching { ledger.rebuild() }.fold({ "ALL ENTRIES RE-CHECKED" }, { "CHECK FAILED" })
    }

    // ---------- phone balance (USSD) ----------

    var phoneMsg by mutableStateOf<String?>(null); private set

    fun selectSim(s: Ussd.Sim) {
        prefs.simSubId = s.subId
        Ussd.codeFor(s.carrier)?.let { prefs.ussdCode = it }
    }

    fun checkPhoneBalance() {
        val code = prefs.ussdCode.trim()
        if (code.isEmpty()) {
            phoneMsg = "SET A USSD CODE IN SETUP"
            return
        }
        phoneMsg = "ASKING OPERATOR…"
        Ussd.request(getApplication(), prefs.simSubId, code) { reply ->
            val balance = reply?.let(SmsParser::parseUssd)
            phoneMsg = when {
                reply == null -> "NO REPLY · TRY $code IN DIALER"
                balance == null -> "REPLY HAD NO BALANCE"
                else -> {
                    val now = System.currentTimeMillis()
                    viewModelScope.launch { ledger.addBalance(Account.PHONE, balance, now, "ussd:$now") }
                    "UPDATED"
                }
            }
        }
    }

    // ---------- entries ----------

    fun save(t: TxnEntity, remember: Boolean) = viewModelScope.launch { ledger.save(t, remember) }
    fun delete(t: TxnEntity) = viewModelScope.launch { ledger.delete(t) }
    fun addManual(a: Account, d: Direction, amount: Long, category: String, note: String) =
        viewModelScope.launch { ledger.addManual(a, d, amount, category, note) }

    fun exportCsv(uri: Uri) = viewModelScope.launch {
        importMsg = runCatching { "EXPORTED ${ledger.exportCsv(getApplication<Application>().contentResolver, uri)} ROWS" }
            .getOrDefault("EXPORT FAILED")
    }

    fun eraseAll() = viewModelScope.launch {
        ledger.eraseAll()
        importMsg = "ALL DATA ERASED"
    }

    fun setTheme(mode: String) {
        prefs.setTheme(mode)
        viewModelScope.launch { DuesWidget.refresh(getApplication()) }
    }

    // ---------- dues ----------

    fun saveDue(d: DueEntity) = viewModelScope.launch { duesRepo.save(d) }
    fun markDuePaid(d: DueEntity) = viewModelScope.launch { duesRepo.markPaid(d) }
    fun stopDue(d: DueEntity) = viewModelScope.launch { duesRepo.stop(d) }

    // ---------- statement upload ----------

    sealed interface Stmt {
        data object Reading : Stmt
        data class NeedPassword(val uri: Uri, val wrong: Boolean) : Stmt
        data class PickAccount(val text: String) : Stmt
        data class Result(val account: Account, val statement: Statement, val recon: Recon, val appBalance: Long?) : Stmt
        data class Error(val message: String) : Stmt
    }

    var stmt by mutableStateOf<Stmt?>(null); private set

    fun closeStatement() {
        stmt = null
    }

    fun openStatement(uri: Uri, password: String? = null) {
        stmt = Stmt.Reading
        viewModelScope.launch {
            stmt = when (val r = statementRepo.read(getApplication<Application>().contentResolver, uri, password)) {
                StatementRepository.ReadResult.NeedsPassword -> Stmt.NeedPassword(uri, wrong = password != null)
                is StatementRepository.ReadResult.Failed -> Stmt.Error(r.reason)
                is StatementRepository.ReadResult.Ok -> {
                    val account = StatementParser.detectAccount(r.text)
                    if (account == null) Stmt.PickAccount(r.text) else reconcile(account, r.text)
                }
            }
        }
    }

    fun chooseStatementAccount(a: Account) {
        val pick = stmt as? Stmt.PickAccount ?: return
        stmt = Stmt.Reading
        viewModelScope.launch { stmt = reconcile(a, pick.text) }
    }

    private suspend fun reconcile(a: Account, text: String): Stmt {
        val statement = StatementParser.parse(text, a)
        if (statement.rows.isEmpty()) return Stmt.Error("No transactions found in this file")
        val appBalance = balances.value.filter { it.account == a.name }.maxByOrNull { it.timestamp }?.amount
        return Stmt.Result(a, statement, statementRepo.reconcile(a, statement), appBalance)
    }

    fun addMissing(a: Account, rows: List<StmtRow>) = viewModelScope.launch {
        statementRepo.addMissing(a, rows)
        (stmt as? Stmt.Result)?.let { s ->
            val recon = s.recon.copy(matched = s.recon.matched + rows.size, missing = s.recon.missing - rows.toSet())
            stmt = s.copy(recon = recon)
        }
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L

        /** Bump when stored data needs a rebuild after an update. */
        const val DATA_VERSION = 6
        const val UPGRADE_IMPORT_DAYS = 365L
    }
}
