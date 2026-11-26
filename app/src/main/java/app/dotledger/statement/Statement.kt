package app.dotledger.statement

import app.dotledger.model.Account
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import kotlin.math.abs

/**
 * One statement line. [amount] is signed: + money in, − money out; [fee] is a separate charge
 * (bKash's Charge/Fee column). All money in paisa.
 */
data class StmtRow(
    val date: LocalDate,
    val amount: Long,
    val balance: Long?,
    val desc: String,
    val time: LocalTime? = null,
    val trxId: String? = null,
    val fee: Long = 0,
)

data class Statement(val account: Account?, val rows: List<StmtRow>, val opening: Long?, val closing: Long?) {
    /** The month most rows fall in. */
    val month: YearMonth? get() = rows.groupingBy { YearMonth.from(it.date) }.eachCount().maxByOrNull { it.value }?.key

    /** All months the statement covers, oldest first. */
    val months: List<YearMonth> get() = rows.map { YearMonth.from(it.date) }.distinct().sorted()
}

/**
 * Reads bank / bKash statements from plain text (PDF text or CSV). Built against the bKash
 * customer statement (Out / In / Charge-Fee / Balance, time under the date), EBL e-statement
 * (Debits / Credits / Balance, wrapped descriptions) and DBBL online statement (BRN column,
 * split opening-balance line), but kept layout-agnostic: every statement has a running balance,
 * so direction comes from the balance change (allowing for a fee); keywords are only a fallback.
 */
object StatementParser {

    private val MONEY = Regex("(?<![\\d.,])-?(?:\\d{1,3}(?:,\\d{2,3})+|\\d+)\\.\\d{2}(?!\\d)")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val D_MON_Y = Regex("(?i)\\b(\\d{1,2})[-/. ]([a-z]{3})[a-z]*[-/., ]+(\\d{2,4})\\b")
    private val Y_M_D = Regex("\\b(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})\\b")
    private val D_M_Y = Regex("\\b(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{2,4})\\b")
    private val TIME = Regex("(?i)^\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*([AP]M)?\\b")
    /** DBBL's BRN column ("100 BKASH ADDMONEY …"). */
    private val BRANCH_CODE = Regex("^\\d{1,4}\\s+")
    private val TRX = Regex("(?i)\\btrx\\s*id\\s*[:#]?\\s*([A-Z0-9]{8,})")

    private val OPENING = Regex("(?i)\\bopening\\b|balance\\s+b/?f|brought\\s+forward|previous\\s+balance")
    private val CLOSING = Regex("(?i)\\bclosing\\b|balance\\s+c/?f|carried\\s+forward")

    /** Headers, summaries and page furniture: never transactions, never part of a description. */
    private val IGNORE = Regex(
        "(?i)statement\\s+period|issue\\s+date|period\\s+from|open\\s+date|account\\s+(?:no|number)|customer\\s+id|" +
            "user\\s+type|currency|branch\\s+code|product\\s+name|total\\s+(?:out|in|debits?|credits?)|overview|" +
            "page\\s*:?\\s*\\d+(?:\\s+of\\s+\\d+)?|www\\.|date\\s*&\\s*time|transaction\\s+(?:type|details)|" +
            "trn\\.?\\s*date|^\\s*descriptions?\\b|online\\s+statement|e-statement|head\\s+office|^\\s*\\d+\\s*$",
    )

    private val OUT_WORDS = Regex(
        "(?i)\\b(dr|debit|withdraw\\w*|purchase|payment|paid|cash\\s*out|transfer\\s+to|charge|fee|pay\\s+bill|" +
            "mobile\\s+recharge|repayment|addmoney|add\\s+money)\\b",
    )
    private val IN_WORDS = Regex(
        "(?i)\\b(cr|credit|deposit\\w*|received|cash\\s*in|salary|refund|interest|transfer\\s+from|to\\s+bkash|" +
            "cashback|disbursement)\\b",
    )

    /**
     * Which account a statement belongs to, from its header — not from any mention, since a bKash
     * statement lists "/ DBBL" rows and an EBL one lists "MFS Transfer-bKash" rows.
     */
    fun detectAccount(text: String): Account? {
        val t = text.lowercase()
        return when {
            "bkash statement" in t || "bkash account number" in t || "bkash.com" in t -> Account.BKASH
            "eastern bank" in t -> Account.EBL
            "dutch-bangla" in t || "dutch bangla" in t -> Account.DBBL
            Regex("\\bebl\\b").containsMatchIn(t) -> Account.EBL
            Regex("\\bdbbl\\b").containsMatchIn(t) || "rocket" in t -> Account.DBBL
            "bkash" in t -> Account.BKASH
            else -> null
        }
    }

    private fun paisa(s: String): Long = s.replace(",", "").toBigDecimal().movePointRight(2).toLong()

    private data class Found(val date: LocalDate, val range: IntRange)

    private fun findDate(line: String): Found? {
        val head = line.take(40)
        D_MON_Y.find(head)?.let { m ->
            val mon = MONTHS.indexOf(m.groupValues[2].lowercase().take(3))
            if (mon >= 0) date(m.groupValues[3], mon + 1, m.groupValues[1])?.let { return Found(it, m.range) }
        }
        Y_M_D.find(head)?.let { m ->
            runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
                .getOrNull()?.let { return Found(it, m.range) }
        }
        D_M_Y.find(head)?.let { m ->
            date(m.groupValues[3], m.groupValues[2].toInt(), m.groupValues[1])?.let { return Found(it, m.range) }
        }
        return null
    }

    private fun date(y: String, m: Int, d: String): LocalDate? {
        val year = y.toInt().let { if (it < 100) 2000 + it else it }
        return runCatching { LocalDate.of(year, m, d.toInt()) }.getOrNull()
    }

    /** "03:44:34 AM" at the start of [s], with the rest of the line. */
    private fun leadingTime(s: String): Pair<LocalTime, String>? {
        val m = TIME.find(s) ?: return null
        var h = m.groupValues[1].toInt()
        when (m.groupValues[4].uppercase()) {
            "PM" -> if (h < 12) h += 12
            "AM" -> if (h == 12) h = 0
        }
        val t = runCatching { LocalTime.of(h, m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { "0" }.toInt()) }.getOrNull()
            ?: return null
        return t to s.substring(m.range.last + 1)
    }

    private class Raw(val date: LocalDate, val nums: List<Long>, val head: String, var time: LocalTime?) {
        /** Everything written for this row, continuation lines included. */
        val text = StringBuilder(head)
    }

    private fun clean(s: String) = s.replace('_', ' ').replace(' ', ' ')

    fun parse(text: String, account: Account? = detectAccount(text)): Statement {
        var opening: Long? = null
        var closing: Long? = null
        val raws = mutableListOf<Raw>()
        // A dated line whose amounts are on the next line (wrapped rows).
        var pending: Pair<LocalDate, String>? = null

        for (rawLine in text.lines()) {
            val line = clean(rawLine).trim()
            if (line.isEmpty()) continue
            if (OPENING.containsMatchIn(line)) {
                MONEY.findAll(line).lastOrNull()?.let { if (opening == null) opening = paisa(it.value) }
                pending = null
                continue
            }
            if (CLOSING.containsMatchIn(line)) {
                MONEY.findAll(line).lastOrNull()?.let { closing = paisa(it.value) }
                pending = null
                continue
            }
            val found = findDate(line)
            // Real rows start with their date; header lines merely mention one ("Period From : 01-JAN-26").
            val startsWithDate = found != null && found.range.first <= 2
            if (!startsWithDate && IGNORE.containsMatchIn(line)) {
                pending = null
                continue
            }

            if (found == null || !startsWithDate) {
                // bKash prints the time under the date; the line may carry more description after it.
                val last = raws.lastOrNull()
                val timed = leadingTime(line)
                if (timed != null && last != null && last.time == null) {
                    last.time = timed.first
                    if (timed.second.isNotBlank()) last.text.append(' ').append(timed.second.trim())
                    continue
                }
                val p = pending
                if (p != null && MONEY.find(line) != null) {
                    raws += row(p.first, p.second + " " + line, null) ?: continue
                    pending = null
                } else if (last != null && MONEY.find(line) == null) {
                    last.text.append(' ').append(line)     // wrapped description
                }
                continue
            }

            var rest = line.removeRange(found.range)
            var time: LocalTime? = null
            leadingTime(rest)?.let { (t, after) -> time = t; rest = after }
            if (MONEY.find(rest) == null) {
                pending = found.date to rest.trim()
                continue
            }
            pending = null
            raws += row(found.date, rest, time) ?: continue
        }

        // Newest-first statements: put them in time order so balance changes read correctly.
        if (raws.size >= 2 && raws.first().date > raws.last().date) raws.reverse()

        val rows = mutableListOf<StmtRow>()
        var prev = opening
        for (r in raws) {
            val full = r.text.toString()
            val balance = if (r.nums.size >= 2) r.nums.last() else null
            val cells = if (r.nums.size >= 2) r.nums.dropLast(1) else r.nums
            // Negative cells are charges (bKash's Charge/Fee column); the amount is the last positive cell.
            val fee = cells.filter { it < 0 }.sumOf { -it }
            val positives = cells.filter { it > 0 }
            val amount = positives.lastOrNull() ?: continue
            val hint = when {
                OUT_WORDS.containsMatchIn(full) && !IN_WORDS.containsMatchIn(full) -> -1
                IN_WORDS.containsMatchIn(full) && !OUT_WORDS.containsMatchIn(full) -> 1
                else -> 0
            }
            val diff = if (prev != null && balance != null) balance - prev else null
            val sign = when {
                diff == null -> if (hint != 0) hint else -1
                diff == amount - fee || diff == amount -> 1
                diff == -(amount + fee) || diff == -amount -> -1
                cells.size >= 2 && cells[0] == 0L -> 1          // [debit = 0, credit = x]
                cells.size >= 2 && cells[1] == 0L -> -1         // [debit = x, credit = 0]
                hint != 0 -> hint
                else -> if (diff >= 0) 1 else -1
            }
            // Amounts removed: a TrxID can wrap past them onto the next line ("TRX ID: 500.00 … DF681DVQPW").
            val words = MONEY.replace(full, " ").replace(Regex("\\s+"), " ").trim()
            rows += StmtRow(
                date = r.date,
                amount = sign * amount,
                balance = balance,
                desc = words.replace(BRANCH_CODE, "").take(80),
                time = r.time,
                trxId = TRX.find(words)?.groupValues?.get(1)?.uppercase(),
                fee = fee,
            )
            if (balance != null) prev = balance
        }
        val first = rows.firstOrNull()
        if (opening == null && first?.balance != null) opening = first.balance - first.amount + first.fee
        if (closing == null) closing = rows.lastOrNull { it.balance != null }?.balance
        return Statement(account, rows, opening, closing)
    }

    private fun row(date: LocalDate, rest: String, time: LocalTime?): Raw? {
        val nums = MONEY.findAll(rest).map { paisa(it.value) }.toList()
        if (nums.isEmpty()) return null
        return Raw(date, nums, rest.trim(), time)
    }

    /** CSV → one text line per record, cells separated by spaces (quoted "1,500.00" kept intact). */
    fun csvToText(csv: String): String = csv.lines().joinToString("\n") { line ->
        val cells = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        for (ch in line) {
            when {
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> {
                    cells += sb.toString()
                    sb.clear()
                }
                else -> sb.append(ch)
            }
        }
        cells += sb.toString()
        cells.joinToString("   ") { it.trim() }
    }
}

/** A recorded transaction, reduced to what matching needs. [amount] signed like [StmtRow]. */
data class AppTx(val id: Long, val date: LocalDate, val amount: Long, val fee: Long, val trxId: String? = null)

data class Recon(
    val matched: Int,
    /** Rows not in the app that need a look (after automatic adds, these are the ambiguous ones). */
    val missing: List<StmtRow>,
    val extra: List<AppTx>,
    /** Rows added automatically from the statement. */
    val added: Int = 0,
)

/**
 * Matches statement rows to recorded entries: by TrxID when both have one (bKash), otherwise the
 * same signed amount within ±3 days. A recorded entry with a fee may appear in the statement as
 * one combined row or as two (amount + fee).
 */
object Reconciler {
    fun reconcile(rows: List<StmtRow>, txns: List<AppTx>): Recon {
        val usedMain = HashSet<Long>()
        val usedFee = HashSet<Long>()
        val byTrx = txns.filter { it.trxId != null }.associateBy { it.trxId!! }
        var matched = 0
        val missing = mutableListOf<StmtRow>()
        for (r in rows.sortedWith(compareBy({ it.date }, { it.time }))) {
            val sameTrx = r.trxId?.let { byTrx[it] }
            if (sameTrx != null && sameTrx.id !in usedMain) {
                usedMain += sameTrx.id
                matched++
                continue
            }

            fun near(t: AppTx) = abs(t.date.toEpochDay() - r.date.toEpochDay()) <= 3
            fun dist(t: AppTx) = abs(t.date.toEpochDay() - r.date.toEpochDay())
            val main = txns
                .filter { it.id !in usedMain && near(it) && (it.amount == r.amount || (it.amount < 0 && it.amount - it.fee == r.amount)) }
                .minByOrNull(::dist)
            if (main != null) {
                usedMain += main.id
                if (main.amount != r.amount) usedFee += main.id
                matched++
                continue
            }
            val fee = txns.filter { it.id !in usedFee && it.fee > 0 && near(it) && -it.fee == r.amount }.minByOrNull(::dist)
            if (fee != null) {
                usedFee += fee.id
                matched++
                continue
            }
            missing += r
        }
        val from = rows.minOfOrNull { it.date }
        val to = rows.maxOfOrNull { it.date }
        val extra = if (from == null || to == null) emptyList()
        else txns.filter { it.id !in usedMain && !it.date.isBefore(from) && !it.date.isAfter(to) }
        return Recon(matched, missing, extra)
    }
}
