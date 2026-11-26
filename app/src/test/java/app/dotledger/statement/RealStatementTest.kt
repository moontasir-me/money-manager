package app.dotledger.statement

import app.dotledger.model.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * Layouts of the user's real statements (names, numbers and IDs masked), as PDF text
 * extraction returns them: one visual line per text line.
 */
class RealStatementTest {

    private val bkash = """
        www.bkash.com
        16247
        bKash Statement
        CUSTOMER NAME User Type: Customer
        bKash Account Number: 01500000000 Statement Period: 29 May 2026 to 25 Nov 2026
        Issue Date: 26 Nov 2026 11:30 PM
        Overview
        Total Out: 262,752.98
        Total In: 240,220.43
        Date & Time Transaction Type Transaction Details Out In Charge/Fee Balance
        29-May-26 Card to bKash TRX ID: DETOPMQNE0 / DBBL 1,530.00 1,553.69
        03:44:34 AM
        29-May-26 Send Money 01700000001 / TRX ID: DET7PMRNJ1 643.00 -5.00 905.69
        03:49:10 AM
        01-Jun-26 Payment Spotify Premium (Soft Tech Innovation Ltd) / 435.85 469.84
        03:15:34 AM TRX ID: DF12SIKX82
        01-Jun-26 Send Money 01700000002 / TRX ID: DF16SIV8JC / 75.00 544.84
        04:11:15 AM Someone for spotify
        03-Jun-26 DPS Payment IDLC Finance PLC / TRX ID: DF32V39K4K 1,000.00 -455.16
        12:52:03 PM
        03-Jun-26 Loan City Bank / TRX ID: DF33VO62RX 5,000.00 -28.75 4,516.09
        09:38:15 PM
        05-Jun-26 Loan Repayment City Bank / TRX ID: DF540XWGS0 4,000.00 516.09
        11:37:21 PM
        bKash Statement - CUSTOMER NAME Page 1 of 16
        www.bkash.com
        Date & Time Transaction Type Transaction Details Out In Charge/Fee Balance
        06-Jun-26 Cash Out UIU Book Shop / 01300000000 / TRX ID: 500.00 16.09
        01:18:05 PM DF681DVQPW
    """.trimIndent()

    @Test fun bkashStatement() {
        val s = StatementParser.parse(bkash)
        assertEquals(Account.BKASH, s.account)
        assertEquals(8, s.rows.size)
        val r = s.rows
        val card = r[0]
        val send = r[1]
        val pay = r[2]
        val recv = r[3]
        val dps = r[4]
        val loan = r[5]
        val repay = r[6]
        val cash = r[7]

        assertEquals(153_000L, card.amount)                 // Card to bKash → in
        assertEquals(LocalTime.of(3, 44, 34), card.time)
        assertEquals("DETOPMQNE0", card.trxId)

        assertEquals(-64_300L, send.amount)                 // fee column is not the amount
        assertEquals(500L, send.fee)

        assertEquals(-43_585L, pay.amount)
        assertEquals("DF12SIKX82", pay.trxId)               // TrxID on the time line
        assertEquals(LocalTime.of(3, 15, 34), pay.time)

        assertEquals(7_500L, recv.amount)                   // incoming Send Money
        assertEquals(-100_000L, dps.amount)
        assertEquals(500_000L, loan.amount)                 // loan in, with a fee
        assertEquals(2_875L, loan.fee)
        assertEquals(-400_000L, repay.amount)
        assertEquals(-50_000L, cash.amount)
        assertEquals("DF681DVQPW", cash.trxId)
        assertEquals(1_609L, s.closing)
    }

    private val ebl = """
        CUSTOMER NAME
        Eastern Bank PLC.
        HEAD OFFICE
        Account No : 0061XXXXXX148
        Product Name : EBL SALARY
        Period From : 01-JAN-26 - 24-MAY-26
        Page : 1
        Currency Name : BANGLADESH TAKA
        TRN. DATE DESCRIPTIONS REFERENCE DEBITS CREDITS BALANCE
        01-Jan-2026 Opening Balance 60.08 60.08
        04-Jan-2026 NPSB FUND TRANSFER 5,000.00 5,060.08
        452017****058*||600252133113|DUT
        CH-BANGLA BANK LTD. DHAKA BD|| -
        //999VMT226004019A
        04-Jan-2026 EBL Skybanking MFS Transfer-bKash EBL 5,000.00 60.08
        Skybanking; MFS- bkash Transfer;
        01330000000; 18121713
        e-statement
        04-Jan-2026 NPSB FUND TRANSFER 2,000.00 2,060.08
        04-Jan-2026 EBL ATM Cash Withdrawal 1,000.00 1,060.08
        452017****058*||600421464718|EBL
    """.trimIndent()

    @Test fun eblStatement() {
        val s = StatementParser.parse(ebl)
        assertEquals(Account.EBL, s.account)                 // not bKash, despite "MFS Transfer-bKash"
        assertEquals(6_008L, s.opening)
        assertEquals(listOf(500_000L, -500_000L, 200_000L, -100_000L), s.rows.map { it.amount })
        assertEquals(LocalDate.of(2026, 1, 4), s.rows.first().date)
        assertEquals(106_008L, s.closing)
        assertNull(s.rows.first().trxId)
    }

    private val dbbl = """
        Dutch-Bangla Bank PLC
        Banasree Branch
        CUSTOMER NAME Account Number : 3031XXXXX7507
        Period From : 01-OCT-26 - 31-OCT-26
        Currency Name : Bangladeshi Taka
        A/C Open Date : 04-JAN-2026
        ONLINE STATEMENT
        TRN.DATE BRN DESCRIPTIONS REFERENCES DEBITS CREDITS BALANCE
        01-OCT-26 STATEMENT OPENING 20,500.90
        BALANCE
        01-OCT-26 100 NexusPay- NPSB to 100NXNP26274AN8E 15,000.00 5,500.90
        4441200000000 (SONALI
        BANK)
        01-OCT-26 100 NPSB Txn Charge 100NXNP26274AN8E 10.00 5,490.90
        03-OCT-26 100 BKASH_ADDMONEY 100VAFT2627605Z9 2,000.00 3,490.90
        03-OCT-26 100 BKASH_ADDMONEY 100VAFT262760G7R 500.00 2,990.90
        07-OCT-26 100 BKASH_ADDMONEY 100VAFT2628005NK 1,000.00 1,990.90
        09-OCT-26 100 BKASH_ADDMONEY 100VAFT262820IG0 1,490.00 500.90
        29-OCT-26 193 Salary Disbursement for 1931931263020161 30,000.00 30,500.90
        the Month of October
        2026 HEAT-13864-UIU
        STATEMENT CLOSING BALANCE 30,500.90
        OPENING BALANCE 20,500.90
    """.trimIndent()

    @Test fun dbblStatement() {
        val s = StatementParser.parse(dbbl)
        assertEquals(Account.DBBL, s.account)
        assertEquals(2_050_090L, s.opening)                  // split "STATEMENT OPENING / BALANCE" line
        assertEquals(
            listOf(-1_500_000L, -1_000L, -200_000L, -50_000L, -100_000L, -149_000L, 3_000_000L),
            s.rows.map { it.amount },
        )
        assertEquals(3_050_090L, s.closing)
        assertEquals(YearMonth.of(2026, 10), s.month)
        assertEquals("BKASH ADDMONEY 100VAFT2627605Z9", s.rows[2].desc)
    }

    @Test fun matchesByTrxIdBeforeAmount() {
        val rows = StatementParser.parse(bkash).rows
        // The app saw the Spotify payment two days off and with a different amount format,
        // but the TrxID is the same → matched; the Cash Out has no SMS → missing.
        val app = listOf(
            AppTx(1, LocalDate.of(2026, 6, 3), -43_585L, 0, trxId = "DF12SIKX82"),
            AppTx(2, LocalDate.of(2026, 5, 29), 153_000L, 0, trxId = "DETOPMQNE0"),
        )
        val r = Reconciler.reconcile(rows, app)
        assertEquals(2, r.matched)
        assertEquals(6, r.missing.size)
        assertEquals(true, r.missing.any { it.trxId == "DF681DVQPW" })
    }
}
