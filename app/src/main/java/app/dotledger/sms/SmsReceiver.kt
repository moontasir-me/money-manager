package app.dotledger.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.dotledger.container
import app.dotledger.notify.catchUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Live SMS hook. Multi-part messages are joined per sender before parsing. */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return

        val container = context.container
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                for ((sender, messages) in parts.groupBy { it.originatingAddress.orEmpty() }) {
                    val body = messages.joinToString("") { it.messageBody.orEmpty() }
                    val time = messages.first().timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
                    runCatching { container.ledger.ingest(sender, body, time, live = true, arrivedAt = System.currentTimeMillis()) }
                }
                // Earlier SMS may have been missed; read them before deciding what is still unpaid.
                catchUp(context.applicationContext)
                runCatching { container.dues.sendDueReminders() }
            } finally {
                pending.finish()
            }
        }
    }
}
