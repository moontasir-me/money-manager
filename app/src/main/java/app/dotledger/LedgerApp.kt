package app.dotledger

import android.app.Application
import app.dotledger.data.AppDatabase
import app.dotledger.data.Prefs
import app.dotledger.data.Repo
import app.dotledger.notify.DueWorker
import app.dotledger.notify.Notifier

class LedgerApp : Application() {
    val repo: Repo by lazy { Repo(this, AppDatabase.create(this), Prefs(this)) }

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this)
        DueWorker.schedule(this)
    }
}
