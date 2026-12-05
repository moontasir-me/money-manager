package app.dotledger.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Values of [TxnEntity.source]. */
object TxnSource {
    const val SMS = "SMS"
    const val MANUAL = "MANUAL"
    const val STATEMENT = "STATEMENT"
}

/** Values of [DueEntity.kind]. */
object DueKind {
    const val LOAN = "LOAN"
    const val DPS = "DPS"
    const val CUSTOM = "CUSTOM"
}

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
    /** One of [TxnSource]. */
    val source: String,
    val sender: String? = null,
    val body: String? = null,
    val dedupeKey: String,
    /** Soft delete, so a re-import never brings a deleted SMS back. */
    val deleted: Boolean = false,
    /** Set when the user picks a category; rebuilds never overwrite it. */
    @ColumnInfo(defaultValue = "0") val categoryLocked: Boolean = false,
    /** When the phone received the SMS ([timestamp] is when the transaction happened); 0 if unknown. */
    @ColumnInfo(defaultValue = "0") val receivedAt: Long = 0,
)

@Entity(tableName = "balances", indices = [Index(value = ["dedupeKey"], unique = true), Index("account")])
data class BalanceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val account: String,
    val amount: Long,
    val timestamp: Long,
    val dedupeKey: String,
    @ColumnInfo(defaultValue = "'SMS'") val kind: String = "SMS",
    val txnId: Long? = null,
)

@Entity(tableName = "unmatched", indices = [Index(value = ["dedupeKey"], unique = true)])
data class UnmatchedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val account: String,
    val sender: String,
    val body: String,
    val timestamp: Long,
    val dedupeKey: String,
    val reason: String? = null,
)

/** An upcoming payment: a loan installment, a DPS, or a manual reminder. Dates are epoch days. */
@Entity(tableName = "dues", indices = [Index(value = ["dedupeKey"], unique = true)])
data class DueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** One of [DueKind]. */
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
    /** Stopped by the user; rebuilds keep it inactive. */
    @ColumnInfo(defaultValue = "0") val userStopped: Boolean = false,
    /** Repeat interval in days; 0 = monthly. */
    @ColumnInfo(defaultValue = "0") val everyDays: Int = 0,
)

/** A DPS provider's own SMS (e.g. IDLC): an installment confirmation or a maturity notice. */
@Entity(tableName = "dps_events", indices = [Index(value = ["dedupeKey"], unique = true)])
data class DpsEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** "IDLC" */
    val provider: String,
    /** INSTALLMENT or MATURED */
    val type: String,
    /** installment or maturity amount, paisa */
    val amount: Long,
    /** DPS balance after the installment, paisa */
    val balance: Long? = null,
    /** true weekly, false monthly, null not stated */
    val weekly: Boolean? = null,
    /** last 4 digits of the DPS account */
    val accountTail: String? = null,
    val timestamp: Long,
    val dedupeKey: String,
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
    /** Repeat uploads refresh descriptions; financial changes require an explicit review action. */
    @ColumnInfo(defaultValue = "0") val descriptionOnly: Boolean = false,
)

@Entity(tableName = "rules")
data class RuleEntity(@PrimaryKey val keyword: String, val category: String)

/** Latest uploaded rows are retained so review decisions and summary counters survive closing the sheet. */
@Entity(tableName = "statement_lines", indices = [Index(value = ["lineKey"], unique = true), Index(value = ["account", "month"])])
data class StatementLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val lineKey: String, val account: String, val month: String, val day: Long,
    val amount: Long, val fee: Long, val balance: Long?, val description: String,
    val seconds: Int?, val trxId: String?, val coverageEnd: Long,
)

/** Crash-recovery journal for preferences committed alongside a restored database. */
@Entity(tableName="restore_journal")
data class RestoreJournalEntity(@PrimaryKey val id:Int=1,val preferences:String)
