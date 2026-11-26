package app.dotledger.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.dotledger.model.Account
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.widget.DuesWidget
import app.dotledger.statement.AppTx
import app.dotledger.statement.Recon
import app.dotledger.statement.Reconciler
import app.dotledger.statement.Statement
import app.dotledger.statement.StatementParser
import app.dotledger.statement.StmtRow
import java.time.YearMonth
import app.dotledger.sms.Categorizer
import app.dotledger.sms.ParseResult
import app.dotledger.sms.SmsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class Outcome { IGNORED, OTP, UNMATCHED, BALANCE, ADDED, DUPLICATE, DUE }

data class ImportStats(val scanned: Int, val added: Int, val balances: Int, val otp: Int, val unmatched: Int)

class Repo(private val ctx: Context, db: AppDatabase, val prefs: Prefs) {
    val dao = db.dao()
    private val lock = Mutex()

    private fun sha1(s: String) =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Same SMS from the live receiver and the inbox import must produce the same key. */
    private fun keyFor(account: Account, body: String) =
        sha1(account.name + "|" + body.replace(Regex("\\s+"), " ").trim())

    /** [live] = arrived just now (receiver), so confirmation notifications are shown. */
    suspend fun ingest(sender: String, body: String, timestamp: Long, live: Boolean = false): Outcome {
        val o = ingestLocked(sender, body, timestamp, live)
        if (o == Outcome.DUE || o == Outcome.ADDED) refreshWidget()
        return o
    }

    private suspend fun refreshWidget() = runCatching { DuesWidget.refresh(ctx) }

    private suspend fun ingestLocked(sender: String, body: String, timestamp: Long, live: Boolean): Outcome = lock.withLock {
        when (val r = SmsParser.parse(sender, body, prefs.senderMap())) {
            is ParseResult.LoanNotice -> {
                val key = keyFor(r.account, body)
                dao.deleteUnmatched("u:$key")
                val due = r.firstDue.toEpochDay()
                val id = dao.insertDue(DueEntity(
                    kind = "LOAN", title = "${r.lender} loan", amount = r.installment, firstDue = due, nextDue = due,
                    principal = r.principal, createdAt = timestamp, dedupeKey = "loan:$key",
                ))
                if (id != -1L && live) {
                    Notifier.activity(ctx, "Loan · ${r.lender} · ৳${money(r.principal)}",
                        "First repayment ৳${money(r.installment)} due ${dayLabel(due)}. You'll get a reminder.")
                }
                if (id == -1L) Outcome.DUPLICATE else Outcome.DUE
            }
            ParseResult.NotTracked -> Outcome.IGNORED
            ParseResult.Otp -> Outcome.OTP
            is ParseResult.Unmatched -> {
                // Never store anything that even mentions an OTP.
                if (!SmsParser.mentionsOtp(body)) {
                    dao.insertUnmatched(UnmatchedEntity(account = r.account.name, sender = sender, body = body,
                        timestamp = timestamp, dedupeKey = "u:" + keyFor(r.account, body)))
                    dao.trimUnmatched()
                }
                Outcome.UNMATCHED
            }
            is ParseResult.BalanceOnly -> {
                val key = keyFor(r.account, body)
                dao.deleteUnmatched("u:$key")
                // Same balance text can legitimately repeat on another day; bucket by 10 minutes
                // so the live receiver and the inbox import still collapse into one row.
                val id = dao.insertBalance(BalanceEntity(account = r.account.name, amount = r.balance,
                    timestamp = timestamp, dedupeKey = "b:$key:${timestamp / 600_000L}"))
                if (id == -1L) Outcome.DUPLICATE else Outcome.BALANCE
            }
            is ParseResult.Transaction -> {
                val key = keyFor(r.account, body)
                dao.deleteUnmatched("u:$key")
                val rules = dao.rules().associate { it.keyword to it.category }
                val category = Categorizer.categorize(r.account, r.direction, body, r.counterparty, rules, r.tag)
                val id = dao.insertTxn(TxnEntity(
                    account = r.account.name, direction = r.direction.name, amount = r.amount, fee = r.fee,
                    balanceAfter = r.balance, counterparty = r.counterparty, trxId = r.trxId, category = category,
                    timestamp = timestamp, source = "SMS", sender = sender, body = body, dedupeKey = key,
                ))
                if (id == -1L) return@withLock Outcome.DUPLICATE
                if (r.balance != null) {
                    dao.insertBalance(BalanceEntity(account = r.account.name, amount = r.balance,
                        timestamp = timestamp, dedupeKey = "t:$key"))
                }
                when (r.tag) {
                    "DPS" -> recordDps(r.counterparty ?: "DPS", r.amount, timestamp, live)
                    "LOAN_REPAY" -> applyRepayment(r.amount, timestamp, live)
                }
                Outcome.ADDED
            }
        }
    }

    // ---------------- dues: loans, DPS, reminders ----------------

    private fun money(p: Long) = "%,d.%02d".format(p / 100, p % 100)
    private fun dayLabel(epochDay: Long) =
        LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ofPattern("d MMM", java.util.Locale.US))
    private fun dateOf(ts: Long) = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate()

    /** A DPS payment moves that DPS's next due date to one month after the payment. */
    private suspend fun recordDps(title: String, amount: Long, ts: Long, live: Boolean) {
        val key = "dps:" + title.trim().lowercase()
        val next = dateOf(ts).plusMonths(1).toEpochDay()
        val existing = dao.dueByKey(key)
        if (existing == null) {
            dao.insertDue(DueEntity(kind = "DPS", title = "DPS · $title", amount = amount, firstDue = next,
                nextDue = next, createdAt = ts, dedupeKey = key))
        } else {
            dao.updateDue(existing.copy(amount = amount, active = true, nextDue = maxOf(existing.nextDue, next)))
        }
        val shown = maxOf(existing?.nextDue ?: next, next)
        if (live) Notifier.activity(ctx, "DPS paid · ৳${money(amount)}", "$title · next installment due ${dayLabel(shown)}.")
    }

    /**
     * Assign a repayment to a loan: one it pays off exactly (≈ remaining principal), else the oldest.
     * The loan closes once repayments cover the principal; otherwise its next due date moves by the
     * number of installments covered so far.
     */
    private suspend fun applyRepayment(amount: Long, ts: Long, live: Boolean) {
        val loans = dao.openLoans().filter { it.createdAt <= ts }
        if (loans.isEmpty()) return
        val target = loans.firstOrNull { val rem = (it.principal ?: 0L) - it.paid; rem in 1..(amount + 100) } ?: loans.first()
        val updated = advanceLoan(target, amount)
        dao.updateDue(updated)
        if (live) {
            Notifier.activity(ctx, "Loan repayment · ৳${money(amount)}",
                if (!updated.active) "${target.title} is fully repaid."
                else "${target.title}: ৳${money(((updated.principal ?: 0) - updated.paid).coerceAtLeast(0))} left · next due ${dayLabel(updated.nextDue)}.")
        }
    }

    private fun advanceLoan(d: DueEntity, amount: Long): DueEntity {
        val paid = d.paid + amount
        val principal = d.principal ?: 0L
        val closed = principal > 0 && paid >= principal - 100
        val covered = if (d.amount > 0) paid / d.amount else 0
        val next = LocalDate.ofEpochDay(d.firstDue).plusMonths(covered).toEpochDay()
        return d.copy(paid = paid, active = !closed, nextDue = maxOf(d.nextDue, next))
    }

    /** Reminders: 3 days before, 1 day before, on the day, and once when overdue. */
    suspend fun checkDues(today: LocalDate = LocalDate.now()) {
        for (d in dao.activeDues()) {
            val days = d.nextDue - today.toEpochDay()
            val stage = when {
                days < 0 -> "late"
                days == 0L -> "0"
                days == 1L -> "1"
                days in 2..3 -> "3"
                else -> null
            } ?: continue
            val key = "${d.nextDue}:$stage"
            if (d.lastNotified == key) continue
            val whenText = when (stage) {
                "late" -> "was due ${dayLabel(d.nextDue)} — overdue"
                "0" -> "is due today"
                "1" -> "is due tomorrow"
                else -> "is due in $days days (${dayLabel(d.nextDue)})"
            }
            Notifier.reminder(ctx, d.id, "${d.title} · ৳${money(d.amount)}", "Payment $whenText.")
            dao.updateDue(d.copy(lastNotified = key))
        }
    }

    suspend fun saveDue(d: DueEntity) {
        if (d.id == 0L) dao.insertDue(d) else dao.updateDue(d)
        refreshWidget()
    }

    /** Manual "paid": loans count one installment, others move a month ahead. */
    suspend fun markDuePaid(d: DueEntity) {
        dao.updateDue(
            if (d.kind == "LOAN") advanceLoan(d, d.amount)
            else d.copy(nextDue = LocalDate.ofEpochDay(d.nextDue).plusMonths(1).toEpochDay()),
        )
        refreshWidget()
    }

    // ---------------- statements ----------------

    sealed interface ReadResult {
        data class Ok(val text: String) : ReadResult
        data object NeedsPassword : ReadResult
        data class Failed(val reason: String) : ReadResult
    }

    /** PDF (optionally password-protected) or CSV/text → plain text. Runs fully offline. */
    suspend fun readStatement(resolver: ContentResolver, uri: Uri, password: String?): ReadResult = withContext(Dispatchers.IO) {
        try {
            val type = resolver.getType(uri).orEmpty()
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext ReadResult.Failed("Can't open file")
            val isPdf = type.contains("pdf") || (bytes.size > 4 && String(bytes, 0, 4) == "%PDF")
            if (isPdf) {
                try {
                    com.tom_roush.pdfbox.pdmodel.PDDocument.load(bytes, password ?: "").use { doc ->
                        val stripper = com.tom_roush.pdfbox.text.PDFTextStripper().apply { sortByPosition = true }
                        ReadResult.Ok(stripper.getText(doc))
                    }
                } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
                    ReadResult.NeedsPassword
                }
            } else {
                val text = String(bytes)
                ReadResult.Ok(if (type.contains("csv") || text.lineSequence().take(5).count { ',' in it } >= 3)
                    StatementParser.csvToText(text) else text)
            }
        } catch (e: Exception) {
            ReadResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun startOf(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Match a parsed statement with what the app recorded; saves the summary and the closing balance. */
    suspend fun reconcile(account: Account, st: Statement): Recon {
        val from = st.rows.minOf { it.date }
        val to = st.rows.maxOf { it.date }
        val txns = dao.txnsBetween(account.name, startOf(from.minusDays(3)), startOf(to.plusDays(4)) - 1)
            .map { AppTx(it.id, dateOf(it.timestamp), if (it.direction == Direction.OUT.name) -it.amount else it.amount, it.fee) }
        val r = Reconciler.reconcile(st.rows, txns)
        val month = (st.month ?: YearMonth.from(to)).toString()
        dao.upsertStatement(StatementEntity(account = account.name, month = month, rows = st.rows.size,
            matched = r.matched, missing = r.missing.size, extra = r.extra.size, closing = st.closing,
            importedAt = System.currentTimeMillis()))
        st.closing?.let {
            // End of the statement's last day, so a newer SMS balance still wins.
            addBalance(account, it, startOf(to.plusDays(1)) - 1, "stmt:${account.name}:$month")
        }
        return r
    }

    /** Add statement rows the SMS never recorded. */
    suspend fun addFromStatement(account: Account, rows: List<StmtRow>) {
        val rules = dao.rules().associate { it.keyword to it.category }
        for (r in rows) {
            val dir = if (r.amount < 0) Direction.OUT else Direction.IN
            val amt = kotlin.math.abs(r.amount)
            dao.insertTxn(TxnEntity(
                account = account.name, direction = dir.name, amount = amt,
                category = Categorizer.categorize(account, dir, r.desc, r.desc.ifBlank { null }, rules),
                counterparty = r.desc.ifBlank { null }?.take(40), timestamp = startOf(r.date) + 12 * 3_600_000L,
                source = "STATEMENT", body = r.desc, dedupeKey = "s:" + sha1("${account.name}|${r.date}|${r.amount}|${r.desc}"),
            ))
        }
    }

    /** On/after the 10th: once a month, remind to cross-check last month's statements. */
    fun checkStatementReminder(today: LocalDate = LocalDate.now()) {
        val key = YearMonth.from(today).toString()
        if (today.dayOfMonth < 10 || prefs.lastStatementReminder == key) return
        val last = YearMonth.from(today).minusMonths(1)
        Notifier.statement(ctx, "Statement check · ${last.month.name.take(3)}",
            "Download last month's bKash, EBL and DBBL statements and upload them in Stats to cross-check.")
        prefs.lastStatementReminder = key
    }

    suspend fun importInbox(resolver: ContentResolver, sinceMs: Long, onProgress: (Int) -> Unit): ImportStats =
        withContext(Dispatchers.IO) {
            var scanned = 0; var added = 0; var bal = 0; var otp = 0; var un = 0
            val cursor = resolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?", arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} ASC",
            )
            cursor?.use { c ->
                val iA = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iB = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iD = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                while (c.moveToNext()) {
                    scanned++
                    val address = c.getString(iA) ?: continue
                    val body = c.getString(iB) ?: continue
                    when (ingest(address, body, c.getLong(iD))) {
                        Outcome.ADDED -> added++
                        Outcome.BALANCE, Outcome.DUE -> bal++
                        Outcome.OTP -> otp++
                        Outcome.UNMATCHED -> un++
                        else -> Unit
                    }
                    if (scanned % 50 == 0) onProgress(scanned)
                }
            }
            ImportStats(scanned, added, bal, otp, un)
        }

    /** Re-run the parser over stored unrecognised SMS (after senders / parser changes). */
    suspend fun reprocessUnmatched(): Int {
        var fixed = 0
        for (u in dao.allUnmatched()) {
            val o = ingest(u.sender, u.body, u.timestamp)
            if (o == Outcome.ADDED || o == Outcome.BALANCE || o == Outcome.DUE || o == Outcome.DUPLICATE) fixed++
            if (o == Outcome.IGNORED || o == Outcome.OTP) dao.deleteUnmatched(u.dedupeKey)
        }
        return fixed
    }

    suspend fun addBalance(account: Account, amount: Long, ts: Long, key: String) {
        dao.insertBalance(BalanceEntity(account = account.name, amount = amount, timestamp = ts, dedupeKey = key))
    }

    suspend fun addManual(account: Account, dir: Direction, amount: Long, category: String, note: String?, ts: Long) {
        dao.insertTxn(TxnEntity(
            account = account.name, direction = dir.name, amount = amount, category = category,
            note = note?.ifBlank { null }, counterparty = note?.ifBlank { null }, timestamp = ts,
            source = "MANUAL", dedupeKey = "m:" + System.nanoTime() + ":" + amount,
        ))
    }

    suspend fun save(t: TxnEntity, rememberRule: Boolean) {
        dao.updateTxn(t)
        val cp = t.counterparty?.trim()?.lowercase()
        if (rememberRule && !cp.isNullOrEmpty()) {
            dao.upsertRule(RuleEntity(cp, t.category))
            dao.recategorize(cp, t.category)
        }
    }

    suspend fun delete(t: TxnEntity) {
        dao.softDelete(t.id)
        dao.deleteBalance("t:" + t.dedupeKey)
    }

    suspend fun eraseAll() {
        dao.clearTxns(); dao.clearBalances(); dao.clearUnmatched(); dao.clearRules(); dao.clearDues(); dao.clearStatements()
        refreshWidget()
    }

    suspend fun exportCsv(resolver: ContentResolver, uri: Uri): Int = withContext(Dispatchers.IO) {
        val rows = dao.allTxns()
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        fun esc(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"") + "\""
        fun tk(p: Long) = "%d.%02d".format(p / 100, p % 100)
        resolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
            w.write("date,account,direction,amount,fee,balance_after,category,counterparty,trx_id,note,source\n")
            for (t in rows) {
                w.write(listOf(
                    fmt.format(Instant.ofEpochMilli(t.timestamp)), t.account, t.direction, tk(t.amount), tk(t.fee),
                    t.balanceAfter?.let { tk(it) } ?: "", esc(t.category), esc(t.counterparty), t.trxId ?: "",
                    esc(t.note), t.source,
                ).joinToString(",") + "\n")
            }
        }
        rows.size
    }
}
