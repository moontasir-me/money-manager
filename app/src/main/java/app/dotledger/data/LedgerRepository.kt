package app.dotledger.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.sms.Categorizer
import app.dotledger.sms.DpsSms
import app.dotledger.sms.ParseResult
import app.dotledger.sms.SmsParser
import app.dotledger.sms.SmsTime
import app.dotledger.sms.TxnTag
import app.dotledger.widget.DuesWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What happened to one SMS. */
enum class Outcome { IGNORED, OTP, UNMATCHED, BALANCE, ADDED, DUPLICATE, DUE }

data class ImportStats(
    val scanned: Int, val added: Int, val balances: Int, val otp: Int, val unmatched: Int,
    /** Entries the live receiver had missed. */
    val caught: Int = 0,
    /** New payment-like messages that could not be read. */
    val unread: Int = 0,
)

/** Transactions and balances: SMS ingestion, inbox import, manual entries, edits and export. */
class LedgerRepository(
    private val context: Context,
    private val dao: LedgerDao,
    private val prefs: Prefs,
    private val dues: DuesRepository,
    private val mutations: Mutations,
) {

    var onLedgerChanged: suspend () -> Unit = {}

    /** The same SMS from the live receiver and the inbox import must produce the same key. */
    private fun keyFor(account: Account, body: String) =
        Util.sha1(account.name + "|" + body.replace(WHITESPACE, " ").trim())

    /**
     * Parses and stores one SMS. Duplicates are ignored, OTPs are dropped without a trace.
     * [receivedAt] is the sent time carried by the SMS, the same in the live broadcast and the inbox;
     * [arrivedAt] is when the inbox stored it, which can be hours later. [live] means it just arrived, so confirmation notifications are shown.
     */
    suspend fun ingest(sender: String, body: String, receivedAt: Long, live: Boolean = false, expectedGeneration: Long? = null, arrivedAt: Long = receivedAt): Outcome {
        val outcome = mutations.run {
            if (!prefs.trackingEnabled || maxOf(receivedAt, arrivedAt) < prefs.trackingSince || (expectedGeneration != null && expectedGeneration != prefs.generation)) Outcome.IGNORED
            else ingestLocked(sender, body, receivedAt, arrivedAt, live)
        }
        if (live && (outcome == Outcome.ADDED || outcome == Outcome.DUE)) DuesWidget.refresh(context)
        if(live && outcome in setOf(Outcome.ADDED,Outcome.BALANCE,Outcome.DUE)) {onLedgerChanged();checkAlerts()}
        return outcome
    }

    private suspend fun ingestLocked(sender: String, body: String, receivedAt: Long, arrivedAt: Long, live: Boolean): Outcome {
        // When it happened (written in the SMS) orders entries and balances; when it arrived is kept too.
        val timestamp = SmsTime.eventTime(body, receivedAt)
        // A DPS provider's own SMS (IDLC installment / maturity), recognised by content whatever the sender.
        val dps = if (SmsParser.isOtp(body)) null else DpsSms.parse(body)?.takeIf { DpsSms.trustedSender(sender, it.provider) }
        if (dps != null) {
            val prefix = "dps:" + Util.sha1(body.replace(WHITESPACE, " ").trim())
            if (dao.dpsEvents().any { it.dedupeKey.startsWith(prefix) &&
                    // The balance in an installment SMS makes its text unique; other texts may repeat.
                    ((dps as? DpsSms.Event.Installment)?.balance != null || listOf(timestamp, arrivedAt).any { t -> kotlin.math.abs(it.timestamp - t) <= SAME_MESSAGE_MS }) }) return Outcome.DUPLICATE
            val key = "$prefix:$receivedAt"
            if (!dues.addDpsEvent(dps, key, timestamp)) return Outcome.DUPLICATE
            if(live) dues.onDpsActivity(dps.provider, dao.allTxns(), true)
            return Outcome.DUE
        }
        return when (val r = SmsParser.parse(sender, body, prefs.senderMap())) {
            ParseResult.NotTracked -> Outcome.IGNORED
            ParseResult.Otp -> Outcome.OTP

            is ParseResult.Unmatched -> {
                // Keep for pattern tuning, but never anything that even mentions an OTP.
                if (!SmsParser.mentionsOtp(body)) {
                    val id = dao.insertUnmatched(
                        UnmatchedEntity(
                            account = r.account.name, sender = sender, body = body, timestamp = timestamp,
                            dedupeKey = "u:" + keyFor(r.account, body),
                        ),
                    )
                    dao.trimUnmatched()
                    if (live && id != -1L && SmsParser.looksLikePayment(body)) Notifier.unread(context, 1)
                }
                Outcome.UNMATCHED
            }

            is ParseResult.LoanNotice -> {
                val key = keyFor(r.account, body)
                dao.deleteUnmatched("u:$key")
                if (dues.addLoan(r, key, timestamp, live)) Outcome.DUE else Outcome.DUPLICATE
            }

            is ParseResult.LoanDue -> {
                dao.deleteUnmatched("u:" + keyFor(r.account, body))
                val added = dues.addLoanDue(r, timestamp)
                if (added && live) dues.rebuildLoans(dao.allTxns())
                if (added) Outcome.DUE else Outcome.DUPLICATE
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
                val baseKey = keyFor(r.account, body)
                if (r.trxId == null) {
                    val known = listOf(receivedAt, arrivedAt).distinct().mapNotNull { dao.nearMessage(baseKey, it - SAME_MESSAGE_MS, it + SAME_MESSAGE_MS) }
                    // Older versions stored a late SMS once by sent time and once by arrival time.
                    if (known.size == 2 && known.map { it.id }.distinct().size == 2 && known.none { it.deleted }) {
                        val extra = known.maxBy { it.id }
                        dao.softDelete(extra.id)
                        dao.deleteTxnBalances(extra.id)
                    }
                    if (known.isNotEmpty()) return Outcome.DUPLICATE
                }
                val key = if (r.trxId == null) "$baseKey:$receivedAt" else baseKey
                dao.deleteUnmatched("u:$baseKey")
                val category = Categorizer.categorize(r.account, r.direction, body, r.counterparty, rules(), r.tag)
                // Already added from a statement (same TrxID)? Upgrade that row with the SMS details.
                if (dao.txnByKey(key) != null) return Outcome.DUPLICATE
                val sameReference = r.trxId?.let { dao.txnByTrxId(r.account.name, it) }
                    ?.takeIf { it.direction == r.direction.name }
                if (sameReference != null && (sameReference.deleted || sameReference.source != TxnSource.STATEMENT)) return Outcome.DUPLICATE
                val fromStatement = sameReference ?: r.balance?.let { balance ->
                    dao.statementCandidates(r.account.name,timestamp-3*86400000L,timestamp+3*86400000L)
                        .filter{it.direction==r.direction.name&&it.amount==r.amount&&it.balanceAfter==balance&&
                            (it.fee==r.fee||it.fee==0L)&&(it.trxId==null||r.trxId==null)}.singleOrNull()
                }
                if(fromStatement?.deleted==true)return Outcome.DUPLICATE
                if (fromStatement != null) {
                    if (fromStatement.amount != r.amount || fromStatement.fee>0 && fromStatement.fee!=r.fee) {
                        dao.insertUnmatched(UnmatchedEntity(account=r.account.name,sender=sender,body=body,timestamp=timestamp,dedupeKey="conflict:$key",reason="SMS and statement amounts differ. Choose which source to use."))
                        return Outcome.UNMATCHED
                    }
                    mergeSeparateFee(r.account,r.fee,timestamp,fromStatement.id)
                    dao.updateTxn(
                        fromStatement.copy(
                            amount = r.amount, direction = r.direction.name, dedupeKey = key, trxId=r.trxId ?: fromStatement.trxId,
                            fee = r.fee, balanceAfter = r.balance, counterparty = r.counterparty ?: fromStatement.counterparty,
                            category = if (fromStatement.categoryLocked) fromStatement.category else category,
                            timestamp = timestamp, receivedAt = receivedAt, source = TxnSource.SMS, sender = sender, body = body,
                        ),
                    )
                    r.balance?.let { addBalance(r.account, it, timestamp, "t:$key", txnId = fromStatement.id) }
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
                    r.balance?.let { addBalance(r.account, it, timestamp, "t:$key", txnId = id) }
                    if(live) when (r.tag) {
                        TxnTag.DPS -> dues.onDpsActivity(DpsSms.providerOf(r.counterparty ?: "DPS"), dao.allTxns(), live)
                        TxnTag.LOAN_REPAY -> dues.onLoanRepayment(dao.allTxns(), r.amount)
                        TxnTag.LOAN_IN, null -> Unit
                    }
                    Outcome.ADDED
                }
            }
        }
    }

    private suspend fun mergeSeparateFee(account:Account,fee:Long,time:Long,except:Long) {
        if(fee<=0) return
        val candidates=dao.allTxns().filter { it.id!=except && it.account==account.name && it.source==TxnSource.STATEMENT && it.direction=="OUT" && it.amount==fee && it.fee==0L &&
            Util.dateOf(it.timestamp)==Util.dateOf(time) && Regex("(?i)fee|charge|commission").containsMatchIn(it.body.orEmpty()) }
        candidates.singleOrNull()?.let { dao.softDelete(it.id);dao.deleteTxnBalances(it.id) }
    }
    suspend fun acceptSmsConflict(u:UnmatchedEntity) = mutations.run {
        val r=SmsParser.parse(u.sender,u.body,prefs.senderMap()) as? ParseResult.Transaction ?: error("This message cannot be read")
        val old=r.trxId?.let{dao.txnByTrxId(r.account.name,it)} ?: error("Original entry is no longer present")
        require(!old.deleted) { "The original entry was deleted" }
        dao.deleteBalance("t:${old.dedupeKey}");dao.deleteTxnBalances(old.id)
        val key=keyFor(r.account,u.body)
        mergeSeparateFee(r.account,r.fee,u.timestamp,old.id)
        dao.updateTxn(old.copy(amount=r.amount,fee=r.fee,direction=r.direction.name,balanceAfter=r.balance,body=u.body,sender=u.sender,source=TxnSource.SMS,
            dedupeKey=key,timestamp=u.timestamp,receivedAt=u.timestamp))
        r.balance?.let{addBalance(r.account,it,u.timestamp,"t:$key",txnId=old.id)}
        dao.deleteBalance("stmt:${old.account}:${java.time.YearMonth.from(Util.dateOf(old.timestamp))}")
        dao.deleteUnmatched(u.dedupeKey)
        rebuild()
    }

    private suspend fun rules(): Map<String, String> = dao.rules().associate { it.keyword to it.category }

    /**
     * Re-reads every stored SMS and statement row with the current parser, then recomputes
     * own-account transfers, loans and DPS. Fixes data recorded by older versions; user-set
     * categories are kept.
     */
    suspend fun rebuild(preserveExisting:Set<Long> = emptySet()) {
        mutations.run {
            val rules = rules()
            val senders = prefs.senderMap()
            val changed = mutableListOf<TxnEntity>()
            for (t in dao.allTxns().filter{it.id !in preserveExisting}) {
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
                        // Versions before 1.21 recorded "will be deducted" notices as payments.
                        is ParseResult.LoanDue -> {
                            dao.softDelete(t.id)
                            dao.deleteTxnBalances(t.id)
                            dues.addLoanDue(r, t.timestamp)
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
                        is ParseResult.Unmatched -> if (SmsParser.isNonCompleted(body)) {
                            dao.softDelete(t.id)
                            dao.deleteBalance("t:" + t.dedupeKey)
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
            dao.updateTxns(current.filter { it.id !in preserveExisting && !it.categoryLocked && it.id in transfers && it.category != Categories.SELF_TRANSFER }
                .map { it.copy(category = Categories.SELF_TRANSFER) })

            dues.rebuild(dao.allTxns())
        }
        onLedgerChanged()
        DuesWidget.refresh(context)
    }

    private fun TxnEntity.acc(): Account = Account.of(account)

    /** Reads past SMS from the inbox, oldest first. Safe to repeat. */
    suspend fun importInbox(resolver: ContentResolver, sinceMs: Long, onProgress: (Int) -> Unit): ImportStats =
        withContext(Dispatchers.IO) { mutations.run {
            val generation = prefs.generation
            var scanned = 0
            var added = 0
            var balances = 0
            var otp = 0
            var unmatched = 0
            val cursor = resolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.DATE_SENT),
                "${Telephony.Sms.DATE} >= ?", arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} ASC",
            ) ?: throw IllegalStateException("SMS inbox unavailable")
            cursor.use { c ->
                val iAddress = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val iSent = c.getColumnIndex(Telephony.Sms.DATE_SENT)
                while (c.moveToNext()) {
                    scanned++
                    val address = c.getString(iAddress) ?: continue
                    val body = c.getString(iBody) ?: continue
                    val arrived = c.getLong(iDate)
                    val sent = if (iSent >= 0) c.getLong(iSent) else 0L
                    when (ingest(address, body, if (sent > 0) sent else arrived, expectedGeneration = generation, arrivedAt = arrived)) {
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
        } }

    /**
     * Catches SMS the live receiver missed (battery savers can block it): re-reads the inbox from
     * a little before the last sync. Cheap, because known messages are skipped as duplicates.
     * [announce] notifies about what was caught; the open app shows it on screen instead.
     */
    suspend fun syncRecent(resolver: ContentResolver, announce: Boolean = false): ImportStats {
        if (!prefs.trackingEnabled) return ImportStats(0,0,0,0,0)
        val now = System.currentTimeMillis()
        val generation = prefs.generation
        val last = prefs.lastSyncAt
        val since = if (last > 0) last - SYNC_OVERLAP_MS else now - FIRST_SYNC_MS
        val lastTxn = dao.includingDeleted().maxOfOrNull { it.id } ?: 0L
        val lastUnread = dao.allUnmatched().maxOfOrNull { it.id } ?: 0L
        val stats = importInbox(resolver, since) {}
        if(stats.added>0 || stats.balances>0) rebuild()
        if (generation == prefs.generation) prefs.lastSyncAt = now
        // The first sync reads history, so nothing in it was "missed".
        if (last <= 0 || generation != prefs.generation) return stats
        val caught = dao.allTxns().filter { it.id > lastTxn && it.source == TxnSource.SMS }
        val unread = dao.allUnmatched().count { it.id > lastUnread && SmsParser.looksLikePayment(it.body) }
        if (announce) {
            if (caught.isNotEmpty()) Notifier.caught(context, caught.map {
                "${it.acc().label} · ${it.counterparty ?: it.category} · ৳${Util.money(it.amount)}"
            })
            if (unread > 0) Notifier.unread(context, unread)
        }
        return stats.copy(caught = caught.size, unread = unread)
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

    suspend fun addBalance(account: Account, amount: Long, timestamp: Long, key: String, kind: String = if (key.startsWith("ussd:")) "USSD" else "SMS", txnId: Long? = null) = mutations.run {
        val old = dao.balanceByKey(key)
        dao.upsertBalance(BalanceEntity(id = old?.id ?: 0, account = account.name, amount = amount, timestamp = timestamp, dedupeKey = key, kind = kind, txnId = txnId))
    }
    suspend fun setBalance(account: Account, amount: Long) = mutations.run {
        val anchor=dao.includingDeleted().maxOfOrNull{it.id} ?: 0L
        addBalance(account, amount, System.currentTimeMillis(), "manual:${account.name}:${System.nanoTime()}", "MANUAL", anchor)
    }
    suspend fun resumeTracking(history: Boolean = false) = mutations.run { prefs.trackingEnabled = true; prefs.trackingSince = if(history) 0 else System.currentTimeMillis(); prefs.lastSyncAt = System.currentTimeMillis() }
    suspend fun checkAlerts() = mutations.run {
        val txns=dao.allTxns();val balances=dao.allBalances()
        for(a in Account.entries) {
            val amount=Accounting.balance(a,txns,balances).amount ?: continue
            val limit=prefs.lowLimit(a)
            if(limit<=0 || amount>=limit) prefs.setLowNotified(a,false)
            else if(!prefs.lowNotified(a) && app.dotledger.notify.Notifier.lowBalance(context,a,amount,limit)) prefs.setLowNotified(a,true)
        }
    }



    suspend fun addManual(account: Account, direction: Direction, amount: Long, category: String, note: String?) = mutations.run {
        val text = note?.ifBlank { null }
        dao.insertTxn(
            TxnEntity(
                account = account.name, direction = direction.name, amount = amount, category = category,
                note = text, counterparty = text, timestamp = System.currentTimeMillis(),
                source = TxnSource.MANUAL, dedupeKey = "m:${System.nanoTime()}:$amount",
            ),
        )
        onLedgerChanged()
    }

    /** Saves edits from the user; their category is locked against rebuilds. */
    suspend fun save(t: TxnEntity, rememberRule: Boolean) = mutations.run {
        val current=dao.txnById(t.id) ?: error("Entry no longer exists")
        require(!current.deleted) { "This entry was deleted" }
        dao.updateTxn(current.copy(category=t.category,note=t.note,categoryLocked = true))
        val counterparty = t.counterparty?.trim()?.lowercase()
        if (rememberRule && !counterparty.isNullOrEmpty()) {
            dao.upsertRule(RuleEntity(counterparty, t.category))
            dao.recategorize(counterparty, t.category)
        }
        rebuild()
    }

    /** Soft delete, so a later re-import never brings the entry back. */
    suspend fun delete(t: TxnEntity) {
        mutations.run {
            dao.softDelete(t.id)
            dao.deleteTxnBalances(t.id)
            dao.deleteBalance("t:" + t.dedupeKey)
        }
        rebuild()
    }

    suspend fun clearUnmatched() = mutations.run { dao.clearUnmatched() }

    suspend fun eraseAll() = mutations.run {
        prefs.generation += 1
        prefs.trackingEnabled = false
        prefs.trackingSince = System.currentTimeMillis()
        dao.clearRestoreJournal()
        dao.clearLines()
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
        fun esc(s: String?) = Csv.cell(s)
        fun tk(p: Long) = java.math.BigDecimal.valueOf(p, 2).toPlainString()
        (resolver.openOutputStream(uri, "wt") ?: error("Could not open export destination")).bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("date,account,direction,amount,fee,balance_after,category,counterparty,trx_id,note,source\n")
            for (t in rows) {
                val cells = listOf(
                    fmt.format(Instant.ofEpochMilli(t.timestamp)), t.account, t.direction, tk(t.amount), tk(t.fee),
                    t.balanceAfter?.let(::tk).orEmpty(), esc(t.category), esc(t.counterparty), esc(t.trxId),
                    esc(t.note), esc(t.source),
                )
                w.write(cells.joinToString(",") + "\n")
            }
        }
        rows.size
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        const val SAME_MESSAGE_MS = 2 * 60 * 1000L
        const val BALANCE_BUCKET_MS = 10 * 60 * 1000L
        const val SYNC_OVERLAP_MS = 2 * 24 * 60 * 60 * 1000L
        const val FIRST_SYNC_MS = 3 * 24 * 60 * 60 * 1000L
    }
}
