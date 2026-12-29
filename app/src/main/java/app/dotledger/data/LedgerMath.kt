package app.dotledger.data

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.sms.DpsSms
import app.dotledger.sms.SmsParser
import app.dotledger.sms.TxnTag
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** The lender's SMS announcing an installment of [amount] on [due] (epoch day), received at [time]. */
data class LoanDueNotice(val amount: Long, val due: Long, val time: Long)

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
        val installmentsCovered = covered(paid, d.amount)
        val next = LocalDate.ofEpochDay(d.firstDue).plusMonths(installmentsCovered).toEpochDay()
        return d.copy(paid = paid, active = !closed && !d.userStopped, nextDue = maxOf(d.nextDue, next))
    }

    /** Installments paid by [paid]; paying early costs up to 1% less interest and still counts in full. */
    private fun covered(paid: Long, installment: Long): Long = if (installment > 0) (paid + paid / 100) / installment else 0

    private fun sameInstallment(d: DueEntity, amount: Long) = abs(d.amount - amount) <= maxOf(TOLERANCE, d.amount / 100)

    /**
     * Picks the loan a repayment belongs to. bKash repayment SMS don't name the loan, so prefer the
     * one with that installment, then one the payment pays off, otherwise the oldest still open.
     */
    fun target(open: List<DueEntity>, amount: Long): DueEntity? =
        open.firstOrNull { sameInstallment(it, amount) }
            ?: open.firstOrNull { remaining(it) in 1..(amount + TOLERANCE) }
            ?: open.firstOrNull()

    /**
     * Recomputes every loan from scratch: start unpaid, then apply each repayment
     * (time to amount) in time order. The lender's latest [notices] then set the due date of their loan.
     */
    fun replay(loans: List<DueEntity>, repayments: List<Pair<Long, Long>>, notices: List<LoanDueNotice> = emptyList()): List<DueEntity> {
        val state = loans.sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { it.copy(paid = 0, nextDue = it.firstDue, active = !it.userStopped) }
            .toMutableList()
        val applied = HashMap<Long, MutableList<Pair<Long, Long>>>()
        for ((time, amount) in repayments.sortedBy { it.first }) {
            val open = state.filter { it.active && it.createdAt <= time }
            val chosen = target(open, amount) ?: continue
            state[state.indexOf(chosen)] = withPayment(chosen, amount)
            applied.getOrPut(chosen.id) { mutableListOf() } += time to amount
        }
        val dated = HashSet<Long>()
        for (n in notices.sortedByDescending { it.time }) {
            val i = state.indexOfFirst { it.active && it.id !in dated && it.createdAt <= n.time && sameInstallment(it, n.amount) }
            if (i < 0) continue
            val loan = state[i]
            val since = applied[loan.id].orEmpty().filter { it.first > n.time }.sumOf { it.second }
            state[i] = loan.copy(nextDue = LocalDate.ofEpochDay(n.due).plusMonths(covered(since, loan.amount)).toEpochDay())
            dated += loan.id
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
    val maturedAt: Long? = null,
) {
    val matured: Boolean get() = maturedAmount != null
}

/**
 * Rebuilds DPS plans per provider. The bKash payment SMS and the provider's confirmation of the
 * same installment arrive within minutes, so payments of the same amount within two days merge.
 * A maturity notice ends the plan; later payments start the next one.
 */
object DpsPlanner {
    /** Wallet installments among the recorded entries. A "DPS Payment" counts even if moved to another category. */
    fun walletPayments(txns: List<TxnEntity>): List<DpsPayment> = txns
        .filter { it.direction == Direction.OUT.name && (it.category == Categories.DPS ||
            it.source != TxnSource.MANUAL && SmsParser.tagFor(Direction.OUT, it.body.orEmpty()) == TxnTag.DPS) }
        .map { DpsPayment(DpsSms.providerOf(it.counterparty, it.body.takeIf { _ -> it.source == TxnSource.STATEMENT }), it.timestamp, it.amount) }

    /**
     * The next date on the plan's own schedule, which starts on [firstPaid]. A payment a day late or
     * early counts for its nearest date, so a Monday plan stays on Mondays.
     */
    fun nextDue(firstPaid: LocalDate, lastPaid: LocalDate, everyDays: Int): LocalDate {
        val days = ChronoUnit.DAYS.between(firstPaid, lastPaid)
        if (everyDays > 0) return firstPaid.plusDays(((days + everyDays / 2) / everyDays + 1) * everyDays)
        val month = ChronoUnit.MONTHS.between(firstPaid, lastPaid)
        val nearest = if (abs(ChronoUnit.DAYS.between(firstPaid.plusMonths(month + 1), lastPaid)) <
            ChronoUnit.DAYS.between(firstPaid.plusMonths(month), lastPaid)) month + 1 else month
        return firstPaid.plusMonths(nearest + 1)
    }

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
            val notices = maturities.filter { it.provider == provider }.sortedBy { it.time }.let { if (tails.size > 1) attribute(it, confirmed) else it }
            val merged = (confirmed + when (tails.size) {
                0 -> wallets
                1 -> wallets.map { it.copy(accountTail = tails.single()) }
                else -> assign(wallets, confirmed, notices)
            }).sortedBy { it.time }
            val groups = merged.groupBy { it.accountTail }
            var seq = 0
            val inherited = source.mapNotNull { it.weekly }.lastOrNull()
            for ((tail, stream) in groups.entries.sortedBy { it.value.first().time }) {
                val ends = notices.filter { it.accountTail == tail || it.accountTail == null && groups.size == 1 }
                var current = mutableListOf<DpsPayment>()
                var frequency = inherited
                var generation = 0L
                fun close(end: DpsMaturity?) {
                    if (current.isEmpty()) return
                    val p = build(provider, ++seq, current, end?.amount, frequency)
                    result += p.copy(identity = "dps:${provider.lowercase()}:${tail ?: "unassigned"}:$generation", maturedAt = end?.time)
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

    /** Names the account of a maturity notice that doesn't state it, when only one account can have matured. */
    private fun attribute(notices: List<DpsMaturity>, confirmed: List<DpsPayment>): List<DpsMaturity> {
        val accounts = confirmed.filter { it.accountTail != null }.groupBy { it.accountTail }
        val known = notices.filter { it.accountTail != null }.toMutableList()
        return notices.map { n ->
            if (n.accountTail != null) return@map n
            val tail = accounts.filter { (tail, list) ->
                val last = list.last().time
                list.first().time <= n.time && last <= n.time && known.none { it.accountTail == tail && it.time >= last }
            }.keys.singleOrNull() ?: return@map n
            n.copy(accountTail = tail).also { known += it }
        }
    }

    /**
     * Gives each bKash payment the provider hasn't confirmed yet to the account it pays: one that is
     * running at that moment with the same installment. With several, it is the one whose due date is
     * nearest; the provider's own SMS later confirms or corrects it.
     */
    private fun assign(wallets: List<DpsPayment>, confirmed: List<DpsPayment>, notices: List<DpsMaturity>): List<DpsPayment> {
        val paid = confirmed.filter { it.accountTail != null }.groupByTo(mutableMapOf()) { it.accountTail }
        return wallets.sortedBy { it.time }.map { w ->
            val running = paid.mapValues { (tail, list) ->
                val ends = notices.filter { it.accountTail == tail }.map { it.time }
                val from = ends.filter { it < w.time }.maxOrNull() ?: Long.MIN_VALUE
                val to = ends.filter { it >= w.time }.minOrNull() ?: Long.MAX_VALUE
                list.filter { it.time > from && it.time <= to }
            }.filterValues { list -> list.any { it.amount == w.amount } }
            val started = running.filterValues { list -> list.any { it.time <= w.time } }.ifEmpty { running }
            val tail = started.minByOrNull { (_, list) ->
                val every = if (list.mapNotNull { it.weekly }.lastOrNull() == false) 30 else WEEKLY
                kotlin.math.abs(w.time - (list.filter { it.time <= w.time }.maxOfOrNull { it.time } ?: list.minOf { it.time }) - every * DAY_MS)
            }?.key ?: return@map w
            w.copy(accountTail = tail).also { paid.getValue(tail) += it }
        }
    }

    private fun build(provider: String, seq: Int, list: List<DpsPayment>, maturedAmount: Long?, inherited: Boolean?): DpsPlan {
        val stated = list.mapNotNull { it.weekly }.lastOrNull()
        // The provider's own word first, then the payment dates; a plan with neither is weekly.
        val weekly = stated ?: inherited ?: inferWeekly(list) ?: true
        val last = list.last()
        val snapshotIndex = list.indexOfLast { it.balance != null }
        val saved = if (snapshotIndex >= 0) list[snapshotIndex].balance!! + list.drop(snapshotIndex+1).sumOf { it.amount } else list.sumOf { it.amount }
        return DpsPlan(provider, seq, list.mapNotNull { it.accountTail }.lastOrNull(), last.amount,
            if (weekly) WEEKLY else 0, list.first().time, last.time, list.size, saved, maturedAmount)
    }
    private fun inferWeekly(list: List<DpsPayment>): Boolean? {
        if (list.size < 2) return null
        val gaps = list.zipWithNext { a,b -> (b.time-a.time)/DAY_MS }.sorted()
        // Only calendar-month gaps mean monthly; two or three weeks is a weekly plan with a payment missing.
        return gaps[gaps.size/2] !in 29..32
    }
}
