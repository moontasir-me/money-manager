package app.dotledger.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
