package app.dotledger.statement

import app.dotledger.model.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate

/** DBBL online statement text as Android's PDF reader returns it (personal details masked). */
class DbblLayoutTest {

    private val text = """
        Dutch-Bangla Bank PLC
        Account Number : 0000000000000
        Period From : 06-JUN-26 - 03-DEC-26
        TRN.DATE BRN DESCRIPTIONS REFERENCES DEBITS CREDITS BALANCE
        06-JUN-26 STATEMENT OPENING
        BALANCE
         2,150.90
        20-JUL-26 102 CRM Cash Deposit
        Mobile- 01700000000
        NID- 1000000000 ID-
        26072000000000000001
        REF_RRN-600000000001
        TERM_ID-10000001 SAMPLE
        BZR FT CRM-2 CTG
        102ACSD2620101AA 29,500.00 31,650.90
        22-JUL-26 100 BKASH_ADDMONEY 100VAFT262030AAA 2,600.00 29,050.90
        22-NOV-26 100 Ecom Purchase -ON-US - 100ECOM26326052A 1.00 29,049.90
        22-NOV-26 100 Ecom Purchase -ON-US - 100ECOM26326052A -1.00 29,050.90
        22-NOV-26 100 BKASH_ADDMONEY 100VAFT263260AAA 500.00 28,550.90
        30-NOV-26 100 Purchase -Remote ON-US-
        SAMPLE FOOD &
        AGRICULTURADHAKA
        BD, TERMINAL ID :
        20000001
        100PRVS263340AAA 1,830.00 26,720.90
        Page 2 of 3
        03-DEC-26 100 100PRVS263370AAA 248.00 26,472.90
        UNCOLLECTED FUNDS * = UNAUTH ENTRY / R = REVERSAL
        ------------------END OF STATEMENT----------------
        Please note that any discrepancy must be notified to the bank within 15 days from the date of this statement.
    """.trimIndent()

    private val st = StatementParser.parse(text, Account.DBBL)

    @Test fun everyRowFollowsTheRunningBalance() {
        assertEquals(7, st.rows.size)
        var balance = st.opening!!
        st.rows.forEach { r ->
            balance += r.amount - r.fee
            assertEquals("balance after $r", balance, r.balance)
        }
        assertEquals(26_472_90L, st.closing)
    }

    @Test fun idOnlyLinesStayInsideTheirRow() {
        val deposit = st.rows.first()
        assertEquals(LocalDate.of(2026, 7, 20), deposit.date)
        assertEquals(29_500_00L, deposit.amount)
        val purchase = st.rows.single { it.desc.contains("SAMPLE FOOD") }
        assertEquals(-1_830_00L, purchase.amount)
        assert(purchase.desc.contains("20000001"))
    }

    @Test fun negativeAmountIsAReversalNotAFee() {
        val reversal = st.rows.filter { it.date == LocalDate.of(2026, 11, 22) && it.desc.contains("Ecom") }
        assertEquals(listOf(-1_00L, 1_00L), reversal.map { it.amount })
        assertEquals(listOf(0L, 0L), reversal.map { it.fee })
    }

    @Test fun footerIsNotPartOfTheLastRow() {
        assertFalse(st.rows.last().desc.contains("END OF STATEMENT", ignoreCase = true))
        assertFalse(st.rows.last().desc.contains("discrepancy", ignoreCase = true))
        assertEquals(LocalDate.of(2026, 12, 3), st.coverageEnd)
    }
}
