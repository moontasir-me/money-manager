package app.dotledger.data

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Spending in one category over a month. */
data class Slice(val category: String, val amount: Long, val count: Int)

/** Everything the monthly summary shows. Money in paisa. */
data class MonthReport(
    val month: YearMonth,
    val income: Long,
    val spent: Long,
    /** Spending by category, largest first. */
    val slices: List<Slice>,
    val byAccount: List<Pair<String, Long>>,
    val dps: Long,
    val loanRepaid: Long,
    val fees: Long,
    val biggest: TxnEntity?,
    val previousSpent: Long,
    val entries: Int,
    /** Spending per day of the month (index 0 = the 1st). */
    val daily: LongArray,
) {
    val net: Long get() = income - spent
    val dailyAverage: Long get() = if (daily.isEmpty()) 0 else spent / daily.size
    val change: Long? get() = if (previousSpent > 0) (spent - previousSpent) * 100 / previousSpent else null
}

/**
 * Builds a [MonthReport]. Counted spending excludes the phone account, own-account transfers,
 * loans and DPS (those are shown on their own); fees are added to what was spent.
 */
object MonthReports {

    private fun TxnEntity.isOut() = direction == Direction.OUT.name
    private fun TxnEntity.total() = if (isOut()) amount + fee else amount
    private fun TxnEntity.counted() = account != Account.PHONE.name && !Categories.isNeutral(category)

    fun build(all: List<TxnEntity>, month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): MonthReport {
        fun monthOf(t: TxnEntity) = YearMonth.from(Instant.ofEpochMilli(t.timestamp).atZone(zone))
        val inMonth = all.filter { monthOf(it) == month }
        val counted = Accounting.projected(inMonth)
        val outs = counted.filter { it.isOut() }
        val previous = Accounting.projected(all.filter { monthOf(it) == month.minusMonths(1) }).filter { it.isOut() }

        val daily = LongArray(month.lengthOfMonth())
        outs.forEach { daily[Instant.ofEpochMilli(it.timestamp).atZone(zone).dayOfMonth - 1] += it.total() }

        return MonthReport(
            month = month,
            income = counted.filter { !it.isOut() }.sumOf { it.total() },
            spent = outs.sumOf { it.total() },
            slices = outs.groupBy { it.category }
                .map { (category, list) -> Slice(category, list.sumOf { it.total() }, list.size) }
                .sortedByDescending { it.amount },
            byAccount = outs.groupBy { Account.of(it.account).label }
                .map { (name, list) -> name to list.sumOf { it.total() } }
                .sortedByDescending { it.second },
            dps = inMonth.filter { it.isOut() && it.category == Categories.DPS }.sumOf { it.amount },
            loanRepaid = inMonth.filter { it.isOut() && it.category == Categories.LOAN_REPAY }.sumOf { it.amount },
            fees = inMonth.filter { !it.deleted && it.account != Account.PHONE.name }.sumOf { it.fee },
            biggest = outs.maxByOrNull { it.total() },
            previousSpent = previous.sumOf { it.total() },
            entries = inMonth.count { Accounting.projected(listOf(it)).isNotEmpty() },
            daily = daily,
        )
    }
}
