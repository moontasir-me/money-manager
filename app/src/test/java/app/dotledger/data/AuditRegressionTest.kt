package app.dotledger.data

import app.dotledger.model.Account
import app.dotledger.model.Money
import app.dotledger.sms.ParseResult
import app.dotledger.sms.SmsParser
import org.junit.Assert.*
import org.junit.Test

class AuditRegressionTest {
    private val senders = mapOf(Account.BKASH to listOf("bKash"), Account.EBL to listOf("EBL"))

    @Test fun failedAndPendingPaymentsCannotMoveMoneyOrUpdateBalances() {
        listOf("failed", "declined", "pending", "not successful", "cancelled").forEach {
            val result = SmsParser.parse("bKash", "Payment Tk 500.00 $it. Balance Tk 1000.00. TrxID ABCD123456", senders)
            assertTrue("$it was recorded: $result", result is ParseResult.Unmatched)
        }
    }
    @Test fun otpInsideADisclaimerStillCannotBeSaved() {
        assertEquals(ParseResult.Otp, SmsParser.parse("bKash", "Payment Tk 500.00 successful. Never share OTP 123456 with anyone.", senders))
    }
    @Test fun providerNoticesNeedATrustedSender() {
        assertTrue(app.dotledger.sms.DpsSms.trustedSender("IDLC Finance", "IDLC"))
        assertFalse(app.dotledger.sms.DpsSms.trustedSender("+8801700000000", "IDLC"))
    }
    @Test fun exactPaisaWithoutOverflowOrSilentRounding() {
        assertEquals(123450L, Money.paisa("1,234.50"))
        assertEquals(123450L, Money.paisa("১,২৩৪.৫০"))
        assertEquals(-123L, Money.paisa("-1.23", signed = true))
        assertEquals(Money.MAX_PAISA, Money.paisa("999999999999.99"))
        listOf("1.001", "1e20", "9999999999999999999999999", "-1", "NaN").forEach { assertNull(it, Money.paisa(it)) }
    }
    @Test fun oversizedSmsAmountCannotWrapToAValidDebit() {
        assertTrue(SmsParser.parse("EBL", "BDT 18446744073709551617.00 debited.", senders) !is ParseResult.Transaction)
    }
    @Test fun bengaliDigitsAreReadAsExactPaisa() {
        val t = SmsParser.parse("bKash", "You have received Tk ৫০০.৫০. Balance Tk ১০০০.০০. TrxID ABCD123456", senders) as ParseResult.Transaction
        assertEquals(50050L, t.amount)
        assertEquals(100000L, t.balance)
    }
    @Test fun spreadsheetFormulasAreNeutralizedEvenWithWhitespaceAndNewlines() {
        listOf("=SUM(A1:A2)", " +123", "\t=1+1", "@SUM(A1)", "=1+1\nnext").forEach { assertTrue(Csv.cell(it).startsWith("\"'")) }
        assertEquals("\"Coffee, \'special\'\"", Csv.cell("Coffee, 'special'"))
        assertEquals("\"A\"\"B\"", Csv.cell("A\"B"))
    }
}
