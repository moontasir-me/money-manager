package app.dotledger.statement

import app.dotledger.model.Account
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Synthetic statements in the common layouts. Replace with real (masked) ones when available. */
class StatementTest {

    @Test fun bankPdfLayoutWithRunningBalance() {
        val text = """
            Eastern Bank PLC  Statement of Account
            Account No: 000XXXX000   Period: 01-Oct-2026 to 31-Oct-2026
            Date        Particulars                      Withdrawal     Deposit       Balance
            Opening Balance                                                          4,088.30
            05-Oct-2026 NPSB FUND TRANSFER                             10,000.00     14,088.30
            07-Oct-2026 EBL Account Transfer              14,000.00                     88.30
            12-Oct-2026 POS SHWAPNO DHANMONDI
                        CARD 4000XXXX                       1,250.00                 -1,161.70
            Closing Balance                                                         -1,161.70
        """.trimIndent()
        val s = StatementParser.parse(text)
        assertEquals(Account.EBL, s.account)
        assertEquals(408_830L, s.opening)
        assertEquals(-116_170L, s.closing)
        assertEquals(3, s.rows.size)
        assertEquals(1_000_000L, s.rows[0].amount)
        assertEquals(-1_400_000L, s.rows[1].amount)
        assertEquals(-125_000L, s.rows[2].amount)
        assertEquals(YearMonth.of(2026, 10), s.month)
    }

    @Test fun newestFirstAndSlashDates() {
        val text = """
            bKash Statement
            23/10/2026 Send Money 01800000000 500.00 4,500.00
            20/10/2026 Cash In 01500000000 5,000.00 5,000.00
        """.trimIndent()
        val s = StatementParser.parse(text)
        assertEquals(Account.BKASH, s.account)
        assertEquals(listOf(500_000L, -50_000L), s.rows.map { it.amount })
        assertEquals(LocalDate.of(2026, 10, 20), s.rows[0].date)
    }

    @Test fun csvWithDebitCreditColumns() {
        val csv = """
            Date,Description,Debit,Credit,Balance
            2026-10-01,Salary,0.00,"20,000.00","20,350.25"
            2026-10-09,Add Money,"1,200.00",0.00,"19,150.25"
        """.trimIndent()
        val s = StatementParser.parse(StatementParser.csvToText(csv), Account.DBBL)
        assertEquals(listOf(2_000_000L, -120_000L), s.rows.map { it.amount })
        assertEquals(1_915_025L, s.closing)
    }

    @Test fun reconcileMatchesFeesAndFindsGaps() {
        val d = LocalDate.of(2026, 10, 10)
        val rows = listOf(
            StmtRow(d, -100_000L, null, "Cash Out"),          // amount
            StmtRow(d, -1_850L, null, "Cash Out Charge"),     // separate fee row
            StmtRow(d.plusDays(1), 50_000L, null, "Received"),
            StmtRow(d.plusDays(2), -25_000L, null, "Payment"), // not in app → missing
        )
        val app = listOf(
            AppTx(1, d, -100_000L, 1_850L),
            AppTx(2, d.plusDays(2), 50_000L, 0),   // one day off – still matched
            AppTx(3, d.plusDays(3), -9_900L, 0),   // not in statement → extra (inside period? no, after last row)
            AppTx(4, d.plusDays(1), -7_700L, 0),   // inside period, not in statement → extra
        )
        val r = Reconciler.reconcile(rows, app)
        assertEquals(3, r.matched)
        assertEquals(listOf(-25_000L), r.missing.map { it.amount })
        assertEquals(listOf(4L), r.extra.map { it.id })
    }

    @Test fun reconcileCombinedFeeRow() {
        val d = LocalDate.of(2026, 10, 10)
        val r = Reconciler.reconcile(listOf(StmtRow(d, -101_850L, null, "Cash Out")), listOf(AppTx(1, d, -100_000L, 1_850L)))
        assertEquals(1, r.matched)
        assertEquals(0, r.missing.size)
    }
}
