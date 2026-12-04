package app.dotledger.data

import app.dotledger.model.*
import app.dotledger.statement.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class RemainingFixesTest {
    private fun t(id:Long=1,dir:String="OUT",amount:Long=100,fee:Long=0,time:Long=200,category:String="Food",account:String="BKASH")=
        TxnEntity(id=id,account=account,direction=dir,amount=amount,fee=fee,category=category,timestamp=time,source="MANUAL",dedupeKey="t$id")
    @Test fun bankEntriesAdjustOnlyAfterTheSnapshot() {
        val b=BalanceEntity(account="BKASH",amount=10000,timestamp=100,dedupeKey="base")
        val result=Accounting.balance(Account.BKASH,listOf(t(time=99),t(id=2,amount=500,fee=5)),listOf(b))
        assertEquals(9495L,result.amount);assertTrue(result.estimated)
    }
    @Test fun closingCoveragePreventsSameDayStatementDoubleCounting() {
        val b=BalanceEntity(account="BKASH",amount=1000,timestamp=300,dedupeKey="stmt:BKASH:x",kind="STATEMENT")
        assertEquals(1100L,Accounting.balance(Account.BKASH,listOf(t(time=200),t(id=2,dir="IN",time=400)),listOf(b)).amount)
    }
    @Test fun timestampBeatsSnapshotInsertionOrderAndAnchorDisambiguatesTies() {
        val old=BalanceEntity(id=99,account="BKASH",amount=99,timestamp=1,dedupeKey="old")
        val fresh=BalanceEntity(id=1,account="BKASH",amount=1000,timestamp=200,dedupeKey="fresh",txnId=2)
        assertEquals(900L,Accounting.balance(Account.BKASH,listOf(t(id=2),t(id=3)),listOf(fresh,old)).amount)
    }
    @Test fun incomingFeesReduceCashAndAppearAsSpending() {
        val row=t(dir="IN",amount=1000,fee=25)
        assertEquals(975L,Accounting.delta(row))
        val rows=Accounting.projected(listOf(row))
        assertEquals(1000L,rows.filter{it.direction=="IN"}.sumOf{it.amount})
        assertEquals(25L,rows.filter{it.direction=="OUT"}.sumOf{it.amount+it.fee})
    }
    @Test fun neutralPrincipalDoesNotHideRealFeesFromMonthlyReports() {
        val day=LocalDate.of(2026,11,20).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val rows=listOf(t(category=Categories.SELF_TRANSFER,amount=100000,fee=500,time=day),t(id=2,category=Categories.LOAN,dir="IN",amount=500000,fee=2875,time=day))
        val report=MonthReports.build(rows,YearMonth.of(2026,11),ZoneOffset.UTC)
        assertEquals(0L,report.income);assertEquals(3375L,report.spent);assertEquals(3375L,report.fees)
        assertEquals("Fees",report.slices.single().category)
    }
    @Test fun unknownBankBalanceIsNotInventedAndCashStillWorks() {
        assertNull(Accounting.balance(Account.EBL,listOf(t(account="EBL")),emptyList()).amount)
        assertEquals(-100L,Accounting.balance(Account.CASH,listOf(t(account="CASH")),emptyList()).amount)
    }
    private val date=LocalDate.of(2026,11,23)
    @Test fun identityMatchesStillFlagAmountFeeAndDirectionConflicts() {
        for((amount,fee) in listOf(-999L to 5L,1000L to 5L,-1000L to 6L)) {
            val r=Reconciler.reconcile(listOf(StmtRow(date,-1000,null,"Payment",trxId="REF00001",fee=5)),listOf(AppTx(1,date,amount,fee,"REF00001")))
            assertEquals(0,r.matched);assertEquals(1,r.conflicts.size);assertTrue(r.missing.isEmpty())
        }
    }
    @Test fun conflictingReferencesCannotMatchJustBecauseAmountsAgree() {
        val r=Reconciler.reconcile(listOf(StmtRow(date,-1000,null,"Payment",trxId="REF00001")),listOf(AppTx(1,date,-1000,0,"OTHERREF")))
        assertEquals(0,r.matched);assertEquals(1,r.missing.size);assertEquals(1,r.extra.size)
    }
    @Test fun equalValueAmbiguityStaysForReview() {
        val r=Reconciler.reconcile(listOf(StmtRow(date,-1000,null,"Payment")),listOf(AppTx(1,date,-1000,0),AppTx(2,date,-1000,0)))
        assertEquals(0,r.matched);assertEquals(1,r.missing.size)
    }
    @Test fun namedCsvRetainsEmptyColumnsAndPositiveFees() {
        val csv="Date,Description,Debit,Credit,Fee,Balance,TrxID\n23-Nov-26,\"Coffee, \"\"large\"\"\",500.00,,5.00,1000.00,REF00001"
        val s=StatementParser.parse(StatementParser.csvToText(csv),Account.BKASH)
        assertEquals(-50000L,s.rows.single().amount);assertEquals(500L,s.rows.single().fee)
        assertTrue(s.rows.single().desc.contains("Coffee,"));assertFalse(s.rows.single().uncertain)
    }
    @Test fun pdfPositiveFeeIsNotSelectedAsPrincipal() {
        val s=StatementParser.parse("bKash Statement\nDate Out In Charge/Fee Balance\n23-Nov-26 Payment 500.00 5.00 1000.00",Account.BKASH)
        assertEquals(-50000L,s.rows.single().amount);assertEquals(500L,s.rows.single().fee)
    }
    @Test fun ambiguousUnknownColumnsAreExplicitlyMarked() {
        val s=StatementParser.parse("23-Nov-26 Payment 500.00 5.00 1000.00",Account.BKASH)
        assertTrue(s.rows.single().uncertain)
    }
    @Test fun multipleDpsAccountsAtSameProviderAreNotMerged() {
        val plans=DpsPlanner.plan(listOf(DpsPayment("IDLC",1000,100000,balance=100000,weekly=true,accountTail="1111"),DpsPayment("IDLC",2000,100000,balance=100000,weekly=true,accountTail="2222")),emptyList())
        assertEquals(setOf("1111","2222"),plans.map{it.accountTail}.toSet());assertEquals(2,plans.size)
        assertEquals(2,plans.map{it.identity}.distinct().size)
    }
    @Test fun pendingWalletInstallmentsAdvanceTheLatestDpsBalance() {
        val plans=DpsPlanner.plan(listOf(DpsPayment("IDLC",1000,100000,balance=2300000,weekly=true,accountTail="1111"),DpsPayment("IDLC",8*86400000L,100000)),emptyList())
        assertEquals(2400000L,plans.single().saved)
    }
    @Test fun encryptedBackupsRejectWrongPasswordsAndTampering() {
        val secret="offline-test-password".toCharArray();val bytes="private financial snapshot".toByteArray()
        val encrypted=BackupCrypto.encrypt(bytes,secret)
        assertArrayEquals(bytes,BackupCrypto.decrypt(encrypted,secret))
        assertFalse(encrypted.toString(Charsets.ISO_8859_1).contains("private financial"))
        for(file in listOf(encrypted,encrypted.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()})) {
            var rejected=false;try{BackupCrypto.decrypt(file,if(file===encrypted)"wrong-password".toCharArray() else secret)}catch(e:Exception){rejected=true};assertTrue(rejected)
        }
    }
}
