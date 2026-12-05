package app.dotledger.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [TxnEntity::class, BalanceEntity::class, UnmatchedEntity::class, RuleEntity::class, DueEntity::class, StatementEntity::class, DpsEventEntity::class, StatementLineEntity::class, RestoreJournalEntity::class],
    version = 7,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        fun create(context: Context, name: String = "ledger.db"): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(M1_2, M2_3, M3_4, M4_5, M5_6, M6_7).build()

        val M6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE statements ADD COLUMN descriptionOnly INTEGER NOT NULL DEFAULT 0")
            }
        }

        val M5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS restore_journal (id INTEGER NOT NULL PRIMARY KEY, preferences TEXT NOT NULL)")
                db.execSQL("ALTER TABLE unmatched ADD COLUMN reason TEXT")
                db.execSQL("ALTER TABLE balances ADD COLUMN kind TEXT NOT NULL DEFAULT 'SMS'")
                db.execSQL("ALTER TABLE balances ADD COLUMN txnId INTEGER")
                db.execSQL("UPDATE balances SET kind='STATEMENT', timestamp=timestamp+86399999 WHERE dedupeKey LIKE 'stmt:%'")
                db.execSQL("UPDATE balances SET kind='USSD' WHERE dedupeKey LIKE 'ussd:%'")
                db.execSQL("CREATE TABLE IF NOT EXISTS statement_lines (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, lineKey TEXT NOT NULL, account TEXT NOT NULL, month TEXT NOT NULL, day INTEGER NOT NULL, amount INTEGER NOT NULL, fee INTEGER NOT NULL, balance INTEGER, description TEXT NOT NULL, seconds INTEGER, trxId TEXT, coverageEnd INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_statement_lines_lineKey ON statement_lines(lineKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_statement_lines_account_month ON statement_lines(account, month)")
            }
        }

        /**
         * 1.5 → 1.6: keep the SMS receive time next to the transaction time, and move statement
         * closing balances from the end to the start of their last day so same-day SMS win.
         */
        val M4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `txns` ADD COLUMN `receivedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `txns` SET `receivedAt` = `timestamp` WHERE `source` = 'SMS'")
                db.execSQL("UPDATE `balances` SET `timestamp` = `timestamp` - 86399999 WHERE `dedupeKey` LIKE 'stmt:%'")
            }
        }

        /** 1.4 → 1.5: user overrides survive a rebuild; weekly dues; DPS provider SMS. */
        val M3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `txns` ADD COLUMN `categoryLocked` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `dues` ADD COLUMN `userStopped` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `dues` ADD COLUMN `everyDays` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `dps_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`provider` TEXT NOT NULL, `type` TEXT NOT NULL, `amount` INTEGER NOT NULL, `balance` INTEGER, " +
                        "`weekly` INTEGER, `accountTail` TEXT, `timestamp` INTEGER NOT NULL, `dedupeKey` TEXT NOT NULL)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dps_events_dedupeKey` ON `dps_events` (`dedupeKey`)")
            }
        }

        /** 1.2 → 1.3: statement match results. */
        val M2_3 = object : Migration(2, 3) {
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
        val M1_2 = object : Migration(1, 2) {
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
