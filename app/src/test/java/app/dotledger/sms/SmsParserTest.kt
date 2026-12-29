package app.dotledger.sms

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Sample messages follow the publicly known formats. Replace / extend with
 * your real (masked) SMS whenever a pattern is missed.
 */
class SmsParserTest {

    private val senders = mapOf(
        Account.BKASH to listOf("bKash"),
        Account.EBL to listOf("EBL"),
        Account.DBBL to listOf("DBBL", "16216"),
        Account.PHONE to listOf("GP", "Robi", "Banglalink", "121", "Teletalk", "Telecharge"),
    )

    private fun txn(sender: String, body: String): ParseResult.Transaction {
        val r = SmsParser.parse(sender, body, senders)
        assertTrue("expected transaction, got $r", r is ParseResult.Transaction)
        return r as ParseResult.Transaction
    }

    private fun cat(t: ParseResult.Transaction, body: String) =
        Categorizer.categorize(t.account, t.direction, body, t.counterparty, emptyMap())

    // ---------- bKash ----------
    @Test fun bkashReceived() {
        val b = "You have received Tk 1,500.00 from 01712345678. Fee Tk 0.00. Balance Tk 3,250.75. TrxID BKA1C2D3E4 at 26/11/2026 14:30"
        val t = txn("bKash", b)
        assertEquals(Account.BKASH, t.account)
        assertEquals(Direction.IN, t.direction)
        assertEquals(150_000L, t.amount)
        assertEquals(0L, t.fee)
        assertEquals(325_075L, t.balance)
        assertEquals("01712345678", t.counterparty)
        assertEquals("BKA1C2D3E4", t.trxId)
        assertEquals("Received", cat(t, b))
    }

    @Test fun bkashSendMoney() {
        val b = "Send Money Tk 500.00 to 01812345678 successful. Ref rent. Fee Tk 5.00. Balance Tk 2,745.75. TrxID BKB9X8Y7Z6 at 26/11/2026 15:00"
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(50_000L, t.amount)
        assertEquals(500L, t.fee)
        assertEquals(274_575L, t.balance)
        assertEquals("01812345678", t.counterparty)
        assertEquals("Sent", cat(t, b))
    }

    @Test fun bkashCashOut() {
        val b = "Cash Out Tk 1,000.00 to 01912345678 successful. Fee Tk 18.50. Balance Tk 1,727.25. TrxID BKC1 at 26/11/2026 16:00"
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(100_000L, t.amount)
        assertEquals(1_850L, t.fee)
        assertEquals("Cash", cat(t, b))
    }

    @Test fun bkashPayment() {
        val b = "Payment Tk 250.00 to Daraz Bangladesh (01700000000) is successful. Balance Tk 1,477.25. TrxID BKD2E3F4G5 at 26/11/2026 17:00"
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(25_000L, t.amount)
        assertEquals("Daraz Bangladesh", t.counterparty)
        assertEquals("Shopping", cat(t, b))
    }

    @Test fun bkashMobileRecharge() {
        val b = "Mobile Recharge Tk 50.00 to 01712345678 successful. Balance Tk 1,427.25. TrxID BKE5F6G7H8 at 26/11/2026 18:00"
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction)
        assertEquals("Mobile", cat(t, b))
    }

    @Test fun bkashBillPay() {
        val b = "Bill successfully paid. Biller: DESCO Postpaid, A/C: 12345678, Amount: Tk 1,200.00, Fee: Tk 0.00, TrxID: BKF1G2H3I4 at 26/11/2026. Balance: Tk 227.25"
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(120_000L, t.amount)
        assertEquals(22_725L, t.balance)
        assertEquals("DESCO Postpaid", t.counterparty)
        assertEquals("Bills", cat(t, b))
    }

    @Test fun bkashAddMoneyIsSelfTransfer() {
        val b = "Add Money Tk 5,000.00 from EBL Card successful. Balance Tk 5,227.25. TrxID BKG1H2I3J4 at 26/11/2026 19:00"
        val t = txn("bKash", b)
        assertEquals(Direction.IN, t.direction)
        assertEquals(Categories.SELF_TRANSFER, cat(t, b))
    }

    @Test fun bkashCashback() {
        val b = "You have received Cashback Tk 25.00. Balance Tk 1,452.25. TrxID BKH1I2J3K4 at 26/11/2026"
        val t = txn("bKash", b)
        assertEquals(Direction.IN, t.direction)
        assertEquals(2_500L, t.amount)
        assertEquals("Cashback", cat(t, b))
    }

    // ---------- EBL ----------
    @Test fun eblCardPurchase() {
        val b = "Dear Cardmember, BDT 1,250.00 has been debited from your card ending 1234 at SHWAPNO DHANMONDI on 26-Nov-26 14:22. Avl Bal BDT 48,750.00"
        val t = txn("EBL", b)
        assertEquals(Account.EBL, t.account)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(125_000L, t.amount)
        assertEquals(4_875_000L, t.balance)
        assertEquals("SHWAPNO DHANMONDI", t.counterparty)
        assertEquals("Groceries", cat(t, b))
    }

    @Test fun eblSalaryCredit() {
        val b = "Your A/C XXXX5678 has been credited by BDT 60,000.00 on 25-Nov-2026 (Salary). Available Balance: BDT 1,08,750.00. Never share your OTP or PIN with anyone."
        val t = txn("EBL", b)
        assertEquals(Direction.IN, t.direction)
        assertEquals(6_000_000L, t.amount)
        assertEquals(10_875_000L, t.balance)
        assertEquals("Salary", cat(t, b))
    }

    // ---------- DBBL ----------
    @Test fun dbblAtm() {
        val b = "Tk 2,000.00 withdrawn from A/C ***4321 on 26-NOV-26 at DBBL ATM MIRPUR. Bal Tk 15,300.50"
        val t = txn("DBBL", b)
        assertEquals(Account.DBBL, t.account)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(200_000L, t.amount)
        assertEquals(1_530_050L, t.balance)
        assertEquals("Cash", cat(t, b))
    }

    @Test fun dbblCredit() {
        val b = "A/C ***4321 credited Tk 3,500.00 on 26-NOV-26 by transfer. Current Bal Tk 18,800.50"
        val t = txn("DBBL", b)
        assertEquals(Direction.IN, t.direction)
        assertEquals(350_000L, t.amount)
        assertEquals(1_880_050L, t.balance)
    }

    @Test fun rocketCashIn() {
        val b = "Cash-In Tk 1,000.00 from 01512345678 successful. Fee Tk 0.00. Balance Tk 1,050.00. TxnID: RKT12345678"
        val t = txn("16216", b)
        assertEquals(Account.DBBL, t.account)
        assertEquals(Direction.IN, t.direction)
        assertEquals("RKT12345678", t.trxId)
    }

    // ---------- Phone ----------
    @Test fun phoneRecharge() {
        val b = "Recharge of Tk 50.00 is successful. Your current balance is Tk 72.35. Validity unlimited."
        val t = txn("GP", b)
        assertEquals(Account.PHONE, t.account)
        assertEquals(Direction.IN, t.direction)
        assertEquals(5_000L, t.amount)
        assertEquals(7_235L, t.balance)
        assertEquals(Categories.TOP_UP, cat(t, b))
    }

    @Test fun phonePackPurchase() {
        val b = "You have successfully purchased 5GB 7 Days pack for Tk 99.00. Your balance is Tk 23.45."
        val t = txn("Robi", b)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(9_900L, t.amount)
        assertEquals(2_345L, t.balance)
    }

    @Test fun phoneBalanceOnly() {
        val r = SmsParser.parse("121", "Your main balance is Tk 18.20, valid till 31-12-2026.", senders)
        assertEquals(ParseResult.BalanceOnly(Account.PHONE, 1_820L), r)
    }

    @Test fun phonePromoIgnored() {
        val r = SmsParser.parse("GP", "Recharge Tk 49 and get 3GB internet for 3 days! Dial *121*3# now.", senders)
        assertTrue(r is ParseResult.Unmatched)
    }

    @Test fun ussdReply() {
        assertEquals(2_345L, SmsParser.parseUssd("Main Bal:Tk.23.45, Valid till 31-12-2026. Internet 1.2GB"))
    }

    // ---------- OTP / noise ----------
    @Test fun otpDropped() {
        assertEquals(ParseResult.Otp, SmsParser.parse("bKash", "Your bKash verification code is 482913. Do not share it with anyone.", senders))
        assertEquals(ParseResult.Otp, SmsParser.parse("EBL", "Your OTP for transaction of BDT 2,500.00 at DARAZ is 559102. Valid for 3 minutes.", senders))
        assertEquals(ParseResult.Otp, SmsParser.parse("DBBL", "123456 is your one time password for internet banking.", senders))
    }

    @Test fun otpMentionedInlineNeverStored() {
        val b = "Do not share OTP 123456 with anyone"
        assertTrue(SmsParser.mentionsOtp(b))
    }

    @Test fun promoIgnored() {
        val r = SmsParser.parse("bKash", "Pay with bKash at Shwapno and get Tk 50 cashback! Offer till 30 Nov.", senders)
        assertTrue(r is ParseResult.Unmatched)
    }

    @Test fun unknownSender() {
        assertEquals(ParseResult.NotTracked, SmsParser.parse("+8801711111111", "You have received Tk 500", senders))
    }

    @Test fun senderMatching() {
        assertEquals(Account.EBL, SmsParser.accountFor("EBL ALERT", senders))
        assertEquals(Account.PHONE, SmsParser.accountFor("GP", senders))
        assertNull(SmsParser.accountFor("GPAY", mapOf(Account.PHONE to listOf("GP"))))
    }

    // ================= Sender formats with invented numbers and amounts =================

    private fun catT(t: ParseResult.Transaction, body: String) =
        Categorizer.categorize(t.account, t.direction, body, t.counterparty, emptyMap(), t.tag)

    @Test fun bkashReceivedWithDate() {
        val b = "You have received Tk 2,400.00 from 01800000000. Fee Tk 0.00. Balance Tk 2,650.75. TrxID DDK1K1K1K1 at 23/11/2026 19:07"
        val t = txn("bKash", b)
        assertEquals(Direction.IN, t.direction); assertEquals(240_000L, t.amount); assertEquals(265_075L, t.balance)
        assertEquals("DDK1K1K1K1", t.trxId); assertEquals("Received", catT(t, b))
    }

    @Test fun bkashDps() {
        val b = "Congratulations! DPS Payment of Tk 1,000.00 to IDLC Finance PLC is successful.  Balance Tk 1,650.75. TrxID DDL2L2L2L2 at 23/11/2026 20:11"
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction); assertEquals(100_000L, t.amount); assertEquals(165_075L, t.balance)
        assertEquals("IDLC Finance PLC", t.counterparty); assertEquals(TxnTag.DPS, t.tag)
        assertEquals(Categories.DPS, catT(t, b))
    }

    @Test fun bkashLoanNotice() {
        val b = "You have received Loan of Tk 3,000.00 from City Bank in your bKash Account. Your first repayment of TK 1035.40 is due on 16/12/2026."
        val r = SmsParser.parse("bKash", b, senders)
        assertEquals(ParseResult.LoanNotice(Account.BKASH, "City Bank", 300_000L, 103_540L, LocalDate.of(2026, 12, 16)), r)
    }

    @Test fun bkashDigitalLoanIn() {
        val b = "You have received Digital Loan Tk 500.00 from City Bank. Balance Tk 620.50. TrxID DDM3M3M3M3 at 22/11/2026 12:21."
        val t = txn("bKash", b)
        assertEquals(Direction.IN, t.direction); assertEquals(50_000L, t.amount); assertEquals("City Bank", t.counterparty)
        assertEquals(TxnTag.LOAN_IN, t.tag); assertEquals(Categories.LOAN, catT(t, b))
    }

    @Test fun bkashLoanRepayment() {
        val b = "Your Digital Loan Repayment of Tk 500.40 is successful. Balance Tk 95.20. TrxID DDN4N4N4N4 at 22/11/2026 15:19."
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction); assertEquals(50_040L, t.amount); assertEquals(9_520L, t.balance)
        assertEquals(TxnTag.LOAN_REPAY, t.tag); assertEquals(Categories.LOAN_REPAY, catT(t, b))
        assertNull("a date is not a counterparty", t.counterparty)
    }

    @Test fun loanRepaidWording() {
        val b = "Tk 1,040.60 has been repaid for your City Bank Digital Loan from your bKash Account. Balance Tk 320.10. TrxID DKP1A2B3C4"
        val t = txn("bKash", b)
        assertEquals(Direction.OUT, t.direction)
        assertEquals(104_060L, t.amount)
        assertEquals(TxnTag.LOAN_REPAY, t.tag)
    }

    @Test fun eblDebit() {
        val b = "AC 000***000 is debited with BDT 12000 as EBL Account Transfer on 07-NOV-26 10:45:16 PM Balance is BDT 88.30 Thanks. EBL Helpline 16230"
        val t = txn("EBL", b)
        assertEquals(Direction.OUT, t.direction); assertEquals(1_200_000L, t.amount); assertEquals(8_830L, t.balance)
        assertEquals("EBL Account Transfer", t.counterparty)
    }

    @Test fun eblCredit() {
        val b = "AC 000***000 is credited with BDT 9000 as NPSB FUND TRANSFER on 12-NOV-26 06:01:36 PM Balance is BDT 9088.30 Thanks. EBL Helpline 16230"
        val t = txn("EBL", b)
        assertEquals(Direction.IN, t.direction); assertEquals(900_000L, t.amount); assertEquals(908_830L, t.balance)
        assertEquals("NPSB FUND TRANSFER", t.counterparty); assertEquals("Received", catT(t, b))
    }

    @Test fun eblNoticeIsUnmatched() {
        val b = "Dear Customer, due to system maintenance, EBL ATM, NPSB, CRM, RTDM, Smart IVR, Skybanking & Debit Card services will be unavailable from Friday, 20 November 2026, 10:00PM to Saturday, 21 November 2026, 1:00PM (15 hours)."
        assertTrue(SmsParser.parse("EBL", b, senders) is ParseResult.Unmatched)
    }

    @Test fun dbblSenderNumber() {
        assertEquals(Account.DBBL, SmsParser.accountFor("01841-016216", senders))
        assertEquals(Account.DBBL, SmsParser.accountFor("+8801841016216", senders))
    }

    @Test fun dbblAddMoneyDebit() {
        val b = "Dear Sir, your A/C ***0000 debited (Add Money) by Tk1,200.00 on 09-10-2026 03:16:09 PM C/B Tk750.25. NexusPay https://bit.ly/nexuspay"
        val t = txn("01841-016216", b)
        assertEquals(Direction.OUT, t.direction); assertEquals(120_000L, t.amount); assertEquals(75_025L, t.balance)
        assertEquals("Add Money", t.counterparty); assertEquals(Categories.SELF_TRANSFER, catT(t, b))
    }

    @Test fun dbblSalary() {
        val b = "Dear Sir, your A/C ***0000 credited(Salary Disbursement for the Month of October ) by Tk20,000.00 on 29-10-2026 06:51:50 PM C/B Tk20,350.25. NexusPay https://b"
        val t = txn("01841-016216", b)
        assertEquals(Direction.IN, t.direction); assertEquals(2_000_000L, t.amount); assertEquals(2_035_025L, t.balance)
        assertEquals("Salary", catT(t, b))
    }

    @Test fun dbblOtp() {
        val b = "Dear Customer, 246810 is your OTP for e-com transaction of Debit Card no# 4000****0000 which will be valid for 5 minutes."
        assertEquals(ParseResult.Otp, SmsParser.parse("01841-016216", b, senders))
    }

    @Test fun teletalkCallCharge() {
        val b = "সময় 00:00:32,কাটা হয়েছে 0.50 Taka,বর্তমান ব্যালেন্স 62.50 Taka"
        val t = txn("Teletalk", b)
        assertEquals(Account.PHONE, t.account); assertEquals(Direction.OUT, t.direction)
        assertEquals(50L, t.amount); assertEquals(6_250L, t.balance); assertEquals(Categories.CALL, catT(t, b))
    }

    @Test fun telecharge() {
        val b = "Transaction ID is 000100000001 . 8801500000000 has recharged your account with 200.00 Taka."
        val t = txn("Telecharge", b)
        assertEquals(Account.PHONE, t.account); assertEquals(Direction.IN, t.direction)
        assertEquals(20_000L, t.amount); assertEquals("000100000001", t.trxId); assertEquals(Categories.TOP_UP, catT(t, b))
    }

    @Test fun unreadablePaymentsAreFlaggedButOffersAreNot() {
        assertTrue(SmsParser.looksLikePayment("Your DPS instalment for December was received. Ref 8812"))
        assertTrue(SmsParser.looksLikePayment("Done. TrxID DLL00AAAA0 at 21/12/2026 13:09"))
        assertFalse(SmsParser.looksLikePayment("Get Tk 50 cashback on your next recharge!"))
        assertFalse(SmsParser.looksLikePayment("DPS Payment of Tk 1,000 failed due to insufficient balance."))
        assertFalse(SmsParser.looksLikePayment("Your OTP is 123456 for DPS payment"))
    }

    @Test fun announcedDeductionIsNotAPayment() {
        val body = "Tk 2073.50  will be deducted from your bKash Account as Loan instalment on 01/01/2027. To repay your Loan now, please log in to bKash App: https://bka.sh/x"
        val due = SmsParser.parse("bKash", body, mapOf(Account.BKASH to listOf("bKash"))) as ParseResult.LoanDue
        assertEquals(207_350L, due.amount)
        assertEquals(LocalDate.of(2027, 1, 1), due.due)
        assertFalse(SmsParser.looksLikePayment(body))
        for (b in listOf("BDT 500.00 will be debited from your account on 01/01/2027.", "Your card will be charged BDT 575 as annual fee.", "Tk 100 will be auto-deducted tomorrow."))
            assertTrue(b, SmsParser.parseBody(Account.EBL, b) is ParseResult.Unmatched)
        // A completed payment that also announces something later is still a payment.
        val done = SmsParser.parseBody(Account.EBL, "BDT 500.00 debited from A/C 12**34. Fee will be charged later. Balance BDT 900.00") as ParseResult.Transaction
        assertEquals(50_000L, done.amount)
    }
}
