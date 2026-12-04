package app.dotledger.model

import java.math.RoundingMode

/** Bounded, exact money conversion shared by UI, SMS and statement import. */
object Money {
    const val MAX_PAISA = 99_999_999_999_999L
    fun normalizeDigits(text: String): String = buildString(text.length) {
        text.forEach { append(if (it in '০'..'৯') '0' + (it - '০') else it) }
    }
    fun paisa(text: String, signed: Boolean = false): Long? {
        val value = normalizeDigits(text).trim().replace(",", "")
        if (!Regex(if (signed) "-?[0-9]+(?:\\.[0-9]{1,2})?" else "[0-9]+(?:\\.[0-9]{1,2})?").matches(value)) return null
        return runCatching {
            value.toBigDecimal().movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
        }.getOrNull()?.takeIf { it in (if (signed) -MAX_PAISA else 0L)..MAX_PAISA }
    }
}
