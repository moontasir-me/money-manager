package app.dotledger.sms

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs

/**
 * The transaction time written inside an SMS, which is more accurate than when the phone
 * received it (SMS can arrive late or out of order):
 *  - bKash: "… at 23/11/2026 20:11"
 *  - EBL:   "… on 07-NOV-26 10:45:16 PM"
 *  - DBBL:  "… on 09-10-2026 03:16:09 PM"
 */
object SmsTime {
    private const val TIME = "(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*([AaPp][Mm])?"
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private val D_M_Y = Regex("\\b(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})\\s+$TIME")
    private val D_MON_Y = Regex("\\b(\\d{1,2})-([A-Za-z]{3})-(\\d{2,4})\\s+$TIME")

    /** Max distance from the receive time for the written time to be trusted. */
    private const val TRUST_WINDOW_MS = 3 * 24 * 60 * 60 * 1000L

    fun parse(body: String): LocalDateTime? {
        D_M_Y.find(body)?.let { m ->
            val g = m.groupValues
            build(g[3], g[2].toInt(), g[1], g[4], g[5], g[6], g[7])?.let { return it }
        }
        D_MON_Y.find(body)?.let { m ->
            val g = m.groupValues
            val month = MONTHS.indexOf(g[2].lowercase()) + 1
            if (month > 0) build(g[3], month, g[1], g[4], g[5], g[6], g[7])?.let { return it }
        }
        return null
    }

    /** Transaction time in millis when it is written in the SMS and plausible, else [receivedAt]. */
    fun eventTime(body: String, receivedAt: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val written = parse(body)?.atZone(zone)?.toInstant()?.toEpochMilli() ?: return receivedAt
        return if (abs(written - receivedAt) <= TRUST_WINDOW_MS) written else receivedAt
    }

    private fun build(y: String, month: Int, d: String, h: String, min: String, s: String, ampm: String): LocalDateTime? {
        val year = y.toInt().let { if (it < 100) 2000 + it else it }
        var hour = h.toInt()
        when (ampm.lowercase()) {
            "pm" -> if (hour < 12) hour += 12
            "am" -> if (hour == 12) hour = 0
        }
        return runCatching {
            LocalDateTime.of(year, month, d.toInt(), hour, min.toInt(), s.ifEmpty { "0" }.toInt())
        }.getOrNull()
    }
}
