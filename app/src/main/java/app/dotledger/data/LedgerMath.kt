package app.dotledger.data

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import java.time.LocalDate
import kotlin.math.abs

/** Pure loan arithmetic, shared by live updates and full rebuilds. */
object LoanMath {
    /** Early pay-offs differ from the principal by a few paisa of interest; ৳1 counts as "paid off". */
    const val TOLERANCE = 100L

    fun remaining(d: DueEntity): Long = ((d.principal ?: 0L) - d.paid).coerceAtLeast(0L)

    /** The loan after one more payment: closes once the principal is covered, else moves its next due date. */
    fun withPayment(d: DueEntity, amount: Long): DueEntity {
        val paid = d.paid + amount
        val principal = d.principal ?: 0L
        val closed = principal > 0 && paid >= principal - TOLERANCE
        val installmentsCovered = if (d.amount > 0) paid / d.amount else 0
        val next = LocalDate.ofEpochDay(d.firstDue).plusMonths(installmentsCovered).toEpochDay()
        return d.copy(paid = paid, active = !closed && !d.userStopped, nextDue = maxOf(d.nextDue, next))
    }

    /**
     * Picks the loan a repayment belongs to. bKash repayment SMS don't name the loan, so prefer
     * one the payment exactly pays off, otherwise the oldest still open.
     */
    fun target(open: List<DueEntity>, amount: Long): DueEntity? =
        open.firstOrNull { remaining(it) in 1..(amount + TOLERANCE) } ?: open.firstOrNull()

    /**
     * Recomputes every loan from scratch: start unpaid, then apply each repayment
     * ([timestamp] to [amount]) in time order. Used after imports, statements and upgrades.
     */
    fun replay(loans: List<DueEntity>, repayments: List<Pair<Long, Long>>): List<DueEntity> {
        val state = loans.sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { it.copy(paid = 0, nextDue = it.firstDue, active = !it.userStopped) }
            .toMutableList()
        for ((time, amount) in repayments.sortedBy { it.first }) {
            val open = state.filter { it.active && it.createdAt <= time }
            val chosen = target(open, amount) ?: continue
            state[state.indexOf(chosen)] = withPayment(chosen, amount)
        }
        return state
    }
}

/**
 * Finds moves between your own accounts: money out of one of bKash / EBL / DBBL and the same
 * amount into another within a day. Both sides are then Self Transfer, so they are not counted
 * as spending and income.
 */
object TransferPairing {
    private val ACCOUNTS = setOf(Account.BKASH.name, Account.EBL.name, Account.DBBL.name)
    private val TRANSFER_CATEGORIES = setOf(Categories.SELF_TRANSFER, "Sent", "Received", "Other", "Other Income")
    private const val WINDOW_MS = 24 * 60 * 60 * 1000L

    fun selfTransferIds(txns: List<TxnEntity>): Set<Long> {
        val candidates = txns.filter { it.account in ACCOUNTS && !it.categoryLocked && it.category in TRANSFER_CATEGORIES }
        val ins = candidates.filter { it.direction == Direction.IN.name }
        val used = HashSet<Long>()
        for (out in candidates.filter { it.direction == Direction.OUT.name }.sortedBy { it.timestamp }) {
            val match = ins
                .filter { it.id !in used && it.account != out.account && it.amount == out.amount && abs(it.timestamp - out.timestamp) <= WINDOW_MS &&
                    (out.category == Categories.SELF_TRANSFER || it.category == Categories.SELF_TRANSFER) }
                .minByOrNull { abs(it.timestamp - out.timestamp) }
                ?: continue
            used += out.id
            used += match.id
        }
        return used
    }
}

/** One installment: from a bKash "DPS Payment" or from the provider's own SMS. */
data class DpsPayment(
    val provider: String,
    val time: Long,
    val amount: Long,
    val balance: Long? = null,
    val weekly: Boolean? = null,
    val accountTail: String? = null,
    val source: String = if (balance != null || accountTail != null) "PROVIDER" else "WALLET",
)

data class DpsMaturity(val provider: String, val time: Long, val amount: Long, val accountTail: String? = null)

/** A DPS plan reconstructed from history. [everyDays] 7 = weekly, 0 = monthly. */
data class DpsPlan(
    val provider: String,
    /** 1 for the provider's first plan, 2 after the first matured, … */
    val seq: Int,
    val accountTail: String?,
    val amount: Long,
    val everyDays: Int,
    val firstPaid: Long,
    val lastPaid: Long,
    val installments: Int,
    val saved: Long,
    val maturedAmount: Long?,
    val identity: String = "",
) {
    val matured: Boolean get() = maturedAmount != null
}

/**
 * Rebuilds DPS plans per provider. The bKash payment SMS and the provider's confirmation of the
 * same installment arrive within minutes, so payments of the same amount within two days merge.
 * A maturity notice ends the plan; later payments start the next one.
 */
object DpsPlanner {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val SAME_INSTALLMENT_MS = 2 * DAY_MS
    const val WEEKLY = 7

    fun plan(payments: List<DpsPayment>, maturities: List<DpsMaturity>): List<DpsPlan> {
        val result = mutableListOf<DpsPlan>()
        for (provider in (payments.map { it.provider } + maturities.map { it.provider }).distinct()) {
            val source = payments.filter { it.provider == provider }.sortedBy { it.time }
            val wallets = source.filter { it.source == "WALLET" }.toMutableList()
            val confirmed = source.filter { it.source != "WALLET" }.map { p ->
                val candidate = wallets.filter { it.amount == p.amount && kotlin.math.abs(p.time-it.time) <= SAME_INSTALLMENT_MS }
                    .minByOrNull { kotlin.math.abs(p.time-it.time) }
                if (candidate != null) { wallets.remove(candidate); p.copy(time = candidate.time) } else p
            }
            val tails = confirmed.mapNotNull { it.accountTail }.distinct()
            val merged = (confirmed + wallets.map { if (tails.size == 1) it.copy(accountTail = tails.single()) else it }).sortedBy { it.time }
            val groups = merged.groupBy { it.accountTail }
            var seq = 0
            val inherited = source.mapNotNull { it.weekly }.lastOrNull()
            for ((tail, stream) in groups.entries.sortedBy { it.value.first().time }) {
                val ends = maturities.filter { it.provider == provider && (it.accountTail == tail || it.accountTail == null && groups.size == 1) }.sortedBy { it.time }
                var current = mutableListOf<DpsPayment>()
                var frequency = inherited
                var generation = 0L
                fun close(end: DpsMaturity?) {
                    if (current.isEmpty()) return
                    val p = build(provider, ++seq, current, end?.amount, frequency)
                    result += p.copy(identity = "dps:${provider.lowercase()}:${tail ?: "unassigned"}:$generation")
                    frequency = p.everyDays == WEEKLY
                    current = mutableListOf()
                }
                for ((_, e) in (stream.map { it.time to it } + ends.map { it.time to it }).sortedBy { it.first }) {
                    when (e) {
                        is DpsPayment -> current += e
                        is DpsMaturity -> { close(e); generation = e.time }
                    }
                }
                close(null)
            }
        }
        return result.sortedBy { it.firstPaid }
    }

    private fun build(provider: String, seq: Int, list: List<DpsPayment>, maturedAmount: Long?, inherited: Boolean?): DpsPlan {
        val stated = list.mapNotNull { it.weekly }.lastOrNull()
        val weekly = stated ?: inferWeekly(list) ?: inherited ?: false
        val last = list.last()
        val snapshotIndex = list.indexOfLast { it.balance != null }
        val saved = if (snapshotIndex >= 0) list[snapshotIndex].balance!! + list.drop(snapshotIndex+1).sumOf { it.amount } else list.sumOf { it.amount }
        return DpsPlan(provider, seq, list.mapNotNull { it.accountTail }.lastOrNull(), last.amount,
            if (weekly) WEEKLY else 0, list.first().time, last.time, list.size, saved, maturedAmount)
    }
    private fun inferWeekly(list: List<DpsPayment>): Boolean? {
        if (list.size < 2) return null
        val gaps = list.zipWithNext { a,b -> (b.time-a.time)/DAY_MS }.sorted()
        return gaps[gaps.size/2] <= 10
    }
}
