package app.dotledger.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface LedgerDao {
    @Query("SELECT * FROM txns WHERE deleted = 0 ORDER BY timestamp DESC, id DESC")
    fun observeTxns(): Flow<List<TxnEntity>>

    @Query("SELECT * FROM txns WHERE deleted = 0 ORDER BY timestamp ASC, id ASC")
    suspend fun allTxns(): List<TxnEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTxn(t: TxnEntity): Long

    @Update
    suspend fun updateTxn(t: TxnEntity)

    @Query("SELECT * FROM txns WHERE deleted = 0 AND account = :account AND trxId = :trxId LIMIT 1")
    suspend fun txnByTrxId(account: String, trxId: String): TxnEntity?

    @Query("UPDATE txns SET deleted = 1 WHERE id = :id")
    suspend fun softDelete(id: Long)

    @Query("UPDATE txns SET category = :category WHERE deleted = 0 AND lower(counterparty) = :cpLower")
    suspend fun recategorize(cpLower: String, category: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBalance(b: BalanceEntity): Long

    @Query(
        "SELECT * FROM balances b WHERE b.timestamp = " +
            "(SELECT MAX(timestamp) FROM balances WHERE account = b.account) ORDER BY id",
    )
    fun observeLatestBalances(): Flow<List<BalanceEntity>>

    @Query("UPDATE balances SET timestamp = :timestamp WHERE dedupeKey = :key")
    suspend fun retimeBalance(key: String, timestamp: Long)

    @Query("DELETE FROM balances WHERE dedupeKey = :key")
    suspend fun deleteBalance(key: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertUnmatched(u: UnmatchedEntity): Long

    @Query("DELETE FROM unmatched WHERE dedupeKey = :key")
    suspend fun deleteUnmatched(key: String)

    @Query("DELETE FROM unmatched WHERE id NOT IN (SELECT id FROM unmatched ORDER BY timestamp DESC LIMIT 200)")
    suspend fun trimUnmatched()

    @Query("SELECT * FROM unmatched ORDER BY timestamp DESC")
    fun observeUnmatched(): Flow<List<UnmatchedEntity>>

    @Query("SELECT * FROM unmatched ORDER BY timestamp ASC")
    suspend fun allUnmatched(): List<UnmatchedEntity>

    @Query("DELETE FROM unmatched")
    suspend fun clearUnmatched()

    @Query("SELECT * FROM rules")
    suspend fun rules(): List<RuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(r: RuleEntity)

    @Query("SELECT * FROM dues WHERE active = 1 ORDER BY nextDue, id")
    fun observeActiveDues(): Flow<List<DueEntity>>

    @Query("SELECT * FROM dues WHERE active = 1 ORDER BY nextDue, id")
    suspend fun activeDues(): List<DueEntity>

    @Query("SELECT * FROM dues WHERE active = 1 AND kind = 'LOAN' ORDER BY createdAt, id")
    suspend fun openLoans(): List<DueEntity>

    @Query("SELECT * FROM dues WHERE dedupeKey = :key LIMIT 1")
    suspend fun dueByKey(key: String): DueEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDue(d: DueEntity): Long

    @Update
    suspend fun updateDue(d: DueEntity)

    @Query("SELECT * FROM dues WHERE kind = 'LOAN' ORDER BY createdAt, id")
    suspend fun allLoans(): List<DueEntity>

    @Update
    suspend fun updateDues(dues: List<DueEntity>)

    @Update
    suspend fun updateTxns(txns: List<TxnEntity>)

    @Query("SELECT * FROM dues WHERE kind = 'DPS'")
    suspend fun dpsDues(): List<DueEntity>

    @Query("DELETE FROM dues WHERE id = :id")
    suspend fun deleteDue(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDpsEvent(e: DpsEventEntity): Long

    @Query("SELECT * FROM dps_events ORDER BY timestamp")
    suspend fun dpsEvents(): List<DpsEventEntity>

    @Query("DELETE FROM dps_events") suspend fun clearDpsEvents()

    @Query("DELETE FROM dues") suspend fun clearDues()

    @Query("SELECT * FROM balances ORDER BY timestamp")
    fun observeAllBalances(): Flow<List<BalanceEntity>>

    @Query("SELECT * FROM txns WHERE deleted = 0 AND account = :account AND timestamp BETWEEN :from AND :to")
    suspend fun txnsBetween(account: String, from: Long, to: Long): List<TxnEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStatement(s: StatementEntity)

    @Query("SELECT * FROM statements ORDER BY month DESC")
    fun observeStatements(): Flow<List<StatementEntity>>

    @Query("DELETE FROM statements") suspend fun clearStatements()
    @Query("DELETE FROM txns") suspend fun clearTxns()
    @Query("DELETE FROM balances") suspend fun clearBalances()
    @Query("DELETE FROM rules") suspend fun clearRules()
}
