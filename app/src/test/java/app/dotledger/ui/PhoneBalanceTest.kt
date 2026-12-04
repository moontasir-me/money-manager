package app.dotledger.ui

import app.dotledger.data.BalanceEntity
import app.dotledger.data.TxnEntity
import org.junit.Assert.*
import org.junit.Test

class PhoneBalanceTest {
    private val recharge = TxnEntity(id=1, account="PHONE", direction="IN", amount=56300,
        category="Top-up", timestamp=2000, source="SMS", dedupeKey="test")
    @Test fun telechargeUpdatesAnEstimateAfterTheLastReportedBalance() {
        val snap = BalanceEntity(account="PHONE",amount=4589,timestamp=1000,dedupeKey="before")
        val result = accountBalances(listOf(recharge),listOf(snap)).getValue(app.dotledger.model.Account.PHONE)
        assertEquals(60889L,result.amount); assertTrue(result.estimated)
        assertEquals(2000L,result.updated)
    }
    @Test fun newOperatorSnapshotSupersedesTopupsAndUnknownStartsStayUnknown() {
        val snap = BalanceEntity(account="PHONE",amount=4411,timestamp=3000,dedupeKey="after")
        val result = accountBalances(listOf(recharge),listOf(snap)).getValue(app.dotledger.model.Account.PHONE)
        assertEquals(4411L,result.amount); assertFalse(result.estimated)
        assertNull(accountBalances(listOf(recharge),emptyList()).getValue(app.dotledger.model.Account.PHONE).amount)
    }
}
