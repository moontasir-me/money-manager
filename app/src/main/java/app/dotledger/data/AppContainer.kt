package app.dotledger.data

import android.content.Context

/** Manual dependency container, created once by the Application. */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    val prefs = Prefs(app)
    val database = AppDatabase.create(app)
    val dao: LedgerDao = database.dao()
    val mutations = Mutations(database)
    val dues = DuesRepository(app, dao, mutations)
    val ledger = LedgerRepository(app, dao, prefs, dues, mutations)
    val backups = BackupRepository(database, prefs, mutations)
    val statements = StatementRepository(app, dao, prefs, ledger, mutations)
    init { runCatching { backups.completePendingRestore() }; ledger.onLedgerChanged = { statements.refreshStored() } }
}
