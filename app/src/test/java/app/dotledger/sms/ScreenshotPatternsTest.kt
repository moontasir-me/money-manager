package app.dotledger.sms

import app.dotledger.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Additional screenshot-derived cases supplied 30 Nov 2026. Private IDs are replaced. */
class ScreenshotPatternsTest {
    private val senders = mapOf(Account.BKASH to listOf("bKash"), Account.EBL to listOf("EBL"), Account.PHONE to listOf("Teletalk", "Telecharge"))
    private fun txn(sender: String, body: String): ParseResult.Transaction =
        (SmsParser.parse(sender, body, senders) as? ParseResult.Transaction) ?: error("Not a transaction")

    @Test fun numericDbblAliasDoesNotAdmitUnrelatedNumbersOrBankPrefixes() {
        val ids = mapOf(Account.DBBL to listOf("16216"), Account.EBL to listOf("EBL"))
        assertEquals(Account.DBBL, SmsParser.accountFor("01841-016216", ids))
        assertEquals(Account.DBBL, SmsParser.accountFor("+8801841016216", ids))
        assertNull(SmsParser.accountFor("01799916216", ids))
        assertNull(SmsParser.accountFor("EBLUnrelated", ids))
        assertEquals(Account.EBL, SmsParser.accountFor("EBL ALERT", ids))
    }
    @Test fun allVisibleTeletalkCallChargesKeepPaisaAndBalance() {
        val rows = listOf(
            Triple("00:00:32", "0.44", "45.89"), Triple("00:00:33", "0.46", "45.43"),
            Triple("00:00:53", "0.74", "44.69"), Triple("00:00:04", "0.06", "44.64"),
            Triple("00:00:03", "0.04", "44.59"), Triple("00:03:09", "2.63", "41.97"),
            Triple("00:00:24", "0.33", "41.63"), Triple("00:00:11", "0.15", "41.48"), Triple("00:00:27", "0.38", "41.11"),
        )
        for ((duration, amount, balance) in rows) {
            val body = "সময় $duration,কাটা হয়েছে $amount Taka,বর্তমান ব্যালেন্স $balance Taka"
            val t = txn("Teletalk", body)
            assertEquals(Account.PHONE, t.account); assertEquals(Direction.OUT, t.direction)
            assertEquals(Money.paisa(amount), t.amount); assertEquals(Money.paisa(balance), t.balance)
            assertEquals(Categories.CALL, Categorizer.categorize(t.account, t.direction, body, t.counterparty, emptyMap(), t.tag))
            assertNull("Call duration must not become a transaction date", SmsTime.parse(body))
        }
    }
    @Test fun visibleTelechargeRechargesKeepReferenceLeadingZeros() {
        listOf("419.00", "50.00", "563.00", "25.00", "271.00", "40.00").forEachIndexed { i, amount ->
            val reference = "00090000000$i"
            val t = txn("Telecharge", "Transaction ID is $reference . 8801500000000 has recharged your account with $amount Taka.")
            assertEquals(Account.PHONE, t.account); assertEquals(Direction.IN, t.direction)
            assertEquals(Money.paisa(amount), t.amount); assertEquals(reference, t.trxId)
            assertNull("A recharge SMS with no balance must not invent one", t.balance)
        }
    }
    @Test fun smallLoanNoticeIsADueNotDuplicateIncome() {
        val notice = SmsParser.parse("bKash", "You have received Loan of Tk 500.00 from City Bank in your bKash Account. Your first repayment of TK 171.78 is due on 22/12/2026.", senders)
        assertEquals(ParseResult.LoanNotice(Account.BKASH, "City Bank", 50000L, 17178L, LocalDate.of(2026,12,22)), notice)
    }
    @Test fun additionalBkashRepaymentKeepsTimeAmountAndBalance() {
        val body = "Your Digital Loan Repayment of Tk 271.00 is successful. Balance Tk 590.39. TrxID MASKEDLOAN01 at 22/11/2026 15:18."
        val t = txn("bKash", body)
        assertEquals(Direction.OUT, t.direction); assertEquals(27100L, t.amount); assertEquals(59039L, t.balance)
        assertEquals(TxnTag.LOAN_REPAY, t.tag); assertEquals(LocalDateTime.of(2026,11,22,15,18), SmsTime.parse(body))
    }
    @Test fun otherVisibleBkashReceiptsKeepFeeAndBalance() {
        for ((amount, balance) in listOf("100.00" to "190.14", "235.00" to "4,495.14")) {
            val t = txn("bKash", "You have received Tk $amount from 01700000000. Fee Tk 0.00. Balance Tk $balance. TrxID MASKEDRECEIVE at 23/11/2026 19:07")
            assertEquals(Direction.IN, t.direction); assertEquals(Money.paisa(amount), t.amount)
            assertEquals(0L, t.fee); assertEquals(Money.paisa(balance), t.balance)
        }
    }
    @Test fun secondEblDebitRetainsItsNoonTimestamp() {
        val body = "AC 006***000 is debited with BDT 10000 as EBL Account Transfer on 23-NOV-26 12:32:18 PM Balance is BDT 102.57 Thanks. EBL Helpline 16230"
        val t = txn("EBL", body)
        assertEquals(Direction.OUT, t.direction); assertEquals(1000000L, t.amount); assertEquals(10257L, t.balance)
        assertEquals(LocalDateTime.of(2026,11,23,12,32,18), SmsTime.parse(body))
    }
    @Test fun eachVisibleIdlcBalanceAndClippedMaturityClauseIsRecognized() {
        for (balance in listOf("23,000", "24,000", "25,000", "26,000")) {
            val e = DpsSms.parse("BDT 1,000 has been successfully deposited as installment in your IDLC Weekly DPS A/C 0152000000000000. Current Balance is BDT $balance.") as DpsSms.Event.Installment
            assertEquals(100000L, e.amount); assertEquals(Money.paisa(balance), e.balance); assertEquals(true, e.weekly)
        }
        val maturity = DpsSms.parse("Dear Client, maturity amount of BDT 26,505.75 against your IDLC Weekly DPS") as DpsSms.Event.Matured
        assertEquals(2650575L, maturity.amount); assertEquals(true, maturity.weekly)
        assertTrue(DpsSms.trustedSender("IDLC", maturity.provider))
    }
}
