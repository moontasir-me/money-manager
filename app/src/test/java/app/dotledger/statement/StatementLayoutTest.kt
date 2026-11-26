package app.dotledger.statement

import app.dotledger.model.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * Statement layouts with invented names, numbers and amounts, as PDF text extraction
 * returns them: one visual line per text line.
 */
class StatementLayoutTest {

    private val bkash = """
        www.bkash.com
        16247
        bKash Statement
        CUSTOMER NAME User Type: Customer
        bKash Account Number: 01500000000 Statement Period: 02 Apr 2026 to 30 Sep 2026
        Issue Date: 01 Oct 2026 10:00 AM
        Overview
        Total Out: 12,345.00
        Total In: 12,300.00
        Date & Time Transaction Type Transaction Details Out In Charge/Fee Balance
        02-Apr-26 Card to bKash TRX ID: DDA1A1A1A1 / DBBL 1,200.00 1,250.00
        01:10:20 AM
        02-Apr-26 Send Money 01700000001 / TRX ID: DDB2B2B2B2 600.00 -5.00 645.00
        01:20:30 AM
        05-Apr-26 Payment Example Music (Sample Technology Ltd) / 400.50 244.50
        02:30:40 AM TRX ID: DDC3C3C3C3
        05-Apr-26 Send Money 01700000002 / TRX ID: DDD4D4D4D4 / 80.00 324.50
        02:40:50 AM Note from sender
        07-Apr-26 DPS Payment IDLC Finance PLC / TRX ID: DDE5E5E5E5 1,000.00 -675.50
        12:10:10 PM
        07-Apr-26 Loan City Bank / TRX ID: DDF6F6F6F6 3,000.00 -17.25 2,307.25
        09:20:20 PM
        09-Apr-26 Loan Repayment City Bank / TRX ID: DDG7G7G7G7 2,000.00 307.25
        11:30:30 PM
        bKash Statement - CUSTOMER NAME Page 1 of 16
        www.bkash.com
        Date & Time Transaction Type Transaction Details Out In Charge/Fee Balance
        10-Apr-26 Cash Out Sample Book Shop / 01300000000 / TRX ID: 300.00 7.25
        01:40:40 PM DDH8H8H8H8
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

        assertEquals(120_000L, card.amount)                 // Card to bKash → in
        assertEquals(LocalTime.of(1, 10, 20), card.time)
        assertEquals("DDA1A1A1A1", card.trxId)

        assertEquals(-60_000L, send.amount)                 // fee column is not the amount
        assertEquals(500L, send.fee)

        assertEquals(-40_050L, pay.amount)
        assertEquals("DDC3C3C3C3", pay.trxId)               // TrxID on the time line
        assertEquals(LocalTime.of(2, 30, 40), pay.time)

        assertEquals(8_000L, recv.amount)                   // incoming Send Money
        assertEquals(-100_000L, dps.amount)
        assertEquals(300_000L, loan.amount)                 // loan in, with a fee
        assertEquals(1_725L, loan.fee)
        assertEquals(-200_000L, repay.amount)
        assertEquals(-30_000L, cash.amount)
        assertEquals("DDH8H8H8H8", cash.trxId)
        assertEquals(725L, s.closing)
    }

    private val ebl = """
        CUSTOMER NAME
        Eastern Bank PLC.
        HEAD OFFICE
        Account No : 0000XXXXXX000
        Product Name : EBL SALARY
        Period From : 01-FEB-26 - 31-MAR-26
        Page : 1
        Currency Name : BANGLADESH TAKA
        TRN. DATE DESCRIPTIONS REFERENCE DEBITS CREDITS BALANCE
        01-Feb-2026 Opening Balance 75.00 75.00
        03-Feb-2026 NPSB FUND TRANSFER 4,000.00 4,075.00
        400000****000*||600000000001|DUT
        CH-BANGLA BANK LTD. DHAKA BD|| -
        //999VMT000000001A
        03-Feb-2026 EBL Skybanking MFS Transfer-bKash EBL 4,000.00 75.00
        Skybanking; MFS- bkash Transfer;
        01700000000; 10000001
        e-statement
        03-Feb-2026 NPSB FUND TRANSFER 1,500.00 1,575.00
        03-Feb-2026 EBL ATM Cash Withdrawal 500.00 1,075.00
        400000****000*||600000000002|EBL
    """.trimIndent()

    @Test fun eblStatement() {
        val s = StatementParser.parse(ebl)
        assertEquals(Account.EBL, s.account)                 // not bKash, despite "MFS Transfer-bKash"
        assertEquals(7_500L, s.opening)
        assertEquals(listOf(400_000L, -400_000L, 150_000L, -50_000L), s.rows.map { it.amount })
        assertEquals(LocalDate.of(2026, 2, 3), s.rows.first().date)
        assertEquals(107_500L, s.closing)
        assertNull(s.rows.first().trxId)
    }

    private val dbbl = """
        Dutch-Bangla Bank PLC
        Sample Branch
        CUSTOMER NAME Account Number : 0000XXXXX0000
        Period From : 01-AUG-26 - 31-AUG-26
        Currency Name : Bangladeshi Taka
        A/C Open Date : 01-JAN-2020
        ONLINE STATEMENT
        TRN.DATE BRN DESCRIPTIONS REFERENCES DEBITS CREDITS BALANCE
        01-AUG-26 STATEMENT OPENING 18,000.25
        BALANCE
        01-AUG-26 100 NexusPay- NPSB to 100NXNP26213AAAA 12,000.00 6,000.25
        1000000000000 (SAMPLE
        BANK)
        01-AUG-26 100 NPSB Txn Charge 100NXNP26213AAAA 10.00 5,990.25
        03-AUG-26 100 BKASH_ADDMONEY 100VAFT262150AAA 1,500.00 4,490.25
        03-AUG-26 100 BKASH_ADDMONEY 100VAFT262150AAB 400.00 4,090.25
        07-AUG-26 100 BKASH_ADDMONEY 100VAFT262190AAA 900.00 3,190.25
        09-AUG-26 100 BKASH_ADDMONEY 100VAFT262210AAA 1,200.00 1,990.25
        29-AUG-26 101 Salary Disbursement for 1000000000000001 20,000.00 21,990.25
        the Month of August
        2026 SAMPLE-00000-ORG
        STATEMENT CLOSING BALANCE 21,990.25
        OPENING BALANCE 18,000.25
    """.trimIndent()

    @Test fun dbblStatement() {
        val s = StatementParser.parse(dbbl)
        assertEquals(Account.DBBL, s.account)
        assertEquals(1_800_025L, s.opening)                  // split "STATEMENT OPENING / BALANCE" line
        assertEquals(
            listOf(-1_200_000L, -1_000L, -150_000L, -40_000L, -90_000L, -120_000L, 2_000_000L),
            s.rows.map { it.amount },
        )
        assertEquals(2_199_025L, s.closing)
        assertEquals(YearMonth.of(2026, 8), s.month)
        assertEquals("BKASH ADDMONEY 100VAFT262150AAA", s.rows[2].desc)
    }

    @Test fun matchesByTrxIdBeforeAmount() {
        val rows = StatementParser.parse(bkash).rows
        // The app saw the music payment two days off and with a different amount format,
        // but the TrxID is the same → matched; the Cash Out has no SMS → missing.
        val app = listOf(
            AppTx(1, LocalDate.of(2026, 4, 7), -40_050L, 0, trxId = "DDC3C3C3C3"),
            AppTx(2, LocalDate.of(2026, 4, 2), 120_000L, 0, trxId = "DDA1A1A1A1"),
        )
        val r = Reconciler.reconcile(rows, app)
        assertEquals(2, r.matched)
        assertEquals(6, r.missing.size)
        assertEquals(true, r.missing.any { it.trxId == "DDH8H8H8H8" })
    }
}
