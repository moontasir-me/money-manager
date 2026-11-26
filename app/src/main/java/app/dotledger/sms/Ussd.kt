package app.dotledger.sms

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/** Optional: asks the operator for the current balance over USSD (single-reply codes only). */
object Ussd {
    data class Sim(val subId: Int, val slot: Int, val carrier: String)

    private fun granted(ctx: Context, p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun sims(ctx: Context): List<Sim> {
        if (!granted(ctx, Manifest.permission.READ_PHONE_STATE)) return emptyList()
        return runCatching {
            ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty()
                .map { Sim(it.subscriptionId, it.simSlotIndex + 1, (it.carrierName ?: it.displayName ?: "").toString()) }
                .sortedBy { it.slot }
        }.getOrDefault(emptyList())
    }

    fun codeFor(carrier: String): String? {
        val c = carrier.lowercase()
        return when {
            "grameen" in c || c.trim() == "gp" -> "*566#"
            "robi" in c -> "*222#"
            "airtel" in c -> "*778#"
            "banglalink" in c -> "*124#"
            "teletalk" in c -> "*152#"
            else -> null
        }
    }

    @SuppressLint("MissingPermission")
    fun request(ctx: Context, subId: Int, code: String, callback: (String?) -> Unit) {
        if (!granted(ctx, Manifest.permission.CALL_PHONE)) { callback(null); return }
        try {
            val base = ctx.getSystemService(TelephonyManager::class.java)
            val tm = if (subId >= 0) base.createForSubscriptionId(subId) else base
            tm.sendUssdRequest(code, object : TelephonyManager.UssdResponseCallback() {
                override fun onReceiveUssdResponse(t: TelephonyManager, request: String, response: CharSequence) =
                    callback(response.toString())

                override fun onReceiveUssdResponseFailed(t: TelephonyManager, request: String, failureCode: Int) =
                    callback(null)
            }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            callback(null)
        }
    }
}
