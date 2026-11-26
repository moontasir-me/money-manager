package app.dotledger.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "txns", indices = [Index(value = ["dedupeKey"], unique = true), Index("timestamp")])
data class TxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val account: String,
    val direction: String,
    /** paisa */
    val amount: Long,
    val fee: Long = 0,
    val balanceAfter: Long? = null,
    val counterparty: String? = null,
    val trxId: String? = null,
    val category: String,
    val note: String? = null,
    val timestamp: Long,
    /** "SMS" or "MANUAL" */
    val source: String,
    val sender: String? = null,
    val body: String? = null,
    val dedupeKey: String,
    /** Soft delete, so a re-import never brings a deleted SMS back. */
    val deleted: Boolean = false,
)

@Entity(tableName = "balances", indices = [Index(value = ["dedupeKey"], unique = true), Index("account")])
data class BalanceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val account: String,
    val amount: Long,
    val timestamp: Long,
    val dedupeKey: String,
)

@Entity(tableName = "unmatched", indices = [Index(value = ["dedupeKey"], unique = true)])
data class UnmatchedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val account: String,
    val sender: String,
    val body: String,
    val timestamp: Long,
    val dedupeKey: String,
)

/** An upcoming payment: a loan installment, a DPS, or a manual reminder. Dates are epoch days. */
@Entity(tableName = "dues", indices = [Index(value = ["dedupeKey"], unique = true)])
data class DueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** LOAN, DPS or CUSTOM */
    val kind: String,
    val title: String,
    /** installment / monthly amount, paisa */
    val amount: Long,
    val firstDue: Long,
    val nextDue: Long,
    /** loans only */
    val principal: Long? = null,
    val paid: Long = 0,
    val active: Boolean = true,
    val createdAt: Long,
    val dedupeKey: String,
    /** "<nextDue>:<stage>" of the last reminder sent, so each one fires once */
    val lastNotified: String? = null,
)

/** Result of matching one uploaded statement (one account, one month). */
@Entity(tableName = "statements", indices = [Index(value = ["account", "month"], unique = true)])
data class StatementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val account: String,
    /** "2026-10" */
    val month: String,
    val rows: Int,
    val matched: Int,
    val missing: Int,
    val extra: Int,
    val closing: Long?,
    val importedAt: Long,
)

@Entity(tableName = "rules")
data class RuleEntity(@PrimaryKey val keyword: String, val category: String)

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

@Database(
    entities = [TxnEntity::class, BalanceEntity::class, UnmatchedEntity::class, RuleEntity::class, DueEntity::class, StatementEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "ledger.db").addMigrations(M1_2, M2_3).build()

        /** 1.2 → 1.3: statement match results. */
        private val M2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `statements` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`account` TEXT NOT NULL, `month` TEXT NOT NULL, `rows` INTEGER NOT NULL, `matched` INTEGER NOT NULL, " +
                        "`missing` INTEGER NOT NULL, `extra` INTEGER NOT NULL, `closing` INTEGER, `importedAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_statements_account_month` ON `statements` (`account`, `month`)")
            }
        }

        /** 1.0 → 1.1: adds the dues table. Existing entries are kept. */
        private val M1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `dues` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `title` TEXT NOT NULL, `amount` INTEGER NOT NULL, " +
                        "`firstDue` INTEGER NOT NULL, `nextDue` INTEGER NOT NULL, `principal` INTEGER, " +
                        "`paid` INTEGER NOT NULL, `active` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`dedupeKey` TEXT NOT NULL, `lastNotified` TEXT)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dues_dedupeKey` ON `dues` (`dedupeKey`)")
            }
        }
    }
}
