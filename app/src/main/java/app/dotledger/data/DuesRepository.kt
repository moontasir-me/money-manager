package app.dotledger.data

import android.content.Context
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.notify.NoticeTone
import app.dotledger.sms.DpsSms
import app.dotledger.sms.ParseResult
import app.dotledger.sms.SmsParser
import app.dotledger.sms.TxnTag
import app.dotledger.widget.DuesWidget
import java.time.LocalDate

/** Loans, DPS plans and manual reminders: built from SMS / statements, plus reminder notifications. */
class DuesRepository(private val context: Context, private val dao: LedgerDao, private val mutations: Mutations) {

    // ---------------- loans ----------------

    /** A bKash "Loan of Tk X … first repayment due on D" notice becomes an open loan. Returns false if already known. */
    suspend fun addLoan(notice: ParseResult.LoanNotice, key: String, timestamp: Long, live: Boolean): Boolean = mutations.run {
        val due = notice.firstDue.toEpochDay()
        val id = dao.insertDue(
            DueEntity(
                kind = DueKind.LOAN, title = "${notice.lender} loan", amount = notice.installment,
                firstDue = due, nextDue = due, principal = notice.principal, createdAt = timestamp,
                dedupeKey = "loan:$key",
            ),
        )
        if (id == -1L) return@run false
        if (live) {
            Notifier.activity(
                context, "Loan · ${notice.lender} · ৳${Util.money(notice.principal)}",
                "First repayment ৳${Util.money(notice.installment)} due ${Util.dayLabel(due)}.",
            )
        }
        return@run true
    }

    /**
     * Applies a repayment to an open loan: one it pays off (≈ remaining principal), otherwise the
     * oldest. bKash repayment SMS don't name the loan, so this is a best guess the user can edit.
     */
    suspend fun recordLoanRepayment(amount: Long, timestamp: Long, live: Boolean) = mutations.run {
        val loans = dao.openLoans().filter { it.createdAt <= timestamp }
        val target = LoanMath.target(loans, amount) ?: return@run
        val updated = LoanMath.withPayment(target, amount)
        dao.updateDue(updated)
        clearObsoleteReminder(target, updated)
        if (live) {
            Notifier.activity(
                context, "Loan repayment · ৳${Util.money(amount)}",
                if (!updated.active) "${target.title} is fully repaid."
                else "${target.title}: ৳${Util.money(LoanMath.remaining(updated))} left · next due ${Util.dayLabel(updated.nextDue)}.",
                tone=NoticeTone.SUCCESS,
            )
        }
    }

    // ---------------- DPS ----------------

    /** Stores a provider SMS (IDLC installment / maturity). Returns false if it was already recorded. */
    suspend fun addDpsEvent(event: DpsSms.Event, key: String, timestamp: Long): Boolean = mutations.run {
        val entity = when (event) {
            is DpsSms.Event.Installment -> DpsEventEntity(
                provider = event.provider, type = INSTALLMENT, amount = event.amount, balance = event.balance,
                weekly = event.weekly, accountTail = event.accountTail, timestamp = timestamp, dedupeKey = key,
            )
            is DpsSms.Event.Matured -> DpsEventEntity(
                provider = event.provider, type = MATURED, amount = event.amount, weekly = event.weekly, accountTail = event.accountTail,
                timestamp = timestamp, dedupeKey = key,
            )
        }
        return@run dao.insertDpsEvent(entity) != -1L
    }

    /** Recomputes the provider's plans and, for a live SMS, tells the user where the plan stands. */
    suspend fun onDpsActivity(provider: String, txns: List<TxnEntity>, live: Boolean) = mutations.run {
        val plans = rebuildDps(txns)
        if (!live) return@run
        val relevant=plans.filter { it.provider==provider }
        val newest=dao.dpsEvents().filter{it.provider==provider}.maxByOrNull{it.timestamp}
        if(newest?.type==MATURED && newest.accountTail==null && relevant.count{!it.matured}>1) {
            Notifier.activity(context,"$provider maturity needs review","More than one DPS account is active. Review the account before stopping its reminders.",tone=NoticeTone.WARNING)
            return@run
        }
        val plan = relevant.maxByOrNull { it.seq } ?: return@run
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
            .filter { it.direction == Direction.OUT.name && isDps(it) }
            .map { DpsPayment(DpsSms.providerOf(it.counterparty ?: "DPS"), it.timestamp, it.amount) } +
            events.filter { it.type == INSTALLMENT }
                .map { DpsPayment(it.provider, it.timestamp, it.amount, it.balance, it.weekly, it.accountTail) }
        val maturities = events.filter { it.type == MATURED }.map { DpsMaturity(it.provider, it.timestamp, it.amount, it.accountTail) }
        val plans = DpsPlanner.plan(payments, maturities)

        val existing = dao.dpsDues()
        val kept = HashSet<Long>()
        for (plan in plans) {
            val key = plan.identity
            val same = existing.firstOrNull { it.dedupeKey == key }
            // Rows from older versions ("dps:<counterparty>") carry over their stop / reminder state.
            val legacy = existing.filter { it.id !in kept && it.title.contains(plan.provider, true) &&
                it.firstDue == Util.dateOf(plan.firstPaid).toEpochDay() && it.amount == plan.amount }.singleOrNull()
            val old = same ?: legacy
            val computed = nextDue(plan.lastPaid, plan.everyDays)
            val row = DueEntity(
                id = old?.id ?: 0,
                kind = DueKind.DPS,
                title = "${plan.provider} DPS" + (plan.accountTail?.let { " ··$it" } ?: " · unassigned"),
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
                clearObsoleteReminder(old, row)
                kept += old.id
            }
        }
        existing.filter { it.id !in kept && !it.userStopped }.forEach {
            dao.deleteDue(it.id)
            Notifier.cancelReminder(context, it.id)
        }
        return plans
    }

    /** A "DPS Payment" SMS counts as an installment even if the entry was moved to another category. */
    private fun isDps(t: TxnEntity) = t.category == Categories.DPS ||
        t.source != TxnSource.MANUAL && SmsParser.tagFor(Direction.OUT, t.body.orEmpty()) == TxnTag.DPS

    private fun nextDue(lastPaid: Long, everyDays: Int): Long {
        val date = Util.dateOf(lastPaid)
        return (if (everyDays > 0) date.plusDays(everyDays.toLong()) else date.plusMonths(1)).toEpochDay()
    }

    // ---------------- all dues ----------------

    /**
     * Recomputes loans and DPS from the recorded history, so repayments that arrived before the
     * loan logic existed (or via a statement) are counted.
     */
    suspend fun rebuild(txns: List<TxnEntity>) = mutations.run {
        val repayments = txns
            .filter { it.direction == Direction.OUT.name && it.category == Categories.LOAN_REPAY }
            .map { it.timestamp to it.amount }
        val previous = dao.allLoans()
        val replayed = LoanMath.replay(previous, repayments)
        dao.updateDues(replayed)
        val before = previous.associateBy { it.id }
        replayed.forEach { updated -> clearObsoleteReminder(before.getValue(updated.id), updated) }
        rebuildDps(txns)
    }

    /** Posts reminders 3 days before, 1 day before, on the day, and once when overdue. Each fires once. */
    suspend fun sendDueReminders(today: LocalDate = LocalDate.now()) = mutations.run {
        // Also removes notifications left behind by earlier app versions, without touching
        // reminders for other active loans or notification channels.
        val all = dao.allDues()
        all.filter { !it.active || (it.lastNotified != null && !it.lastNotified.startsWith("${it.nextDue}:")) }
            .forEach { Notifier.cancelReminder(context, it.id) }
        for (d in all.filter { it.active }) {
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
                "late" -> "was due ${Util.dayLabel(d.nextDue)}." +
                    if (d.kind == DueKind.CUSTOM) "" else " No payment SMS found. Already paid? Open Ledger to mark it"
                "0" -> "is due today"
                "1" -> "is due tomorrow"
                else -> "is due in $days days (${Util.dayLabel(d.nextDue)})"
            }
            if (Notifier.reminder(context, d.id, "${d.title} · ৳${Util.money(d.amount)}", "Payment $text.",urgent=days<=0)) {
                dao.updateDue(d.copy(lastNotified = key))
            }
        }
    }

    private fun clearObsoleteReminder(before: DueEntity, after: DueEntity) {
        if (!after.active || before.nextDue != after.nextDue) Notifier.cancelReminder(context, after.id)
    }

    /** Stops reminders for good; survives rebuilds. */
    suspend fun stop(d: DueEntity) = save(d.copy(active = false, userStopped = true))

    suspend fun save(d: DueEntity) = mutations.run {
        if (d.id == 0L) dao.insertDue(d) else {
            val before = dao.allDues().firstOrNull { it.id == d.id }
            dao.updateDue(d)
            if (before != null) clearObsoleteReminder(before, d)
        }
        DuesWidget.refresh(context)
    }

    /** Manual "paid": moves the due one interval ahead (a week for weekly plans, else a month). */
    suspend fun markPaid(d: DueEntity) = mutations.run {
        val next = LocalDate.ofEpochDay(d.nextDue)
        val updated = d.copy(nextDue = (if (d.everyDays > 0) next.plusDays(d.everyDays.toLong()) else next.plusMonths(1)).toEpochDay())
        dao.updateDue(updated)
        clearObsoleteReminder(d, updated)
        DuesWidget.refresh(context)
    }

    private companion object {
        const val INSTALLMENT = "INSTALLMENT"
        const val MATURED = "MATURED"
    }
}
