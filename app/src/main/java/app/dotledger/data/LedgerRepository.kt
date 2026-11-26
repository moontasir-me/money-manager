package app.dotledger.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.sms.Categorizer
import app.dotledger.sms.DpsSms
import app.dotledger.sms.ParseResult
import app.dotledger.sms.SmsParser
import app.dotledger.sms.SmsTime
import app.dotledger.sms.TxnTag
import app.dotledger.widget.DuesWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What happened to one SMS. */
enum class Outcome { IGNORED, OTP, UNMATCHED, BALANCE, ADDED, DUPLICATE, DUE }

data class ImportStats(val scanned: Int, val added: Int, val balances: Int, val otp: Int, val unmatched: Int)

/** Transactions and balances: SMS ingestion, inbox import, manual entries, edits and export. */
class LedgerRepository(
    private val context: Context,
    private val dao: LedgerDao,
    private val prefs: Prefs,
    private val dues: DuesRepository,
) {
    private val lock = Mutex()

    /** The same SMS from the live receiver and the inbox import must produce the same key. */
    private fun keyFor(account: Account, body: String) =
        Util.sha1(account.name + "|" + body.replace(WHITESPACE, " ").trim())

    /**
     * Parses and stores one SMS. Duplicates are ignored, OTPs are dropped without a trace.
     * [receivedAt] is when the phone got it; [live] means it just arrived, so confirmation notifications are shown.
     */
    suspend fun ingest(sender: String, body: String, receivedAt: Long, live: Boolean = false): Outcome {
        val outcome = lock.withLock { ingestLocked(sender, body, receivedAt, live) }
        if (outcome == Outcome.ADDED || outcome == Outcome.DUE) DuesWidget.refresh(context)
        return outcome
    }

    private suspend fun ingestLocked(sender: String, body: String, receivedAt: Long, live: Boolean): Outcome {
        // When it happened (written in the SMS) orders entries and balances; when it arrived is kept too.
        val timestamp = SmsTime.eventTime(body, receivedAt)
        // A DPS provider's own SMS (IDLC installment / maturity), recognised by content whatever the sender.
        val dps = if (SmsParser.isOtp(body)) null else DpsSms.parse(body)
        if (dps != null) {
            val key = "dps:" + Util.sha1(body.replace(WHITESPACE, " ").trim())
            if (!dues.addDpsEvent(dps, key, timestamp)) return Outcome.DUPLICATE
            dues.onDpsActivity(dps.provider, dao.allTxns(), live)
            return Outcome.DUE
        }
        return when (val r = SmsParser.parse(sender, body, prefs.senderMap())) {
            ParseResult.NotTracked -> Outcome.IGNORED
            ParseResult.Otp -> Outcome.OTP

            is ParseResult.Unmatched -> {
                // Keep for pattern tuning, but never anything that even mentions an OTP.
                if (!SmsParser.mentionsOtp(body)) {
                    dao.insertUnmatched(
                        UnmatchedEntity(
                            account = r.account.name, sender = sender, body = body, timestamp = timestamp,
                            dedupeKey = "u:" + keyFor(r.account, body),
                        ),
                    )
                    dao.trimUnmatched()
                }
                Outcome.UNMATCHED
            }

            is ParseResult.LoanNotice -> {
                val key = keyFor(r.account, body)
                dao.deleteUnmatched("u:$key")
                if (dues.addLoan(r, key, timestamp, live)) Outcome.DUE else Outcome.DUPLICATE
            }

            is ParseResult.BalanceOnly -> {
                val key = keyFor(r.account, body)
                dao.deleteUnmatched("u:$key")
                // The same balance text can repeat on another day; a 10-minute bucket still
                // collapses the receiver copy and the inbox copy of one message.
                val id = dao.insertBalance(
                    BalanceEntity(
                        account = r.account.name, amount = r.balance, timestamp = timestamp,
                        dedupeKey = "b:$key:${receivedAt / BALANCE_BUCKET_MS}",
                    ),
                )
                if (id == -1L) Outcome.DUPLICATE else Outcome.BALANCE
            }

            is ParseResult.Transaction -> {
                val key = keyFor(r.account, body)
                dao.deleteUnmatched("u:$key")
                val category = Categorizer.categorize(r.account, r.direction, body, r.counterparty, rules(), r.tag)
                // Already added from a statement (same TrxID)? Upgrade that row with the SMS details.
                val fromStatement = r.trxId?.let { dao.txnByTrxId(r.account.name, it) }?.takeIf { it.source == TxnSource.STATEMENT }
                if (fromStatement != null) {
                    dao.updateTxn(
                        fromStatement.copy(
                            fee = r.fee, balanceAfter = r.balance, counterparty = r.counterparty ?: fromStatement.counterparty,
                            category = if (fromStatement.categoryLocked) fromStatement.category else category,
                            timestamp = timestamp, receivedAt = receivedAt, source = TxnSource.SMS, sender = sender, body = body,
                        ),
                    )
                    r.balance?.let { addBalance(r.account, it, timestamp, "t:$key") }
                    return Outcome.ADDED
                }
                val id = dao.insertTxn(
                    TxnEntity(
                        account = r.account.name, direction = r.direction.name, amount = r.amount, fee = r.fee,
                        balanceAfter = r.balance, counterparty = r.counterparty, trxId = r.trxId,
                        category = category, timestamp = timestamp, receivedAt = receivedAt, source = TxnSource.SMS,
                        sender = sender, body = body, dedupeKey = key,
                    ),
                )
                if (id == -1L) {
                    Outcome.DUPLICATE
                } else {
                    r.balance?.let { addBalance(r.account, it, timestamp, "t:$key") }
                    when (r.tag) {
                        TxnTag.DPS -> dues.onDpsActivity(DpsSms.providerOf(r.counterparty ?: "DPS"), dao.allTxns(), live)
                        TxnTag.LOAN_REPAY -> dues.recordLoanRepayment(r.amount, timestamp, live)
                        TxnTag.LOAN_IN, null -> Unit
                    }
                    Outcome.ADDED
                }
            }
        }
    }

    private suspend fun rules(): Map<String, String> = dao.rules().associate { it.keyword to it.category }

    /**
     * Re-reads every stored SMS and statement row with the current parser, then recomputes
     * own-account transfers, loans and DPS. Fixes data recorded by older versions; user-set
     * categories are kept.
     */
    suspend fun rebuild() {
        lock.withLock {
            val rules = rules()
            val senders = prefs.senderMap()
            val changed = mutableListOf<TxnEntity>()
            for (t in dao.allTxns()) {
                val body = t.body ?: continue
                val direction = if (t.direction == Direction.OUT.name) Direction.OUT else Direction.IN
                when (t.source) {
                    TxnSource.SMS -> when (val r = SmsParser.parse(t.sender.orEmpty(), body, senders)) {
                        // Older versions stored loan notices as income.
                        is ParseResult.LoanNotice -> {
                            dao.softDelete(t.id)
                            dao.deleteBalance("t:" + t.dedupeKey)
                            dues.addLoan(r, t.dedupeKey, t.timestamp, live = false)
                        }
                        is ParseResult.Transaction -> {
                            val received = t.receivedAt.takeIf { it > 0 } ?: t.timestamp
                            val time = SmsTime.eventTime(body, received)
                            val category = if (t.categoryLocked) t.category
                            else Categorizer.categorize(r.account, r.direction, body, r.counterparty, rules, r.tag)
                            if (category != t.category || time != t.timestamp || received != t.receivedAt) {
                                changed += t.copy(category = category, timestamp = time, receivedAt = received)
                                if (time != t.timestamp) dao.retimeBalance("t:" + t.dedupeKey, time)
                            }
                        }
                        else -> Unit
                    }
                    TxnSource.STATEMENT -> if (!t.categoryLocked) {
                        val tag = SmsParser.tagFor(direction, body)
                        val category = Categorizer.categorize(t.acc(), direction, body, t.counterparty, rules, tag)
                        if (category != t.category) changed += t.copy(category = category)
                    }
                }
            }
            dao.updateTxns(changed)

            val current = dao.allTxns()
            val transfers = TransferPairing.selfTransferIds(current)
            dao.updateTxns(current.filter { it.id in transfers && it.category != Categories.SELF_TRANSFER }
                .map { it.copy(category = Categories.SELF_TRANSFER) })

            dues.rebuild(dao.allTxns())
        }
        DuesWidget.refresh(context)
    }

    private fun TxnEntity.acc(): Account = Account.of(account)

    /** Reads past SMS from the inbox, oldest first. Safe to repeat. */
    suspend fun importInbox(resolver: ContentResolver, sinceMs: Long, onProgress: (Int) -> Unit): ImportStats =
        withContext(Dispatchers.IO) {
            var scanned = 0
            var added = 0
            var balances = 0
            var otp = 0
            var unmatched = 0
            resolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?", arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} ASC",
            )?.use { c ->
                val iAddress = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                while (c.moveToNext()) {
                    scanned++
                    val address = c.getString(iAddress) ?: continue
                    val body = c.getString(iBody) ?: continue
                    when (ingest(address, body, c.getLong(iDate))) {
                        Outcome.ADDED -> added++
                        Outcome.BALANCE, Outcome.DUE -> balances++
                        Outcome.OTP -> otp++
                        Outcome.UNMATCHED -> unmatched++
                        Outcome.IGNORED, Outcome.DUPLICATE -> Unit
                    }
                    if (scanned % 50 == 0) onProgress(scanned)
                }
            }
            ImportStats(scanned, added, balances, otp, unmatched)
        }

    /**
     * Catches SMS the live receiver missed (battery savers can block it): re-reads the inbox from
     * a little before the last sync. Cheap, because known messages are skipped as duplicates.
     */
    suspend fun syncRecent(resolver: ContentResolver): ImportStats {
        val now = System.currentTimeMillis()
        val last = prefs.lastSyncAt
        val since = if (last > 0) last - SYNC_OVERLAP_MS else now - FIRST_SYNC_MS
        val stats = importInbox(resolver, since) {}
        prefs.lastSyncAt = now
        return stats
    }

    /** Re-runs the parser over stored unrecognised SMS (after sender or parser changes). */
    suspend fun reprocessUnmatched(): Int {
        var recovered = 0
        for (u in dao.allUnmatched()) {
            when (ingest(u.sender, u.body, u.timestamp)) {
                Outcome.ADDED, Outcome.BALANCE, Outcome.DUE, Outcome.DUPLICATE -> recovered++
                Outcome.IGNORED, Outcome.OTP -> dao.deleteUnmatched(u.dedupeKey)
                Outcome.UNMATCHED -> Unit
            }
        }
        return recovered
    }

    suspend fun addBalance(account: Account, amount: Long, timestamp: Long, key: String) {
        dao.insertBalance(BalanceEntity(account = account.name, amount = amount, timestamp = timestamp, dedupeKey = key))
    }

    suspend fun addManual(account: Account, direction: Direction, amount: Long, category: String, note: String?) {
        val text = note?.ifBlank { null }
        dao.insertTxn(
            TxnEntity(
                account = account.name, direction = direction.name, amount = amount, category = category,
                note = text, counterparty = text, timestamp = System.currentTimeMillis(),
                source = TxnSource.MANUAL, dedupeKey = "m:${System.nanoTime()}:$amount",
            ),
        )
    }

    /** Saves edits from the user; their category is locked against rebuilds. */
    suspend fun save(t: TxnEntity, rememberRule: Boolean) {
        dao.updateTxn(t.copy(categoryLocked = true))
        val counterparty = t.counterparty?.trim()?.lowercase()
        if (rememberRule && !counterparty.isNullOrEmpty()) {
            dao.upsertRule(RuleEntity(counterparty, t.category))
            dao.recategorize(counterparty, t.category)
        }
    }

    /** Soft delete, so a later re-import never brings the entry back. */
    suspend fun delete(t: TxnEntity) {
        dao.softDelete(t.id)
        dao.deleteBalance("t:" + t.dedupeKey)
    }

    suspend fun clearUnmatched() = dao.clearUnmatched()

    suspend fun eraseAll() {
        dao.clearTxns()
        dao.clearBalances()
        dao.clearUnmatched()
        dao.clearRules()
        dao.clearDues()
        dao.clearStatements()
        dao.clearDpsEvents()
        DuesWidget.refresh(context)
    }

    suspend fun exportCsv(resolver: ContentResolver, uri: Uri): Int = withContext(Dispatchers.IO) {
        val rows = dao.allTxns()
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        fun esc(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"") + "\""
        fun tk(p: Long) = "%d.%02d".format(p / 100, p % 100)
        resolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
            w.write("date,account,direction,amount,fee,balance_after,category,counterparty,trx_id,note,source\n")
            for (t in rows) {
                val cells = listOf(
                    fmt.format(Instant.ofEpochMilli(t.timestamp)), t.account, t.direction, tk(t.amount), tk(t.fee),
                    t.balanceAfter?.let(::tk).orEmpty(), esc(t.category), esc(t.counterparty), t.trxId.orEmpty(),
                    esc(t.note), t.source,
                )
                w.write(cells.joinToString(",") + "\n")
            }
        }
        rows.size
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        const val BALANCE_BUCKET_MS = 10 * 60 * 1000L
        const val SYNC_OVERLAP_MS = 2 * 24 * 60 * 60 * 1000L
        const val FIRST_SYNC_MS = 3 * 24 * 60 * 60 * 1000L
    }
}
