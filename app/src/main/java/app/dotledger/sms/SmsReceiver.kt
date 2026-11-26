package app.dotledger.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.dotledger.LedgerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Live SMS hook. Multi-part messages are joined per sender before parsing. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val repo = (context.applicationContext as LedgerApp).repo
        val grouped = parts.filterNotNull().groupBy { it.originatingAddress ?: "" }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                for ((sender, msgs) in grouped) {
                    val body = msgs.joinToString("") { it.messageBody ?: "" }
                    runCatching { repo.ingest(sender, body, msgs.first().timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis(), live = true) }
                    runCatching { repo.checkDues() }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
