package app.dotledger.data

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.sms.SmsParser
import app.dotledger.sms.TxnTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LedgerMathTest {

    private val day = 86_400_000L

    private fun loan(id: Long, principal: Long, installment: Long, created: Long, firstDue: LocalDate, stopped: Boolean = false) =
        DueEntity(
            id = id, kind = DueKind.LOAN, title = "City Bank loan", amount = installment,
            firstDue = firstDue.toEpochDay(), nextDue = firstDue.toEpochDay(), principal = principal,
            createdAt = created, dedupeKey = "loan:$id", userStopped = stopped,
        )

    @Test fun payoffClosesTheMatchingLoan() {
        val due = LocalDate.of(2026, 12, 22)
        val loans = listOf(
            loan(1, 400_000, 137_420, created = 1 * day, firstDue = due),   // 4,000
            loan(2, 50_000, 17_178, created = 5 * day, firstDue = due),     // 500
        )
        // 500.25 pays off the 500 loan exactly; 271 goes to the oldest.
        val out = LoanMath.replay(loans, listOf(6 * day to 27_100L, 6 * day to 50_025L))
        val big = out.first { it.id == 1L }
        val small = out.first { it.id == 2L }
        assertFalse(small.active)
        assertTrue(big.active)
        assertEquals(27_100L, big.paid)
    }

    @Test fun installmentsMoveNextDueThenClose() {
        val first = LocalDate.of(2026, 12, 16)
        val l = loan(1, 400_000, 137_420, created = 0, firstDue = first)
        val one = LoanMath.replay(listOf(l), listOf(day to 137_420L)).single()
        assertEquals(first.plusMonths(1).toEpochDay(), one.nextDue)
        assertTrue(one.active)
        val all = LoanMath.replay(listOf(l), List(3) { (it + 1) * day to 137_420L }).single()
        assertFalse(all.active)
    }

    @Test fun replayIsIdempotentAndIgnoresRepaymentsBeforeTheLoan() {
        val l = loan(1, 100_000, 50_000, created = 10 * day, firstDue = LocalDate.of(2026, 12, 1))
        val reps = listOf(day to 100_000L)               // before the loan existed
        val once = LoanMath.replay(listOf(l), reps)
        assertEquals(once, LoanMath.replay(once, reps))
        assertTrue(once.single().active)
        assertEquals(0L, once.single().paid)
    }

    @Test fun stoppedLoansStayStopped() {
        val l = loan(1, 100_000, 50_000, created = 0, firstDue = LocalDate.of(2026, 12, 1), stopped = true)
        assertFalse(LoanMath.replay(listOf(l), emptyList()).single().active)
    }

    private fun txn(id: Long, account: Account, dir: Direction, amount: Long, time: Long, category: String = "Other", locked: Boolean = false) =
        TxnEntity(
            id = id, account = account.name, direction = dir.name, amount = amount, category = category,
            timestamp = time, source = TxnSource.SMS, dedupeKey = "k$id", categoryLocked = locked,
        )

    @Test fun ownTransfersArePaired() {
        val t = listOf(
            txn(1, Account.EBL, Direction.OUT, 1_500_000, 10 * day, Categories.SELF_TRANSFER),
            txn(2, Account.DBBL, Direction.IN, 1_500_000, 10 * day + 3_600_000, "Received"),
            txn(3, Account.BKASH, Direction.OUT, 50_000, 10 * day, "Sent"),            // no partner
            txn(4, Account.EBL, Direction.IN, 1_500_000, 13 * day, "Received"),       // too late
            txn(5, Account.DBBL, Direction.OUT, 20_000, 2 * day, "Sent", locked = true),
            txn(6, Account.BKASH, Direction.IN, 20_000, 2 * day, "Received"),          // partner is locked
        )
        assertEquals(setOf(1L, 2L), TransferPairing.selfTransferIds(t))
    }

    @Test fun unrelatedEqualAmountsAreNotHiddenAsTransfers() {
        assertTrue(TransferPairing.selfTransferIds(listOf(
            txn(1, Account.EBL, Direction.OUT, 50000, day, "Shopping"),
            txn(2, Account.DBBL, Direction.IN, 50000, day, "Salary"),
            txn(3, Account.BKASH, Direction.OUT, 30000, day, "Sent"),
            txn(4, Account.EBL, Direction.IN, 30000, day, "Received"),
        )).isEmpty())
    }

    @Test fun loanAndDpsAreNeverPaired() {
        val t = listOf(
            txn(1, Account.BKASH, Direction.OUT, 100_000, day, Categories.DPS),
            txn(2, Account.EBL, Direction.IN, 100_000, day, "Received"),
        )
        assertTrue(TransferPairing.selfTransferIds(t).isEmpty())
    }

    @Test fun statementDescriptionsAreTagged() {
        assertEquals(TxnTag.LOAN_REPAY, SmsParser.tagFor(Direction.OUT, "Digital Loan Repayment City Bank"))
        assertEquals(TxnTag.DPS, SmsParser.tagFor(Direction.OUT, "DPS Payment IDLC Finance"))
        assertEquals(TxnTag.LOAN_IN, SmsParser.tagFor(Direction.IN, "Digital Loan Disbursement"))
    }
}
