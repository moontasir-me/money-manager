package app.dotledger.statement

import app.dotledger.model.Account
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class EblDetailsTest {
    private val day=LocalDate.of(2026,6,7)
    @Test fun logoOnlyHeaderIsEblEvenWithDutchBanglaInDescription() {
        val text="Product Name : EBL SALARY\nTRN. DATE DESCRIPTION REFERENCE DEBITS CREDITS BALANCE\n04-Jun-2026 NPSB DUTCH-BANGLA BANK 50,000.00 50,047.12"
        assertEquals(Account.EBL,StatementParser.detectAccount(text))
    }
    @Test fun completeWrappedDescriptionAndBookingDateArePreserved() {
        val text="""
            Eastern Bank PLC.
            Period From
            03-JUN-2026 - 30-NOV-2026
            Date	Description	Reference	Debit	Credit	Balance
            03-Jun-2026	Opening Balance			47.12	47.12
            07-Jun-2026	VISA POS TXN -		4,500.00		22,047.12
            	452017****058*||MASKED-CARD|bKash_AddMoney				
            	DHAKA BD|| value date:05-JUN-26				
            	//006SETL26158000W				
        """.trimIndent().replace("\\t","\t")
        val statement=StatementParser.parse(text)
        val row=statement.rows.single()
        assertEquals(day,row.date);assertEquals(-450000L,row.amount);assertEquals(2204712L,row.balance)
        assertEquals(4712L,statement.opening);assertEquals(LocalDate.of(2026,11,30),statement.coverageEnd)
        assertTrue(row.desc.length>80);assertTrue(row.desc.contains("value date:05-JUN-26"));assertTrue(row.desc.endsWith("//006SETL26158000W"))
    }
    @Test fun bankReferenceDoesNotPretendToBeAnSmsTrxId() {
        val s=StatementParser.parse("Date\tDescription\tReference\tDebit\tCredit\tBalance\n07-Jun-2026\tATM withdrawal\tBANK-REF-123\t500.00\t\t1000.00",Account.EBL)
        assertNull(s.rows.single().trxId);assertTrue(s.rows.single().desc.contains("Reference: BANK-REF-123"))
    }
    @Test fun explicitTrxIdColumnStillMatchesSmsNamespace() {
        val s=StatementParser.parse("Date\tDescription\tTrxID\tDebit\tCredit\tBalance\n07-Jun-2026\tATM withdrawal\tSMSREF123\t500.00\t\t1000.00",Account.EBL)
        assertEquals("SMSREF123",s.rows.single().trxId)
    }
    @Test fun genericDescriptionIsNotLimitedToEightyCharacters() {
        val merchant="PURCHASE TRANSACTION " + "merchant details ".repeat(12) + "FINAL_REFERENCE_ABC"
        val row=StatementParser.parse("Eastern Bank PLC.\n07-Jun-2026 $merchant 500.00 1000.00").rows.single()
        assertTrue(row.desc.length>80);assertTrue(row.desc.contains("FINAL REFERENCE ABC"))
    }
    @Test fun pendingDatedRowKeepsDescriptionUntilAmountsArrive() {
        val s=StatementParser.parse("Eastern Bank PLC.\n03-Jun-2026 Opening Balance 47.12\n04-Jun-2026 NPSB FUND TRANSFER\nDUTCH-BANGLA BANK DETAILS\n//BANKREFERENCEEND\n50,000.00 50,047.12")
        assertEquals(5000000L,s.rows.single().amount);assertTrue(s.rows.single().desc.contains("//BANKREFERENCEEND"))
    }
    @Test fun balanceDisambiguatesEqualAmountsWithoutInventingAReference() {
        val row=StmtRow(day,-50000,100000,"Correct merchant")
        val result=Reconciler.reconcile(listOf(row),listOf(AppTx(1,day,-50000,0,balance=150000),AppTx(2,day,-50000,0,balance=100000)))
        assertEquals(1,result.matched);assertEquals(2L,result.matches.single().transactionId)
        assertEquals("Correct merchant",result.matches.single().row.desc)
    }
    @Test fun conflictingKnownBalanceCannotAttachWrongDescriptionByAmountAlone() {
        val result=Reconciler.reconcile(listOf(StmtRow(day,-50000,100000,"Another purchase")),listOf(AppTx(1,day,-50000,0,balance=150000)))
        assertTrue(result.matches.isEmpty());assertEquals(1,result.missing.size)
    }
    @Test fun identicalUnknownTransactionsHaveNoDescriptionLink() {
        val result=Reconciler.reconcile(listOf(StmtRow(day,-50000,null,"Ambiguous merchant")),listOf(AppTx(1,day,-50000,0),AppTx(2,day,-50000,0)))
        assertTrue(result.matches.isEmpty())
    }
    @Test fun separateFeeKeepsItsOwnDescriptionLink() {
        val result=Reconciler.reconcile(listOf(StmtRow(day,-50000,null,"Payment"),StmtRow(day,-500,null,"Fee details")),listOf(AppTx(1,day,-50000,500)))
        assertEquals(2,result.matches.size);assertTrue(result.matches.last().feeOnly)
    }
    @Test fun confirmedStatementDuplicatesMatchOneToOne() {
        val row=StmtRow(day,-50000,100000,"Confirmed statement row")
        val result=Reconciler.reconcile(listOf(row,row),listOf(
            AppTx(1,day,-50000,0,balance=100000,description=row.desc),
            AppTx(2,day,-50000,0,balance=100000,description=row.desc)))
        assertEquals(2,result.matched);assertEquals(listOf(1L,2L),result.matches.map{it.transactionId})
    }
}
