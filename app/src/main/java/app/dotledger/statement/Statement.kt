package app.dotledger.statement

import app.dotledger.model.Account
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** One statement line. [amount] is signed: + money in, − money out. All money in paisa. */
data class StmtRow(val date: LocalDate, val amount: Long, val balance: Long?, val desc: String)

data class Statement(val account: Account?, val rows: List<StmtRow>, val opening: Long?, val closing: Long?) {
    /** The month most rows fall in. */
    val month: YearMonth? get() = rows.groupingBy { YearMonth.from(it.date) }.eachCount().maxByOrNull { it.value }?.key
}

/**
 * Generic bank / MFS statement reader working on plain text (PDF text or CSV).
 * Every statement has a running balance column, so direction is taken from the balance change,
 * which works whatever the column layout is; Dr/Cr words are only a fallback.
 */
object StatementParser {

    private val MONEY = Regex("(?<![\\d.,])-?(?:\\d{1,3}(?:,\\d{2,3})+|\\d+)\\.\\d{2}(?!\\d)")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val D_MON_Y = Regex("(?i)\\b(\\d{1,2})[-/. ]([a-z]{3})[a-z]*[-/., ]+(\\d{2,4})\\b")
    private val Y_M_D = Regex("\\b(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})\\b")
    private val D_M_Y = Regex("\\b(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{2,4})\\b")
    private val OPENING = Regex("(?i)opening\\s+balance|balance\\s+b/?f|brought\\s+forward|previous\\s+balance")
    private val CLOSING = Regex("(?i)closing\\s+balance|balance\\s+c/?f|carried\\s+forward")
    private val OUT_WORDS = Regex("(?i)\\b(dr|debit|withdraw\\w*|purchase|payment|paid|sent|cash\\s*out|transfer\\s+to|charge|fee)\\b")
    private val IN_WORDS = Regex("(?i)\\b(cr|credit|deposit\\w*|received|cash\\s*in|salary|refund|interest|transfer\\s+from)\\b")

    fun detectAccount(text: String): Account? {
        val t = text.lowercase()
        return when {
            "bkash" in t -> Account.BKASH
            "eastern bank" in t || Regex("\\bebl\\b").containsMatchIn(t) -> Account.EBL
            "dutch-bangla" in t || "dutch bangla" in t || Regex("\\bdbbl\\b").containsMatchIn(t) || "rocket" in t -> Account.DBBL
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

    private class Raw(val date: LocalDate, val nums: List<Long>, var desc: String, val hint: Int)

    fun parse(text: String, account: Account? = detectAccount(text)): Statement {
        var opening: Long? = null
        var closing: Long? = null
        val raws = mutableListOf<Raw>()
        var pending: Pair<LocalDate, String>? = null
        for (rawLine in text.lines()) {
            val line = rawLine.replace(' ', ' ').trim()
            if (line.isEmpty()) continue
            if (OPENING.containsMatchIn(line)) { MONEY.findAll(line).lastOrNull()?.let { opening = paisa(it.value) }; continue }
            if (CLOSING.containsMatchIn(line)) { MONEY.findAll(line).lastOrNull()?.let { closing = paisa(it.value) }; continue }
            val d = findDate(line)
            val date: LocalDate
            val rest: String
            if (d == null) {
                val p = pending
                if (p != null && MONEY.find(line) != null) {
                    // amounts of a dated line that wrapped
                    date = p.first; rest = p.second + " " + line; pending = null
                } else {
                    // wrapped description line
                    raws.lastOrNull()?.let { if (it.desc.length < 80 && MONEY.find(line) == null) it.desc = (it.desc + " " + line).trim() }
                    continue
                }
            } else {
                date = d.date
                rest = line.removeRange(d.range)
                if (MONEY.find(rest) == null) { pending = d.date to rest.trim(); continue }
                pending = null
            }
            val nums = MONEY.findAll(rest).map { paisa(it.value) }.toList()
            if (nums.isEmpty()) continue
            val desc = MONEY.replace(rest, " ").replace(Regex("\\s+"), " ").trim().take(60)
            val hint = when {
                OUT_WORDS.containsMatchIn(rest) && !IN_WORDS.containsMatchIn(rest) -> -1
                IN_WORDS.containsMatchIn(rest) && !OUT_WORDS.containsMatchIn(rest) -> 1
                else -> 0
            }
            raws += Raw(date, nums, desc, hint)
        }
        // Newest-first statements: put them in time order so balance changes read correctly.
        if (raws.size >= 2 && raws.first().date > raws.last().date) raws.reverse()

        val rows = mutableListOf<StmtRow>()
        var prev = opening
        for (r in raws) {
            val balance = if (r.nums.size >= 2) r.nums.last() else null
            val candidates = if (r.nums.size >= 2) r.nums.dropLast(1) else r.nums
            val amount = candidates.lastOrNull { it != 0L } ?: continue
            val sign = when {
                prev != null && balance != null && abs(balance - prev) == abs(amount) && balance != prev ->
                    if (balance > prev) 1 else -1
                candidates.size >= 2 && candidates[0] == 0L -> 1     // [withdrawal=0, deposit=x]
                candidates.size >= 2 && candidates[1] == 0L -> -1    // [withdrawal=x, deposit=0]
                r.hint != 0 -> r.hint
                prev != null && balance != null -> if (balance >= prev) 1 else -1
                else -> -1
            }
            rows += StmtRow(r.date, sign * abs(amount), balance, r.desc)
            if (balance != null) prev = balance
        }
        val first = rows.firstOrNull()
        if (opening == null && first?.balance != null) opening = first.balance - first.amount
        if (closing == null) closing = rows.lastOrNull { it.balance != null }?.balance
        return Statement(account, rows, opening, closing)
    }

    /** CSV → one text line per record, cells separated by spaces (quoted "1,500.00" kept intact). */
    fun csvToText(csv: String): String = csv.lines().joinToString("\n") { line ->
        val cells = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        for (ch in line) {
            when {
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { cells += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
        }
        cells += sb.toString()
        cells.joinToString("   ") { it.trim() }
    }
}

/** A recorded transaction, reduced to what matching needs. [amount] signed like [StmtRow]. */
data class AppTx(val id: Long, val date: LocalDate, val amount: Long, val fee: Long)

data class Recon(
    val matched: Int,
    val missing: List<StmtRow>,
    val extra: List<AppTx>,
)

/**
 * Matches statement rows to recorded entries: same signed amount, within ±3 days. A recorded
 * entry with a fee may appear in the statement as one combined row or as two (amount + fee).
 */
object Reconciler {
    fun reconcile(rows: List<StmtRow>, txns: List<AppTx>): Recon {
        val usedMain = HashSet<Long>()
        val usedFee = HashSet<Long>()
        var matched = 0
        val missing = mutableListOf<StmtRow>()
        for (r in rows.sortedBy { it.date }) {
            fun near(t: AppTx) = abs(t.date.toEpochDay() - r.date.toEpochDay()) <= 3
            fun dist(t: AppTx) = abs(t.date.toEpochDay() - r.date.toEpochDay())
            val main = txns.filter { it.id !in usedMain && near(it) && (it.amount == r.amount || (it.amount < 0 && it.amount - it.fee == r.amount)) }
                .minByOrNull(::dist)
            if (main != null) {
                usedMain += main.id
                if (main.amount != r.amount) usedFee += main.id
                matched++
                continue
            }
            val fee = txns.filter { it.id !in usedFee && it.fee > 0 && near(it) && -it.fee == r.amount }.minByOrNull(::dist)
            if (fee != null) { usedFee += fee.id; matched++; continue }
            missing += r
        }
        val from = rows.minOfOrNull { it.date }
        val to = rows.maxOfOrNull { it.date }
        val extra = if (from == null || to == null) emptyList() else
            txns.filter { it.id !in usedMain && !it.date.isBefore(from) && !it.date.isAfter(to) }
        return Recon(matched, missing, extra)
    }
}
