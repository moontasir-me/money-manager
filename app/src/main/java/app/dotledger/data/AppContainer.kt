package app.dotledger.data

import android.content.Context

/** Manual dependency container, created once by the Application. */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    val prefs = Prefs(app)
    val dao: LedgerDao = AppDatabase.create(app).dao()
    val dues = DuesRepository(app, dao)
    val ledger = LedgerRepository(app, dao, prefs, dues)
    val statements = StatementRepository(app, dao, prefs, ledger)
}
