package app.dotledger

import android.app.Application
import app.dotledger.data.AppContainer
import app.dotledger.notify.DueWorker
import app.dotledger.notify.InboxWatcher
import app.dotledger.notify.Notifier

class LedgerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifier.createChannels(this)
        DueWorker.schedule(this)
        InboxWatcher.watch(this)
    }
}

/** The app's dependency container, from any context. */
val android.content.Context.container: AppContainer
    get() = (applicationContext as LedgerApp).container
