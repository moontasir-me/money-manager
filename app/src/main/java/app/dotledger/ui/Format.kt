package app.dotledger.ui

import app.dotledger.data.BalanceEntity
import app.dotledger.data.DueEntity
import app.dotledger.data.DueKind
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

object Fmt {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val hm = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)
    private val dayYear = DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm", Locale.US)
    private val short = DateTimeFormatter.ofPattern("d MMM", Locale.US)
    private val month = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)

    fun whole(p: Long): String = String.format(Locale.US, "%,d", abs(p) / 100)
    fun frac(p: Long): String = "." + (abs(p) % 100).toString().padStart(2, '0')
    fun money(p: Long): String = (if (p < 0) "−" else "") + whole(p) + frac(p)
    fun signed(t: TxnEntity): String = (if (t.isOut()) "−" else "+") + whole(t.amount) + frac(t.amount)

    fun date(ts: Long): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
    fun time(ts: Long): String = hm.format(Instant.ofEpochMilli(ts).atZone(zone))
    fun shortDate(ts: Long): String = short.format(Instant.ofEpochMilli(ts).atZone(zone)).uppercase()
    fun full(ts: Long): String = dayYear.format(Instant.ofEpochMilli(ts).atZone(zone)).uppercase()
    fun monthLabel(m: YearMonth): String = month.format(m).uppercase()
    fun today(): String = day.format(LocalDate.now()).uppercase()

    fun dayHeader(d: LocalDate): String {
        val now = LocalDate.now()
        return when (d) {
            now -> "TODAY"
            now.minusDays(1) -> "YESTERDAY"
            else -> day.format(d).uppercase()
        }
    }

    fun ago(ts: Long?): String {
        if (ts == null) return "NO DATA YET"
        val s = (System.currentTimeMillis() - ts) / 1000
        return when {
            s < 60 -> "JUST NOW"
            s < 3600 -> "${s / 60}M AGO"
            s < 86_400 -> "${s / 3600}H AGO"
            s < 7 * 86_400 -> "${s / 86_400}D AGO"
            else -> shortDate(ts)
        }
    }

    fun epochDay(d: Long): String = short.format(LocalDate.ofEpochDay(d)).uppercase()

    /** "IN 3 DAYS", "TOMORROW", "TODAY", "2 DAYS LATE" */
    fun dueIn(d: Long): String {
        val days = d - LocalDate.now().toEpochDay()
        return when {
            days < -1 -> "${-days} DAYS LATE"
            days == -1L -> "1 DAY LATE"
            days == 0L -> "TODAY"
            days == 1L -> "TOMORROW"
            else -> "IN $days DAYS"
        }
    }

    /** "1,250.50" or "1250" → paisa */
    fun parseInput(s: String): Long? =
        s.replace(",", "").trim().toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
            ?.movePointRight(2)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()
}

fun TxnEntity.acc(): Account = Account.of(account)
fun TxnEntity.isOut(): Boolean = direction == Direction.OUT.name
fun TxnEntity.total(): Long = if (isOut()) amount + fee else amount

/** Counts toward income / spending. Phone balance and own-wallet moves are tracked but excluded. */
fun TxnEntity.counted(): Boolean = acc() != Account.PHONE && !Categories.isNeutral(category)
fun TxnEntity.month(): YearMonth = YearMonth.from(Fmt.date(timestamp))

data class Summary(val income: Long, val spent: Long)

fun summarize(list: List<TxnEntity>): Summary {
    var inc = 0L
    var out = 0L
    for (t in list) if (t.counted()) { if (t.isOut()) out += t.total() else inc += t.total() }
    return Summary(inc, out)
}

data class AccBal(val amount: Long?, val updated: Long?)

fun accountBalances(txns: List<TxnEntity>, latest: List<BalanceEntity>): Map<Account, AccBal> {
    val snap = latest.groupBy { it.account }.mapValues { (_, v) -> v.maxBy { it.id } }
    val out = LinkedHashMap<Account, AccBal>()
    for (a in Account.smsAccounts) {
        val b = snap[a.name]
        out[a] = AccBal(b?.amount, b?.timestamp)
    }
    val cash = txns.filter { it.acc() == Account.CASH }
    if (cash.isNotEmpty()) {
        out[Account.CASH] = AccBal(cash.sumOf { if (it.isOut()) -it.total() else it.total() }, cash.maxOf { it.timestamp })
    }
    return out
}

/** Per-call phone charges: kept for the phone balance, hidden from the main lists. */
fun TxnEntity.isMicro(): Boolean = acc() == Account.PHONE && category == Categories.CALL

/** "WEEKLY · 1,000 · SAVED 26,000" for DPS, "500.00 LEFT" for loans, the amount otherwise. */
fun DueEntity.subtitle(): String = when (kind) {
    DueKind.DPS -> listOf(
        if (everyDays == 7) "WEEKLY" else if (everyDays > 0) "EVERY $everyDays DAYS" else "MONTHLY",
        Fmt.whole(amount),
        "SAVED ${Fmt.whole(paid)}",
    ).joinToString(" · ")
    DueKind.LOAN -> Fmt.money(amount) + (principal?.let { " · ${Fmt.whole((it - paid).coerceAtLeast(0))} LEFT" } ?: "")
    else -> Fmt.money(amount) + if (everyDays == 7) " · WEEKLY" else ""
}
