package app.dotledger.data

import android.content.Context
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.notify.NoticeTone
import app.dotledger.sms.DpsSms
import app.dotledger.sms.ParseResult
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

    /** Remembers the due date the lender announced, so rebuilds keep it. Returns false if already known. */
    suspend fun addLoanDue(notice: ParseResult.LoanDue, timestamp: Long): Boolean = mutations.run {
        dao.insertDpsEvent(
            DpsEventEntity(
                provider = notice.account.name, type = LOAN_DUE, amount = notice.amount, accountTail = notice.due.toString(),
                timestamp = timestamp, dedupeKey = "loan-due:${notice.account.name}:${notice.due}:${notice.amount}",
            ),
        ) != -1L
    }

    /** Recomputes every loan from the recorded repayments and the lender's due notices. */
    suspend fun rebuildLoans(txns: List<TxnEntity>): List<DueEntity> = mutations.run {
        val repayments = txns
            .filter { it.direction == Direction.OUT.name && it.category == Categories.LOAN_REPAY }
            .map { it.timestamp to it.amount }
        val notices = dao.dpsEvents().filter { it.type == LOAN_DUE }.mapNotNull { e ->
            runCatching { LocalDate.parse(e.accountTail.orEmpty()) }.getOrNull()?.let { LoanDueNotice(e.amount, it.toEpochDay(), e.timestamp) }
        }
        val before = dao.allLoans().associateBy { it.id }
        val replayed = LoanMath.replay(before.values.toList(), repayments, notices)
        dao.updateDues(replayed)
        replayed.forEach { clearObsoleteReminder(before.getValue(it.id), it) }
        replayed.filter { it.paid != before.getValue(it.id).paid }
    }

    /** A repayment SMS that just arrived: updates its loan and says where the loan stands. */
    suspend fun onLoanRepayment(txns: List<TxnEntity>, amount: Long) = mutations.run {
        val updated = rebuildLoans(txns).lastOrNull() ?: return@run
        Notifier.activity(
            context, "Loan repayment · ৳${Util.money(amount)}",
            if (!updated.active) "${updated.title} is fully repaid."
            else "${updated.title}: ৳${Util.money(LoanMath.remaining(updated))} left · next due ${Util.dayLabel(updated.nextDue)}.",
            tone=NoticeTone.SUCCESS,
        )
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
        val plan = relevant.maxByOrNull { it.lastPaid } ?: return@run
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
                    "next due ${Util.dayLabel(nextDue(plan))} ($every).",
            )
        }
    }

    /**
     * Rebuilds every DPS plan from bKash payments and provider SMS. Each plan is one due row
     * ("dps:<provider>:<n>"); a matured plan stays as an inactive row for history.
     */
    private suspend fun rebuildDps(txns: List<TxnEntity>): List<DpsPlan> {
        // Older versions could store one late SMS twice; the balance identifies the installment.
        val events = dao.dpsEvents().filter { it.type != LOAN_DUE }
            .distinctBy { if (it.balance != null || it.type == MATURED) listOf(it.provider, it.type, it.accountTail, it.amount, it.balance) else listOf(it.id) }
        val payments = DpsPlanner.walletPayments(txns) +
            events.filter { it.type == INSTALLMENT }
                .map { DpsPayment(it.provider, it.timestamp, it.amount, it.balance, it.weekly, it.accountTail) }
        val maturities = events.filter { it.type == MATURED }.map { DpsMaturity(it.provider, it.timestamp, it.amount, it.accountTail) }
        val plans = DpsPlanner.plan(payments, maturities)

        val existing = dao.dpsDues()
        val kept = HashSet<Long>()
        for (plan in plans) {
            val key = plan.identity
            val same = existing.firstOrNull { it.dedupeKey == key }
            // Rows from older versions ("dps:<counterparty>") carry over their reminder state.
            val legacy = existing.filter { it.id !in kept && it.title.contains(plan.provider, true) &&
                it.firstDue == Util.dateOf(plan.firstPaid).toEpochDay() && it.amount == plan.amount }.singleOrNull()
            val old = same ?: legacy
            val next = nextDue(plan)
            // Without a maturity SMS a plan ends quietly once several installments in a row are missing.
            val lapsed = next + LAPSED_INTERVALS * (if (plan.everyDays > 0) plan.everyDays else 30) < LocalDate.now().toEpochDay()
            val row = DueEntity(
                id = old?.id ?: 0,
                kind = DueKind.DPS,
                title = "${plan.provider} DPS" + (plan.accountTail?.let { " ··$it" } ?: " · unassigned"),
                amount = plan.amount,
                firstDue = Util.dateOf(plan.firstPaid).toEpochDay(),
                // A finished plan keeps the day it matured.
                nextDue = plan.maturedAt?.let { Util.dateOf(it).toEpochDay() } ?: next,
                paid = plan.saved,
                principal = plan.maturedAmount,
                active = !plan.matured && !lapsed,
                createdAt = plan.firstPaid,
                dedupeKey = key,
                lastNotified = old?.lastNotified,
                everyDays = plan.everyDays,
            )
            if (old == null) kept += dao.insertDue(row) else {
                dao.updateDue(row)
                clearObsoleteReminder(old, row)
                kept += old.id
            }
        }
        existing.filter { it.id !in kept }.forEach {
            dao.deleteDue(it.id)
            Notifier.cancelReminder(context, it.id)
        }
        return plans
    }

    private fun nextDue(plan: DpsPlan): Long =
        DpsPlanner.nextDue(Util.dateOf(plan.firstPaid), Util.dateOf(plan.lastPaid), plan.everyDays).toEpochDay()

    // ---------------- all dues ----------------

    /**
     * Recomputes loans and DPS from the recorded history, so repayments that arrived before the
     * loan logic existed (or via a statement) are counted.
     */
    suspend fun rebuild(txns: List<TxnEntity>) = mutations.run {
        rebuildLoans(txns)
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
                    if (d.kind == DueKind.CUSTOM) "" else " No payment SMS yet; this clears by itself when it arrives"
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

    /** Stops one of the user's own reminders. Loans and DPS follow their SMS instead. */
    suspend fun stop(d: DueEntity) = save(d.copy(active = false, userStopped = true))

    suspend fun save(d: DueEntity) = mutations.run {
        if (d.id == 0L) dao.insertDue(d) else {
            val before = dao.allDues().firstOrNull { it.id == d.id }
            dao.updateDue(d)
            if (before != null) clearObsoleteReminder(before, d)
        }
        DuesWidget.refresh(context)
    }

    /** "Paid" on one of the user's own reminders: moves it one interval ahead. */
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
        const val LAPSED_INTERVALS = 5

        /** A lender's due notice; [DpsEventEntity.accountTail] holds the ISO due date. */
        const val LOAN_DUE = "LOAN_DUE"
    }
}
