package app.dotledger.sms

import app.dotledger.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Further sender formats, with invented numbers and amounts. */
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
            Triple("00:00:30", "0.50", "62.50"), Triple("00:00:35", "0.45", "62.05"),
            Triple("00:00:50", "0.70", "61.35"), Triple("00:00:05", "0.05", "61.30"),
            Triple("00:00:02", "0.04", "61.26"), Triple("00:03:10", "2.50", "58.76"),
            Triple("00:00:20", "0.30", "58.46"), Triple("00:00:10", "0.12", "58.34"), Triple("00:00:25", "0.35", "57.99"),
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
        listOf("100.00", "50.00", "200.00", "20.00", "300.00", "30.00").forEachIndexed { i, amount ->
            val reference = "00090000000$i"
            val t = txn("Telecharge", "Transaction ID is $reference . 8801500000000 has recharged your account with $amount Taka.")
            assertEquals(Account.PHONE, t.account); assertEquals(Direction.IN, t.direction)
            assertEquals(Money.paisa(amount), t.amount); assertEquals(reference, t.trxId)
            assertNull("A recharge SMS with no balance must not invent one", t.balance)
        }
    }
    @Test fun smallLoanNoticeIsADueNotDuplicateIncome() {
        val notice = SmsParser.parse("bKash", "You have received Loan of Tk 500.00 from City Bank in your bKash Account. Your first repayment of TK 172.50 is due on 22/12/2026.", senders)
        assertEquals(ParseResult.LoanNotice(Account.BKASH, "City Bank", 50000L, 17250L, LocalDate.of(2026,12,22)), notice)
    }
    @Test fun additionalBkashRepaymentKeepsTimeAmountAndBalance() {
        val body = "Your Digital Loan Repayment of Tk 280.00 is successful. Balance Tk 610.40. TrxID MASKEDLOAN01 at 22/11/2026 15:18."
        val t = txn("bKash", body)
        assertEquals(Direction.OUT, t.direction); assertEquals(28000L, t.amount); assertEquals(61040L, t.balance)
        assertEquals(TxnTag.LOAN_REPAY, t.tag); assertEquals(LocalDateTime.of(2026,11,22,15,18), SmsTime.parse(body))
    }
    @Test fun otherVisibleBkashReceiptsKeepFeeAndBalance() {
        for ((amount, balance) in listOf("150.00" to "240.20", "250.00" to "3,300.60")) {
            val t = txn("bKash", "You have received Tk $amount from 01700000000. Fee Tk 0.00. Balance Tk $balance. TrxID MASKEDRECEIVE at 23/11/2026 19:07")
            assertEquals(Direction.IN, t.direction); assertEquals(Money.paisa(amount), t.amount)
            assertEquals(0L, t.fee); assertEquals(Money.paisa(balance), t.balance)
        }
    }
    @Test fun secondEblDebitRetainsItsNoonTimestamp() {
        val body = "AC 000***000 is debited with BDT 9000 as EBL Account Transfer on 23-NOV-26 12:32:18 PM Balance is BDT 88.30 Thanks. EBL Helpline 16230"
        val t = txn("EBL", body)
        assertEquals(Direction.OUT, t.direction); assertEquals(900000L, t.amount); assertEquals(8830L, t.balance)
        assertEquals(LocalDateTime.of(2026,11,23,12,32,18), SmsTime.parse(body))
    }
    @Test fun eachVisibleIdlcBalanceAndClippedMaturityClauseIsRecognized() {
        for (balance in listOf("23,000", "24,000", "25,000", "26,000")) {
            val e = DpsSms.parse("BDT 1,000 has been successfully deposited as installment in your IDLC Weekly DPS A/C 0000000000000000. Current Balance is BDT $balance.") as DpsSms.Event.Installment
            assertEquals(100000L, e.amount); assertEquals(Money.paisa(balance), e.balance); assertEquals(true, e.weekly)
        }
        val maturity = DpsSms.parse("Dear Client, maturity amount of BDT 26,400.50 against your IDLC Weekly DPS") as DpsSms.Event.Matured
        assertEquals(2640050L, maturity.amount); assertEquals(true, maturity.weekly)
        assertTrue(DpsSms.trustedSender("IDLC", maturity.provider))
    }
}
