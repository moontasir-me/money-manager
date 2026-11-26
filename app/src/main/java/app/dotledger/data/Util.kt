package app.dotledger.data

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Small helpers shared by the repositories. */
internal object Util {
    private val dayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.US)

    fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** "1,250.50" from paisa. */
    fun money(paisa: Long): String = "%,d.%02d".format(Locale.US, paisa / 100, paisa % 100)

    fun dayLabel(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(dayFormat)

    fun dateOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

    fun startOf(date: LocalDate): Long = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
