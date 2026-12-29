package app.dotledger.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow
import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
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
        flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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

    // ---------- new SMS signal ----------

    private var newestSeen = -1L

    /** Accounts with an SMS entry since the last call, with its id. Bulk imports are not news. */
    fun newSmsEntries(txns: List<TxnEntity>): Map<Account, Long> {
        val newest = txns.maxOfOrNull { it.id } ?: return emptyMap()
        val fresh = if (newestSeen < 0) emptyList() else txns.filter { it.id > newestSeen && it.source == app.dotledger.data.TxnSource.SMS }
        newestSeen = maxOf(newestSeen, newest)
        return if (fresh.size > 3) emptyMap() else fresh.groupBy { it.acc() }.mapValues { (_, rows) -> rows.maxOf { it.id } }
    }

    // ---------- low-balance limits ----------

    private val _lowLimits = MutableStateFlow(readLimits())
    val lowLimits: StateFlow<Map<Account, Long>> = _lowLimits.asStateFlow()

    private fun readLimits() = Account.entries.associateWith { prefs.lowLimit(it) }

    fun setLowLimit(a: Account, paisa: Long) {
        prefs.setLowLimit(a, paisa)
        _lowLimits.value = readLimits()
        viewModelScope.launch { ledger.checkAlerts() }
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
            if (smsGranted && !importing && !refreshing) runCatching { ledger.syncRecent(getApplication<Application>().contentResolver) }
                .onSuccess { s ->
                    if (s.unread > 0) refreshMessage = "${s.unread} payment SMS need review"
                    else if (s.caught > 0) refreshMessage = "${s.caught} missed SMS added"
                }
            lastSync = prefs.lastSyncAt
            runCatching { ledger.checkAlerts() }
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

    var refreshing by mutableStateOf(false); private set
    var refreshTick by mutableStateOf(0); private set
    var refreshMessage by mutableStateOf<String?>(null); private set
    private var refreshJob:kotlinx.coroutines.Job?=null
    fun clearRefreshMessage(){refreshMessage=null}
    fun refresh() {
        if(refreshing)return
        refreshTick++
        refreshMessage=null
        if(!has(Manifest.permission.READ_SMS)){refreshMessage="Allow SMS access in Settings";return}
        if(!prefs.trackingEnabled){refreshMessage="SMS tracking is paused";return}
        if(importing){refreshMessage="Import in progress";return}
        refreshing=true
        refreshJob=viewModelScope.launch {
            try {
                val stats=ledger.syncRecent(getApplication<Application>().contentResolver)
                ledger.checkAlerts();duesRepo.sendDueReminders();DuesWidget.refresh(getApplication())
                lastSync=prefs.lastSyncAt
                refreshMessage=when {
                    stats.unread>0 -> "${stats.unread} payment SMS need review"
                    stats.added+stats.balances>0 -> "${stats.added+stats.balances} updates"
                    else -> "Up to date"
                }
            } catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){refreshMessage="Refresh failed. Try again."}
            finally{refreshing=false}
        }
    }

    // ---------- SMS import ----------

    var importing by mutableStateOf(false); private set
    var lastSync by mutableStateOf(0L); private set
    var importMsg by mutableStateOf<String?>(null); private set

    private var importJob:kotlinx.coroutines.Job?=null
    fun import(days: Int) {
        if (importing || refreshing || !smsGranted) return
        importing = true
        importMsg = "SCANNING…"
        val since = if (days <= 0) 0L else System.currentTimeMillis() - days * DAY_MS
        importJob=viewModelScope.launch {
            importMsg = try {
                ledger.resumeTracking(history = true)
                val s = ledger.importInbox(getApplication<Application>().contentResolver, since) { importMsg = "SCANNED $it…" }
                ledger.rebuild()
                "${s.added} NEW · ${s.balances} BALANCE · ${s.otp} OTP SKIPPED · ${s.unmatched} UNREAD OF ${s.scanned}"
            } catch (e:kotlinx.coroutines.CancellationException) { throw e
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

    var actionError by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    fun clearError(){actionError=null}
    private suspend fun action(block:suspend()->Unit):Boolean {
        if(busy) return false
        busy=true;actionError=null
        return try { block();ledger.checkAlerts();true }
        catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(e:Exception){actionError=if(e is IllegalArgumentException) e.message else "Couldn't save this change. Please try again.";false}
        finally{busy=false}
    }
    suspend fun loadEntry(id:Long):TxnEntity? = c.dao.txnById(id)
    suspend fun statementDescriptions(t:TxnEntity)=statementRepo.descriptions(t)
    suspend fun saveEntry(t:TxnEntity,remember:Boolean)=action{ledger.save(t,remember)}
    suspend fun deleteEntry(t:TxnEntity)=action{ledger.delete(t)}
    suspend fun createEntry(a:Account,d:Direction,amount:Long,category:String,note:String)=action{ledger.addManual(a,d,amount,category,note)}
    suspend fun saveDueEntry(d:DueEntity)=action{duesRepo.save(d)}
    suspend fun payDue(d:DueEntity)=action{duesRepo.markPaid(d)}
    suspend fun stopDueEntry(d:DueEntity)=action{duesRepo.stop(d)}
    fun setBalance(a:Account,amount:Long)=viewModelScope.launch { action{ledger.setBalance(a,amount)} }
    fun acceptSms(u:app.dotledger.data.UnmatchedEntity)=viewModelScope.launch {action{ledger.acceptSmsConflict(u)}}
    fun resumeTracking()=viewModelScope.launch { action{ledger.resumeTracking()} }
    private var backupSecret:CharArray?=null
    fun stageBackup(password:String){backupSecret?.fill('\u0000');backupSecret=password.toCharArray()}
    fun finishBackup(uri:Uri?,restore:Boolean) {
        val password=backupSecret;backupSecret=null
        if(uri==null||password==null){password?.fill('\u0000');if(uri!=null)actionError="The backup password was cleared. Please start again.";return}
        viewModelScope.launch {
            action {
                if(restore) { closeStatement();val n=c.backups.restore(getApplication<Application>().contentResolver,uri,password);_lowLimits.value=readLimits();DuesWidget.refresh(getApplication());importMsg="Restored $n records" }
                else { c.backups.export(getApplication<Application>().contentResolver,uri,password);importMsg="Encrypted backup saved" }
            }
            password.fill('\u0000')
        }
    }
    override fun onCleared(){backupSecret?.fill('\u0000');super.onCleared()}

    fun exportCsv(uri: Uri) = viewModelScope.launch {
        importMsg = runCatching { "EXPORTED ${ledger.exportCsv(getApplication<Application>().contentResolver, uri)} ROWS" }
            .getOrDefault("EXPORT FAILED")
    }

    fun eraseAll() = viewModelScope.launch {
        closeStatement()
        importJob?.cancel();importJob?.join()
        refreshJob?.cancel();refreshJob?.join()
        action { ledger.eraseAll();importMsg="Data erased. SMS tracking is paused; resume it when ready." }
    }

    fun setTheme(mode: String) {
        prefs.setTheme(mode)
        viewModelScope.launch { DuesWidget.refresh(getApplication()) }
    }

    // ---------- dues ----------

    // ---------- statement upload ----------

    sealed interface Stmt {
        data object Reading : Stmt
        data class NeedPassword(val uri: Uri, val wrong: Boolean) : Stmt
        data class PickAccount(val text: String) : Stmt
        data class Result(val account: Account, val statement: Statement, val recon: Recon, val appBalance: Long?) : Stmt
        data class Error(val message: String) : Stmt
    }

    var stmt by mutableStateOf<Stmt?>(null); private set
    var statementBusy by mutableStateOf(false); private set
    var statementNotice by mutableStateOf<String?>(null); private set

    private var statementJob:kotlinx.coroutines.Job?=null
    private var statementRequest=0
    fun closeStatement() { statementRequest++;statementJob?.cancel();stmt=null }

    fun openStatement(uri: Uri, password: String? = null) {
        statementJob?.cancel();val request=++statementRequest
        stmt = Stmt.Reading;statementNotice=null
        statementJob=viewModelScope.launch {
            val result = when (val r = statementRepo.read(getApplication<Application>().contentResolver, uri, password)) {
                StatementRepository.ReadResult.NeedsPassword -> Stmt.NeedPassword(uri, wrong = password != null)
                is StatementRepository.ReadResult.Failed -> Stmt.Error(r.reason)
                is StatementRepository.ReadResult.Ok -> {
                    val account = StatementParser.detectAccount(r.text)
                    if (account == null) Stmt.PickAccount(r.text) else safeReconcile(account, r.text)
                }
            }
            if(request==statementRequest) stmt=result
        }
    }

    fun chooseStatementAccount(a: Account) {
        val pick = stmt as? Stmt.PickAccount ?: return
        statementJob?.cancel();val request=++statementRequest
        stmt = Stmt.Reading
        statementJob=viewModelScope.launch { val result=safeReconcile(a,pick.text);if(request==statementRequest)stmt=result }
    }

    private suspend fun safeReconcile(a: Account, text: String): Stmt = try {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { reconcile(a, text) }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (e: Exception) { Stmt.Error(e.message ?: "Could not reconcile this statement") }

    private suspend fun reconcile(a: Account, text: String): Stmt {
        val statement = StatementParser.parse(text, a)
        if (statement.rows.isEmpty()) return Stmt.Error("No transactions found in this file")
        val appBalance = balances.value.filter { it.account == a.name }.maxByOrNull { it.timestamp }?.amount
        return Stmt.Result(a, statement, statementRepo.reconcile(a, statement), appBalance)
    }

    fun addMissing(a:Account,rows:List<StmtRow>)=viewModelScope.launch {
        val current=stmt as? Stmt.Result ?: return@launch
        if(statementBusy || busy){statementNotice="An update is running. Try again shortly.";return@launch}
        if(rows.isEmpty()){statementNotice="No importable rows selected";return@launch}
        val request=statementRequest;statementBusy=true;statementNotice=null
        try {
            val ok=action {
                val imported=statementRepo.addMissing(a,rows)
                val reviewed=statementRepo.review(a,current.statement.months)
                if(request==statementRequest) {
                    stmt=current.copy(recon=reviewed.copy(added=current.recon.added+imported.added))
                    statementNotice=when {
                        imported.skipped>0 -> "Added ${imported.added} · ${imported.skipped} already recorded. Remaining rows need review."
                        imported.added>0 -> "Added ${imported.added} ${if(imported.added==1) "entry" else "entries"}"
                        else -> "No new entries. The selected rows are already recorded."
                    }
                }
            }
            if(!ok&&request==statementRequest)statementNotice=actionError ?: "Couldn't add these rows. Please retry."
        } finally {statementBusy=false}
    }
    fun resolveConflict(a:Account,conflict:app.dotledger.statement.Discrepancy)=viewModelScope.launch {
        val current=stmt as? Stmt.Result ?: return@launch
        if(statementBusy||busy)return@launch
        val request=statementRequest;statementBusy=true;statementNotice=null
        try {
            val ok=action {
                statementRepo.resolve(a,conflict)
                val reviewed=statementRepo.review(a,current.statement.months)
                if(request==statementRequest){stmt=current.copy(recon=reviewed.copy(added=current.recon.added));statementNotice="Statement values applied"}
            }
            if(!ok&&request==statementRequest)statementNotice=actionError ?: "Couldn't apply this change"
        } finally{statementBusy=false}
    }

    companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L

        /** Bump when stored data needs a rebuild after an update. */
        const val DATA_VERSION = 11
        const val UPGRADE_IMPORT_DAYS = 365L
    }
}
