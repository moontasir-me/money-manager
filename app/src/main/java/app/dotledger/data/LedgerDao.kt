package app.dotledger.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface LedgerDao {
    @Query("SELECT id,account,direction,amount,fee,balanceAfter,counterparty,trxId,category,note,timestamp,source,sender,NULL AS body,dedupeKey,deleted,categoryLocked,receivedAt FROM txns WHERE deleted = 0 ORDER BY timestamp DESC, id DESC")
    fun observeTxns(): Flow<List<TxnEntity>>

    @Query("SELECT * FROM txns WHERE deleted = 0 ORDER BY timestamp ASC, id ASC")
    suspend fun allTxns(): List<TxnEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTxn(t: TxnEntity): Long

    @Update
    suspend fun updateTxn(t: TxnEntity)

    @Query("SELECT * FROM txns WHERE account = :account AND trxId = :trxId COLLATE NOCASE LIMIT 1")
    suspend fun txnByTrxId(account: String, trxId: String): TxnEntity?

    @Query("SELECT * FROM txns WHERE dedupeKey = :key LIMIT 1")
    suspend fun txnByKey(key: String): TxnEntity?

    @Query("SELECT * FROM txns WHERE deleted = 0 AND account = :account AND trxId COLLATE NOCASE IN (:references)")
    suspend fun txnsByReferences(account:String,references:List<String>):List<TxnEntity>

    @Query("SELECT * FROM txns WHERE id = :id LIMIT 1") suspend fun txnById(id: Long): TxnEntity?
    @Query("SELECT * FROM txns ORDER BY timestamp,id") suspend fun includingDeleted(): List<TxnEntity>
    @Query("SELECT * FROM txns WHERE (dedupeKey = :key OR dedupeKey LIKE :key || ':%') AND (CASE WHEN receivedAt > 0 THEN receivedAt ELSE timestamp END) BETWEEN :from AND :to LIMIT 1")
    suspend fun nearMessage(key: String, from: Long, to: Long): TxnEntity?

    @Query("UPDATE txns SET deleted = 1 WHERE id = :id")
    suspend fun softDelete(id: Long)

    @Query("UPDATE txns SET category = :category, categoryLocked = 1 WHERE deleted = 0 AND lower(counterparty) = :cpLower")
    suspend fun recategorize(cpLower: String, category: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBalance(b: BalanceEntity): Long

    @androidx.room.Upsert suspend fun upsertBalance(b: BalanceEntity)
    @Query("SELECT * FROM balances WHERE dedupeKey = :key LIMIT 1") suspend fun balanceByKey(key: String): BalanceEntity?
    @Query("SELECT * FROM balances ORDER BY timestamp,id") suspend fun allBalances(): List<BalanceEntity>
    @Query("SELECT * FROM dues ORDER BY id") suspend fun allDues(): List<DueEntity>
    @Query("SELECT * FROM statements ORDER BY month") suspend fun allStatements(): List<StatementEntity>
    @Query("SELECT * FROM statement_lines ORDER BY day,id") suspend fun allLines(): List<StatementLineEntity>
    @Query("SELECT * FROM statement_lines WHERE account = :account AND month = :month ORDER BY day,id") suspend fun lines(account: String, month: String): List<StatementLineEntity>
    @Query("SELECT * FROM statement_lines WHERE account = :account AND trxId = :reference COLLATE NOCASE ORDER BY day,id") suspend fun linesByReference(account:String,reference:String):List<StatementLineEntity>
    @Query("DELETE FROM statement_lines WHERE account = :account AND month = :month") suspend fun deleteLines(account: String, month: String)
    @Insert suspend fun insertLines(lines: List<StatementLineEntity>)
    @Query("DELETE FROM restore_journal") suspend fun clearRestoreJournal()
    @Query("DELETE FROM statement_lines") suspend fun clearLines()
    @Query("DELETE FROM balances WHERE txnId = :txnId") suspend fun deleteTxnBalances(txnId: Long)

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

    /** Matured DPS plans, newest first; [DueEntity.nextDue] is the day they matured. */
    @Query("SELECT * FROM dues WHERE kind = 'DPS' AND active = 0 AND principal IS NOT NULL ORDER BY nextDue DESC, id DESC")
    fun observeFinishedDps(): Flow<List<DueEntity>>

    @Query("SELECT * FROM dues WHERE active = 1 ORDER BY nextDue, id")
    suspend fun activeDues(): List<DueEntity>

    @Query("SELECT * FROM dues WHERE active = 1 AND kind = 'LOAN' ORDER BY createdAt, id")
    suspend fun openLoans(): List<DueEntity>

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

    @Query("SELECT * FROM txns WHERE account = :account AND source = 'STATEMENT' AND timestamp BETWEEN :from AND :to")
    suspend fun statementCandidates(account:String,from:Long,to:Long):List<TxnEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStatement(s: StatementEntity)

    @Query("SELECT * FROM statements ORDER BY month DESC")
    fun observeStatements(): Flow<List<StatementEntity>>

    @Query("DELETE FROM statements") suspend fun clearStatements()
    @Query("DELETE FROM txns") suspend fun clearTxns()
    @Query("DELETE FROM balances") suspend fun clearBalances()
    @Query("DELETE FROM rules") suspend fun clearRules()
}
