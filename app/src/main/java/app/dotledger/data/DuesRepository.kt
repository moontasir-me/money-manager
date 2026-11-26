package app.dotledger.data

import android.content.Context
import app.dotledger.notify.Notifier
import app.dotledger.sms.ParseResult
import app.dotledger.widget.DuesWidget
import java.time.LocalDate

/** Loans, DPS and manual reminders: creation from SMS, repayment tracking and reminder notifications. */
class DuesRepository(private val context: Context, private val dao: LedgerDao) {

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

    /** A DPS payment moves that DPS's next due date to one month after the payment. */
    suspend fun recordDpsPayment(title: String, amount: Long, timestamp: Long, live: Boolean) {
        val key = "dps:" + title.trim().lowercase()
        val next = Util.dateOf(timestamp).plusMonths(1).toEpochDay()
        val existing = dao.dueByKey(key)
        if (existing == null) {
            dao.insertDue(
                DueEntity(
                    kind = DueKind.DPS, title = "DPS · $title", amount = amount, firstDue = next,
                    nextDue = next, createdAt = timestamp, dedupeKey = key,
                ),
            )
        } else {
            dao.updateDue(existing.copy(amount = amount, active = true, nextDue = maxOf(existing.nextDue, next)))
        }
        if (live) {
            val shown = maxOf(existing?.nextDue ?: next, next)
            Notifier.activity(context, "DPS paid · ৳${Util.money(amount)}", "$title · next due ${Util.dayLabel(shown)}.")
        }
    }

    /**
     * Applies a repayment to an open loan: one it pays off (≈ remaining principal), otherwise the
     * oldest. bKash repayment SMS don't name the loan, so this is a best guess the user can edit.
     */
    suspend fun recordLoanRepayment(amount: Long, timestamp: Long, live: Boolean) {
        val loans = dao.openLoans().filter { it.createdAt <= timestamp }
        if (loans.isEmpty()) return
        val target = loans.firstOrNull { (it.remaining()) in 1..(amount + PAISA_TOLERANCE) } ?: loans.first()
        val updated = target.withPayment(amount)
        dao.updateDue(updated)
        if (live) {
            Notifier.activity(
                context, "Loan repayment · ৳${Util.money(amount)}",
                if (!updated.active) "${target.title} is fully repaid."
                else "${target.title}: ৳${Util.money(updated.remaining())} left · next due ${Util.dayLabel(updated.nextDue)}.",
            )
        }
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

    suspend fun save(d: DueEntity) {
        if (d.id == 0L) dao.insertDue(d) else dao.updateDue(d)
        DuesWidget.refresh(context)
    }

    /** Manual "paid": a loan counts one installment, anything else moves a month ahead. */
    suspend fun markPaid(d: DueEntity) {
        dao.updateDue(
            if (d.kind == DueKind.LOAN) d.withPayment(d.amount)
            else d.copy(nextDue = LocalDate.ofEpochDay(d.nextDue).plusMonths(1).toEpochDay()),
        )
        DuesWidget.refresh(context)
    }

    private fun DueEntity.remaining(): Long = ((principal ?: 0L) - paid).coerceAtLeast(0L)

    private fun DueEntity.withPayment(amount: Long): DueEntity {
        val newPaid = paid + amount
        val closed = (principal ?: 0L) > 0 && newPaid >= (principal ?: 0L) - PAISA_TOLERANCE
        val covered = if (this.amount > 0) newPaid / this.amount else 0
        val next = LocalDate.ofEpochDay(firstDue).plusMonths(covered).toEpochDay()
        return copy(paid = newPaid, active = !closed, nextDue = maxOf(nextDue, next))
    }

    private companion object {
        /** Early pay-offs often differ by a few paisa of interest; treat ৳1 as "paid off". */
        const val PAISA_TOLERANCE = 100L
    }
}
