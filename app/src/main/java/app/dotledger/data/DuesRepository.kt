package app.dotledger.data

import android.content.Context
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.sms.DpsSms
import app.dotledger.sms.ParseResult
import app.dotledger.widget.DuesWidget
import java.time.LocalDate

/** Loans, DPS plans and manual reminders: built from SMS / statements, plus reminder notifications. */
class DuesRepository(private val context: Context, private val dao: LedgerDao) {

    // ---------------- loans ----------------

    /** A bKash "Loan of Tk X … first repayment due on D" notice becomes an open loan. Returns false if already known. */
    suspend fun addLoan(notice: ParseResult.LoanNotice, key: String, timestamp: Long, live: Boolean): Boolean {
        val due = notice.firstDue.toEpochDay()
        val id = dao.insertDue(
            DueEntity(
                kind = DueKind.LOAN, title = "${notice.lender} loan", amount = notice.installment,
                firstDue = due, nextDue = due, principal = notice.principal, createdAt = timestamp,
                dedupeKey = "loan:$key",
            ),
        )
        if (id == -1L) return false
        if (live) {
            Notifier.activity(
                context, "Loan · ${notice.lender} · ৳${Util.money(notice.principal)}",
                "First repayment ৳${Util.money(notice.installment)} due ${Util.dayLabel(due)}.",
            )
        }
        return true
    }

    /**
     * Applies a repayment to an open loan: one it pays off (≈ remaining principal), otherwise the
     * oldest. bKash repayment SMS don't name the loan, so this is a best guess the user can edit.
     */
    suspend fun recordLoanRepayment(amount: Long, timestamp: Long, live: Boolean) {
        val loans = dao.openLoans().filter { it.createdAt <= timestamp }
        val target = LoanMath.target(loans, amount) ?: return
        val updated = LoanMath.withPayment(target, amount)
        dao.updateDue(updated)
        if (live) {
            Notifier.activity(
                context, "Loan repayment · ৳${Util.money(amount)}",
                if (!updated.active) "${target.title} is fully repaid."
                else "${target.title}: ৳${Util.money(LoanMath.remaining(updated))} left · next due ${Util.dayLabel(updated.nextDue)}.",
            )
        }
    }

    // ---------------- DPS ----------------

    /** Stores a provider SMS (IDLC installment / maturity). Returns false if it was already recorded. */
    suspend fun addDpsEvent(event: DpsSms.Event, key: String, timestamp: Long): Boolean {
        val entity = when (event) {
            is DpsSms.Event.Installment -> DpsEventEntity(
                provider = event.provider, type = INSTALLMENT, amount = event.amount, balance = event.balance,
                weekly = event.weekly, accountTail = event.accountTail, timestamp = timestamp, dedupeKey = key,
            )
            is DpsSms.Event.Matured -> DpsEventEntity(
                provider = event.provider, type = MATURED, amount = event.amount, weekly = event.weekly,
                timestamp = timestamp, dedupeKey = key,
            )
        }
        return dao.insertDpsEvent(entity) != -1L
    }

    /** Recomputes the provider's plans and, for a live SMS, tells the user where the plan stands. */
    suspend fun onDpsActivity(provider: String, txns: List<TxnEntity>, live: Boolean) {
        val plans = rebuildDps(txns)
        if (!live) return
        val plan = plans.filter { it.provider == provider }.maxByOrNull { it.seq } ?: return
        val every = if (plan.everyDays == DpsPlanner.WEEKLY) "weekly" else "monthly"
        if (plan.matured) {
            Notifier.dps(
                context, provider, "$provider DPS matured · ৳${Util.money(plan.maturedAmount ?: 0)}",
                "Plan closed after ${plan.installments} installments. Reminders stopped.",
            )
        } else {
            Notifier.dps(
                context, provider, "$provider DPS · ৳${Util.money(plan.amount)} paid",
                "Saved ৳${Util.money(plan.saved)} · ${plan.installments} installments · " +
                    "next due ${Util.dayLabel(nextDue(plan.lastPaid, plan.everyDays))} ($every).",
            )
        }
    }

    /**
     * Rebuilds every DPS plan from bKash payments and provider SMS. Each plan is one due row
     * ("dps:<provider>:<n>"); a matured plan stays as an inactive row for history.
     */
    private suspend fun rebuildDps(txns: List<TxnEntity>): List<DpsPlan> {
        val events = dao.dpsEvents()
        val payments = txns
            .filter { it.direction == Direction.OUT.name && it.category == Categories.DPS }
            .map { DpsPayment(DpsSms.providerOf(it.counterparty ?: "DPS"), it.timestamp, it.amount) } +
            events.filter { it.type == INSTALLMENT }
                .map { DpsPayment(it.provider, it.timestamp, it.amount, it.balance, it.weekly, it.accountTail) }
        val maturities = events.filter { it.type == MATURED }.map { DpsMaturity(it.provider, it.timestamp, it.amount) }
        val plans = DpsPlanner.plan(payments, maturities)

        val existing = dao.dpsDues()
        val kept = HashSet<Long>()
        for (plan in plans) {
            val key = "dps:${plan.provider.lowercase()}:${plan.seq}"
            val same = existing.firstOrNull { it.dedupeKey == key }
            // Rows from older versions ("dps:<counterparty>") carry over their stop / reminder state.
            val legacy = existing.firstOrNull { it.id !in kept && it.dedupeKey.count { c -> c == ':' } == 1 && it.title.contains(plan.provider, true) }
            val old = same ?: legacy
            val computed = nextDue(plan.lastPaid, plan.everyDays)
            val row = DueEntity(
                id = old?.id ?: 0,
                kind = DueKind.DPS,
                title = "${plan.provider} DPS" + (plan.accountTail?.let { " ··$it" } ?: ""),
                amount = plan.amount,
                firstDue = Util.dateOf(plan.firstPaid).toEpochDay(),
                // A manual "Paid" on the same plan may have moved it further ahead.
                nextDue = if (same != null) maxOf(same.nextDue, computed) else computed,
                paid = plan.saved,
                principal = plan.maturedAmount,
                active = !plan.matured && old?.userStopped != true,
                createdAt = plan.firstPaid,
                dedupeKey = key,
                lastNotified = old?.lastNotified,
                userStopped = old?.userStopped ?: false,
                everyDays = plan.everyDays,
            )
            if (old == null) kept += dao.insertDue(row) else {
                dao.updateDue(row)
                kept += old.id
            }
        }
        existing.filter { it.id !in kept }.forEach { dao.deleteDue(it.id) }
        return plans
    }

    private fun nextDue(lastPaid: Long, everyDays: Int): Long {
        val date = Util.dateOf(lastPaid)
        return (if (everyDays > 0) date.plusDays(everyDays.toLong()) else date.plusMonths(1)).toEpochDay()
    }

    // ---------------- all dues ----------------

    /**
     * Recomputes loans and DPS from the recorded history, so repayments that arrived before the
     * loan logic existed (or via a statement) are counted.
     */
    suspend fun rebuild(txns: List<TxnEntity>) {
        val repayments = txns
            .filter { it.direction == Direction.OUT.name && it.category == Categories.LOAN_REPAY }
            .map { it.timestamp to it.amount }
        dao.updateDues(LoanMath.replay(dao.allLoans(), repayments))
        rebuildDps(txns)
    }

    /** Posts reminders 3 days before, 1 day before, on the day, and once when overdue. Each fires once. */
    suspend fun sendDueReminders(today: LocalDate = LocalDate.now()) {
        for (d in dao.activeDues()) {
            val days = d.nextDue - today.toEpochDay()
            val stage = when {
                days < 0 -> "late"
                days == 0L -> "0"
                days == 1L -> "1"
                days in 2..3 -> "3"
                else -> continue
            }
            val key = "${d.nextDue}:$stage"
            if (d.lastNotified == key) continue
            val text = when (stage) {
                "late" -> "was due ${Util.dayLabel(d.nextDue)} — overdue"
                "0" -> "is due today"
                "1" -> "is due tomorrow"
                else -> "is due in $days days (${Util.dayLabel(d.nextDue)})"
            }
            Notifier.reminder(context, d.id, "${d.title} · ৳${Util.money(d.amount)}", "Payment $text.")
            dao.updateDue(d.copy(lastNotified = key))
        }
    }

    /** Stops reminders for good; survives rebuilds. */
    suspend fun stop(d: DueEntity) = save(d.copy(active = false, userStopped = true))

    suspend fun save(d: DueEntity) {
        if (d.id == 0L) dao.insertDue(d) else dao.updateDue(d)
        DuesWidget.refresh(context)
    }

    /** Manual "paid": moves the due one interval ahead (a week for weekly plans, else a month). */
    suspend fun markPaid(d: DueEntity) {
        val next = LocalDate.ofEpochDay(d.nextDue)
        dao.updateDue(d.copy(nextDue = (if (d.everyDays > 0) next.plusDays(d.everyDays.toLong()) else next.plusMonths(1)).toEpochDay()))
        DuesWidget.refresh(context)
    }

    private companion object {
        const val INSTALLMENT = "INSTALLMENT"
        const val MATURED = "MATURED"
    }
}
