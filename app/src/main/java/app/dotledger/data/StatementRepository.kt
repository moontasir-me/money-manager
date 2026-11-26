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

    /** Matches a parsed statement with recorded entries; saves the summary and the closing balance. */
    suspend fun reconcile(account: Account, statement: Statement): Recon {
        val from = statement.rows.minOf { it.date }
        val to = statement.rows.maxOf { it.date }
        val recorded = dao.txnsBetween(account.name, Util.startOf(from.minusDays(3)), Util.startOf(to.plusDays(4)) - 1)
            .map {
                val signed = if (it.direction == Direction.OUT.name) -it.amount else it.amount
                AppTx(it.id, Util.dateOf(it.timestamp), signed, it.fee)
            }
        val result = Reconciler.reconcile(statement.rows, recorded)
        val month = (statement.month ?: YearMonth.from(to)).toString()
        dao.upsertStatement(
            StatementEntity(
                account = account.name, month = month, rows = statement.rows.size, matched = result.matched,
                missing = result.missing.size, extra = result.extra.size, closing = statement.closing,
                importedAt = System.currentTimeMillis(),
            ),
        )
        // Stamped at the end of the statement's last day, so any newer SMS balance still wins.
        statement.closing?.let { ledger.addBalance(account, it, Util.startOf(to.plusDays(1)) - 1, "stmt:${account.name}:$month") }
        ledger.rebuild()
        return result
    }

    /** Adds statement rows that no SMS recorded. */
    suspend fun addMissing(account: Account, rows: List<StmtRow>) {
        val rules = dao.rules().associate { it.keyword to it.category }
        for (r in rows) {
            val direction = if (r.amount < 0) Direction.OUT else Direction.IN
            val desc = r.desc.ifBlank { null }
            dao.insertTxn(
                TxnEntity(
                    account = account.name, direction = direction.name, amount = abs(r.amount),
                    category = Categorizer.categorize(account, direction, r.desc, desc, rules, SmsParser.tagFor(direction, r.desc)),
                    counterparty = desc?.take(40), timestamp = Util.startOf(r.date) + NOON_MS,
                    source = TxnSource.STATEMENT, body = r.desc,
                    dedupeKey = "s:" + Util.sha1("${account.name}|${r.date}|${r.amount}|${r.desc}"),
                ),
            )
        }
        ledger.rebuild()
    }

    /** From the 10th, once a month: remind to cross-check last month's statements. */
    fun sendMonthlyReminder(today: LocalDate = LocalDate.now()) {
        val thisMonth = YearMonth.from(today).toString()
        if (today.dayOfMonth < REMINDER_DAY || prefs.lastStatementReminder == thisMonth) return
        val last = YearMonth.from(today).minusMonths(1)
        Notifier.statement(
            context, "Statement check · ${last.month.name.take(3)}",
            "Download last month's bKash, EBL and DBBL statements and upload them in Stats to cross-check.",
        )
        prefs.lastStatementReminder = thisMonth
    }

    private companion object {
        const val REMINDER_DAY = 10
        const val NOON_MS = 12 * 60 * 60 * 1000L
    }
}
