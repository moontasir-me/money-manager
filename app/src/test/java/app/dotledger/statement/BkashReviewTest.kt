package app.dotledger.statement

import app.dotledger.model.Account
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class BkashReviewTest {
    @Test fun statementCoverageDoesNotIncludeLaterIssueDate() {
        val s=StatementParser.parse("bKash Statement\nStatement Period: 01 Nov 2026 to 30 Nov 2026\nIssue Date: 03 Dec 2026 10:00 AM\nDate\tDescription\tTrxID\tDebit\tCredit\tFee\tBalance\n01-Nov-26 10:45:05 PM\tSend Money\tBKREF12345\t100.00\t\t\t71.44",Account.BKASH)
        assertEquals(LocalDate.of(2026,11,30),s.coverageEnd)
        assertEquals(LocalTime.of(22,45,5),s.rows.single().time)
    }
    @Test fun wrappedTransactionReferenceIsFoundInFullDescription() {
        val s=StatementParser.parse("bKash Statement\nDate\tDescription\tTrxID\tDebit\tCredit\tFee\tBalance\n03-Nov-26 10:04:05 PM\tMobile Recharge · TRX ID:\t\t100.00\t\t\t932.82\n\tDK38UNTG06\t\t\t\t\t",Account.BKASH)
        assertEquals("DK38UNTG06",s.rows.single().trxId)
        assertEquals(LocalTime.of(22,4,5),s.rows.single().time)
    }
    @Test fun referenceIdentityDoesNotRequireMatchingDates() {
        val day=LocalDate.of(2026,11,1)
        val r=Reconciler.reconcile(listOf(StmtRow(day,-10000,7144,"Send Money",trxId="BKREF12345")),listOf(AppTx(1,day.plusDays(10),-10000,0,"BKREF12345",7144)))
        assertEquals(1,r.matched);assertEquals(1L,r.matches.single().transactionId)
    }
    @Test fun feeWithAnotherReferenceCannotEnrichAnUnrelatedPayment() {
        val day=LocalDate.of(2026,11,1)
        val r=Reconciler.reconcile(listOf(StmtRow(day,-500,null,"Unrelated fee",trxId="OTHERREF123")),listOf(AppTx(1,day,-10000,500,"BKREF12345")))
        assertTrue(r.matches.isEmpty());assertEquals(1,r.missing.size)
    }
    @org.junit.Test fun compactPdfPeriodKeepsActualEnd() {
        val text="""bKash Statement
StatementPeriod:01Nov2026to30Nov2026
IssueDate:03Dec2026 10:00AM
Date,Description,TrxID,Debit,Credit,Fee,Balance
01-Nov-26,Send Money,COMPACT001,100.00,,,71.44
"""
        val result=StatementParser.parse(StatementParser.csvToText(text), app.dotledger.model.Account.BKASH)
        org.junit.Assert.assertEquals(java.time.LocalDate.of(2026,11,30),result.coverageEnd)
    }
}
