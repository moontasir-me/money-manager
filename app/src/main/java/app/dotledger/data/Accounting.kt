package app.dotledger.data

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction

/** Shared accounting policy for every dashboard, report, notification and alert. */
object Accounting {
    fun delta(t: TxnEntity): Long = (if (t.direction == Direction.OUT.name) -t.amount else t.amount) - t.fee
    fun projected(all: List<TxnEntity>): List<TxnEntity> = buildList {
        for (t in all) {
            if (t.deleted || t.account == Account.PHONE.name) continue
            val neutral = Categories.isNeutral(t.category)
            if (!neutral) add(t.copy(fee = if (t.direction == Direction.OUT.name) t.fee else 0))
            if (t.fee > 0 && (neutral || t.direction == Direction.IN.name)) {
                add(t.copy(direction = Direction.OUT.name, amount = t.fee, fee = 0, category = "Fees"))
            }
        }
    }
    data class Balance(val amount: Long?, val updated: Long?, val estimated: Boolean = false)
    fun balance(account: Account, transactions: List<TxnEntity>, snapshots: List<BalanceEntity>): Balance {
        val snap = snapshots.filter { it.account == account.name }
            .maxWithOrNull(compareBy<BalanceEntity>({ it.timestamp }, { if (it.kind == "STATEMENT") 1 else 0 }, { it.id }))
        val live = transactions.filter { !it.deleted && it.account == account.name }
        if (snap == null && account != Account.CASH) return Balance(null, null)
        val later = if (snap == null) live else live.filter {
            it.timestamp > snap.timestamp || (it.timestamp == snap.timestamp && snap.txnId != null && it.id > snap.txnId)
        }
        return Balance((snap?.amount ?: 0) + later.sumOf(::delta), later.maxOfOrNull { it.timestamp } ?: snap?.timestamp,
            later.isNotEmpty() && account != Account.CASH)
    }
    /** The balance at each of [ends] (ascending instants), or null before the first known balance. */
    fun history(account: Account, transactions: List<TxnEntity>, snapshots: List<BalanceEntity>, ends: List<Long>): List<Long?> {
        val rows = transactions.filter { it.account == account.name }
        val known = snapshots.filter { it.account == account.name }
        return ends.map { end -> balance(account, rows.filter { it.timestamp < end }, known.filter { it.timestamp < end }).amount }
    }
}
