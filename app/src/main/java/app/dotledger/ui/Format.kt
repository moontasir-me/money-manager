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
import kotlin.math.ceil
import kotlin.math.roundToInt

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
    fun shortDate(ts: Long): String = short.format(Instant.ofEpochMilli(ts).atZone(zone))
    fun full(ts: Long): String = dayYear.format(Instant.ofEpochMilli(ts).atZone(zone))
    fun monthLabel(m: YearMonth): String = month.format(m)
    fun today(): String = day.format(LocalDate.now())

    fun dayHeader(d: LocalDate): String {
        val now = LocalDate.now()
        return when (d) {
            now -> "Today"
            now.minusDays(1) -> "Yesterday"
            else -> day.format(d)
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

    fun epochDay(d: Long): String = short.format(LocalDate.ofEpochDay(d))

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
    fun parseInput(s: String): Long? = app.dotledger.model.Money.paisa(s)?.takeIf { it > 0 }

}

fun TxnEntity.acc(): Account = Account.of(account)
fun TxnEntity.isOut(): Boolean = direction == Direction.OUT.name
fun TxnEntity.total(): Long = if (isOut()) amount + fee else amount

/** Counts toward income / spending. Phone balance and own-wallet moves are tracked but excluded. */
fun TxnEntity.counted(): Boolean = acc() != Account.PHONE && !Categories.isNeutral(category)
fun TxnEntity.month(): YearMonth = YearMonth.from(Fmt.date(timestamp))

data class Summary(val income: Long, val spent: Long)

fun summarize(list: List<TxnEntity>): Summary {
    val rows = app.dotledger.data.Accounting.projected(list)
    return Summary(rows.filter { !it.isOut() }.sumOf { it.amount }, rows.filter { it.isOut() }.sumOf { it.total() })
}

/** Spending per day of [month], counted the same way as [summarize]. */
fun dailySpend(list: List<TxnEntity>, month: YearMonth): LongArray {
    val days = LongArray(month.lengthOfMonth())
    app.dotledger.data.Accounting.projected(list.filter { it.month() == month }).filter { it.isOut() }
        .forEach { days[Fmt.date(it.timestamp).dayOfMonth - 1] += it.total() }
    return days
}

data class AccBal(val amount: Long?, val updated: Long?, val estimated: Boolean = false)
fun accountBalances(txns: List<TxnEntity>, latest: List<BalanceEntity>): Map<Account, AccBal> =
    (Account.smsAccounts + Account.CASH).filter { it != Account.CASH || txns.any { t -> t.account == "CASH" } || latest.any { b -> b.account == "CASH" } }
        .associateWith { a -> app.dotledger.data.Accounting.balance(a, txns, latest).let { AccBal(it.amount, it.updated, it.estimated) } }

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

/** Installments already paid. */
fun DueEntity.paymentsMade(): Int = if (amount > 0) (paid.toDouble() / amount).roundToInt() else 0

/** Installments still to pay. A DPS SMS doesn't say how many are left, so only the next one counts. */
fun DueEntity.paymentsLeft(): Int =
    if (kind == DueKind.LOAN && principal != null && amount > 0) ceil((principal - paid).toDouble() / amount - .02).toInt().coerceAtLeast(1) else 1

/** What the payment dots say: "1 of 3 paid" for a loan, "6 weeks paid · week 7 next" for a DPS. */
fun DueEntity.progress(): String {
    val made = paymentsMade()
    if (kind == DueKind.LOAN) return if (principal == null) "$made paid" else "$made of ${made + paymentsLeft()} paid"
    val unit = when (everyDays) { 7 -> "week"; 0 -> "month"; else -> "payment" }
    return "$made $unit${if (made == 1) "" else "s"} ${if (unit == "payment") "made" else "paid"} · $unit ${made + 1} next"
}
