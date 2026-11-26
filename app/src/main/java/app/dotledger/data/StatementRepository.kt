package app.dotledger.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import app.dotledger.model.Account
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.sms.Categorizer
import app.dotledger.sms.SmsParser
import app.dotledger.statement.AppTx
import app.dotledger.statement.Recon
import app.dotledger.statement.Reconciler
import app.dotledger.statement.Statement
import app.dotledger.statement.StatementParser
import app.dotledger.statement.StmtRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** Bank / bKash statement upload: reading the file, matching it with recorded entries, monthly reminder. */
class StatementRepository(
    private val context: Context,
    private val dao: LedgerDao,
    private val prefs: Prefs,
    private val ledger: LedgerRepository,
) {
    sealed interface ReadResult {
        data class Ok(val text: String) : ReadResult
        data object NeedsPassword : ReadResult
        data class Failed(val reason: String) : ReadResult
    }

    /**
     * PDF (optionally password-protected) or CSV/text → plain text, fully offline.
     * PDF text uses the platform reader added in Android 15, so no PDF library is bundled.
     */
    suspend fun read(resolver: ContentResolver, uri: Uri, password: String?): ReadResult = withContext(Dispatchers.IO) {
        try {
            val type = resolver.getType(uri).orEmpty()
            val head = ByteArray(4)
            val read = resolver.openInputStream(uri)?.use { it.read(head) }
                ?: return@withContext ReadResult.Failed("Can't open the file")
            val isPdf = "pdf" in type || (read == 4 && String(head) == "%PDF")
            when {
                isPdf && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> readPdf(resolver, uri, password)
                isPdf -> ReadResult.Failed("PDF needs Android 15 or newer. Export the statement as CSV instead.")
                else -> {
                    val text = resolver.openInputStream(uri)?.use { String(it.readBytes()) }.orEmpty()
                    val looksCsv = "csv" in type || text.lineSequence().take(5).count { ',' in it } >= 3
                    ReadResult.Ok(if (looksCsv) StatementParser.csvToText(text) else text)
                }
            }
        } catch (e: Exception) {
            ReadResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun readPdf(resolver: ContentResolver, uri: Uri, password: String?): ReadResult {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: return ReadResult.Failed("Can't open the file")
        val params = LoadParams.Builder().apply { if (password != null) setPassword(password) }.build()
        return try {
            PdfRenderer(pfd, params).use { pdf ->
                val text = buildString {
                    for (i in 0 until pdf.pageCount) {
                        pdf.openPage(i).use { page -> page.textContents.forEach { appendLine(it.text) } }
                    }
                }
                ReadResult.Ok(text)
            }
        } catch (e: SecurityException) {
            // Thrown for a missing or wrong password.
            ReadResult.NeedsPassword
        }
    }

    /**
     * Matches a statement with recorded entries month by month (a bKash statement can span half a
     * year), saves one summary per month, and records the closing balance.
     */
    suspend fun reconcile(account: Account, statement: Statement): Recon {
        var matched = 0
        val perMonth = mutableListOf<Triple<YearMonth, List<StmtRow>, Recon>>()
        val missing = mutableListOf<StmtRow>()
        val extra = mutableListOf<AppTx>()
        for (month in statement.months) {
            val rows = statement.rows.filter { YearMonth.from(it.date) == month }
            val from = rows.minOf { it.date }
            val to = rows.maxOf { it.date }
            val recorded = dao.txnsBetween(account.name, Util.startOf(from.minusDays(3)), Util.startOf(to.plusDays(4)) - 1)
                .map {
                    val signed = if (it.direction == Direction.OUT.name) -it.amount else it.amount
                    AppTx(it.id, Util.dateOf(it.timestamp), signed, it.fee, it.trxId)
                }
            val r = Reconciler.reconcile(rows, recorded)
            perMonth += Triple(month, rows, r)
            matched += r.matched
            missing += r.missing
            extra += r.extra.filter { e -> extra.none { it.id == e.id } }
        }
        // Fill in what the SMS missed. Rows that sit next to a recorded entry of a similar amount
        // (a fee split differently, a typo) are left for the user to review instead.
        val (clear, review) = missing.partition { row -> extra.none { looksLike(it, row) } }
        if (clear.isNotEmpty()) insertRows(account, clear)
        for ((month, rows, r) in perMonth) {
            val left = review.count { YearMonth.from(it.date) == month }
            dao.upsertStatement(
                StatementEntity(
                    account = account.name, month = month.toString(), rows = rows.size,
                    matched = r.matched + (r.missing.size - left), missing = left, extra = r.extra.size,
                    closing = rows.lastOrNull { it.balance != null }?.balance, importedAt = System.currentTimeMillis(),
                ),
            )
        }

        // Stamped at the start of the statement's last day: any SMS from that day on is newer and wins.
        val last = statement.rows.maxOf { it.date }
        statement.closing?.let { ledger.addBalance(account, it, Util.startOf(last), "stmt:${account.name}:${YearMonth.from(last)}") }
        ledger.rebuild()
        return Recon(matched + clear.size, review, extra, added = clear.size)
    }

    private fun looksLike(t: AppTx, r: StmtRow): Boolean {
        val sameSide = (t.amount < 0) == (r.amount < 0)
        val days = abs(t.date.toEpochDay() - r.date.toEpochDay())
        val close = abs(abs(t.amount) - abs(r.amount)) <= maxOf(abs(r.amount) / 20, 1_000L)
        return sameSide && days <= 1 && close
    }

    /** Adds rows the user chose from the review list. */
    suspend fun addMissing(account: Account, rows: List<StmtRow>) {
        insertRows(account, rows)
        ledger.rebuild()
    }

    /** Inserts statement rows no SMS recorded, with the statement's own date, time, fee and TrxID. */
    private suspend fun insertRows(account: Account, rows: List<StmtRow>) {
        val rules = dao.rules().associate { it.keyword to it.category }
        for (r in rows) {
            val direction = if (r.amount < 0) Direction.OUT else Direction.IN
            val name = r.desc.replace(TRX_TEXT, " ").replace(Regex("\\s+"), " ").trim(' ', '/').ifBlank { null }
            val time = r.time?.let { Util.startOf(r.date) + it.toSecondOfDay() * 1000L } ?: (Util.startOf(r.date) + NOON_MS)
            dao.insertTxn(
                TxnEntity(
                    account = account.name, direction = direction.name, amount = abs(r.amount), fee = r.fee,
                    balanceAfter = r.balance, trxId = r.trxId,
                    category = Categorizer.categorize(account, direction, r.desc, name, rules, SmsParser.tagFor(direction, r.desc)),
                    counterparty = name?.take(40), timestamp = time, source = TxnSource.STATEMENT, body = r.desc,
                    // A TrxID is unique per account; otherwise identify the row by its contents.
                    dedupeKey = r.trxId?.let { "trx:${account.name}:$it" }
                        ?: ("s:" + Util.sha1("${account.name}|${r.date}|${r.time}|${r.amount}|${r.desc}")),
                ),
            )
        }
    }

    /**
     * Once a month ends: notify with last month's summary (spent, top category, net). Tapping it
     * opens that month's detail.
     */
    suspend fun sendMonthlySummary(today: LocalDate = LocalDate.now()) {
        val last = YearMonth.from(today).minusMonths(1)
        if (prefs.lastSummaryFor == last.toString()) return
        val report = MonthReports.build(dao.allTxns(), last)
        prefs.lastSummaryFor = last.toString()
        if (report.entries == 0) return
        val name = last.month.name.lowercase().replaceFirstChar { it.uppercase() }
        val top = report.slices.firstOrNull()?.let {
            " · top ${it.category} ${(it.amount * 100 / report.spent.coerceAtLeast(1))}%"
        }.orEmpty()
        val net = (if (report.net >= 0) "saved ৳" else "over by ৳") + Util.money(kotlin.math.abs(report.net))
        Notifier.summary(context, last, "$name summary · spent ৳${Util.money(report.spent)}", "${report.entries} entries$top · $net")
    }

    /** From the 3rd, once a month: remind to upload last month's statements. */
    fun sendMonthlyReminder(today: LocalDate = LocalDate.now()) {
        val thisMonth = YearMonth.from(today).toString()
        if (today.dayOfMonth < REMINDER_DAY || prefs.lastStatementReminder == thisMonth) return
        val last = YearMonth.from(today).minusMonths(1)
        val name = last.month.name.lowercase().replaceFirstChar { it.uppercase() }
        Notifier.statement(
            context, "Upload your $name statements",
            "Add the bKash, EBL and DBBL statements for $name in Stats. Ledger fills in anything the SMS missed.",
        )
        prefs.lastStatementReminder = thisMonth
    }

    private companion object {
        const val REMINDER_DAY = 3
        const val NOON_MS = 12 * 60 * 60 * 1000L
        val TRX_TEXT = Regex("(?i)trx\\s*id\\s*[:#]?\\s*[A-Z0-9]+")
    }
}
