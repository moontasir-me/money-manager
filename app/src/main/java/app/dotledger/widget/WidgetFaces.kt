package app.dotledger.widget

import androidx.compose.ui.graphics.Color
import app.dotledger.data.DueEntity
import app.dotledger.model.Account
import app.dotledger.ui.AccBal
import app.dotledger.ui.Dot
import app.dotledger.ui.Fmt
import app.dotledger.ui.HOT_DAYS
import app.dotledger.ui.Summary
import app.dotledger.ui.dayRow
import app.dotledger.ui.daysFace
import app.dotledger.ui.digits
import app.dotledger.ui.dotWidth
import app.dotledger.ui.fitPitch
import app.dotledger.ui.paymentsLeft
import app.dotledger.ui.paymentsMade
import app.dotledger.ui.progress
import app.dotledger.ui.theme.NothingRed
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** A line of plain text; [y] is its baseline. All sizes in a [WidgetFace] are dp. */
class Label(val text: String, val x: Float, val y: Float, val size: Float, val color: Color, val align: Align = Align.START, val maxWidth: Float) {
    enum class Align { START, CENTER, END }
}

class WidgetFace(val round: Boolean, val dots: List<Dot>, val labels: List<Label>, val description: String)

class WidgetColors(val card: Color, val text: Color, val dim: Color, val mid: Color, val off: Color, val red: Color) {
    companion object {
        val LIGHT = WidgetColors(Color.White, Color.Black, Color(0xFF6B6B6B), Color(0xFF8B8A85), Color(0xFFDADAD8), NothingRed)
        val DARK = WidgetColors(Color(0xFF111111), Color.White, Color(0xFF9A9A9A), Color(0xFF8B8A85), Color(0xFF3A3A3A), NothingRed)
    }
}

private const val RIM = 48

/** Total balance in a circle. The rim is split between the accounts the way the money is. */
fun balanceWidget(w: Float, h: Float, accounts: Map<Account, AccBal>, limits: Map<Account, Long>, c: WidgetColors): WidgetFace {
    val money = accounts.filterKeys { it != Account.PHONE }
    val known = money.mapNotNull { (a, b) -> b.amount?.let { a to it } }
    val total = known.sumOf { it.second }
    val positive = known.sumOf { maxOf(0L, it.second) }
    val low = accounts.count { (a, b) -> val limit = limits[a] ?: 0; b.amount != null && limit > 0 && b.amount < limit }
    val colors = mapOf(Account.BKASH to c.red, Account.EBL to c.text, Account.DBBL to c.mid)

    val size = minOf(w, h)
    val radius = size / 2 - 12f
    var sum = 0L
    val ends = known.map { (a, v) -> sum += maxOf(0L, v); a to sum }
    val rim = List(RIM) { i ->
        val a = i / RIM.toFloat() * 2 * PI - PI / 2
        val owner = if (positive == 0L) null else ends.firstOrNull { (i + .5) / RIM * positive <= it.second }?.first
        Dot(w / 2 + cos(a).toFloat() * radius, h / 2 + sin(a).toFloat() * radius, size * if (owner == null) .009f else .0165f,
            if (owner == null) c.off else colors[owner] ?: c.dim)
    }
    val text = if (known.isEmpty()) "--" else (if (total < 0) "-" else "") + Fmt.whole(total)
    val pitch = fitPitch(text, size * .036f, size * .68f)
    val note = when {
        low > 0 -> "$low low"
        known.size < money.size -> "${known.size} of ${money.size}"
        else -> "৳"
    }
    return WidgetFace(true, rim + digits(text, pitch, (w - dotWidth(text) * pitch) / 2, h / 2 - 3.5f * pitch, c.text), listOf(
        Label("Balance", w / 2, h / 2 - size * .2f, 13f, c.dim, Label.Align.CENTER, size * .6f),
        Label(note, w / 2, h / 2 + size * .2f + 9f, 13f, if (low > 0) c.red else c.dim, Label.Align.CENTER, size * .6f),
    ), if (known.isEmpty()) "Balance unavailable" else "Balance ৳${Fmt.money(total)}" + if (low > 0) ", $low low" else "")
}

private const val ROW = 60f
private const val WIDE = 240f
private const val STEP = 15f

/** The next loans and DPS, soonest first: as many as fit. A wide widget also shows every payment as a dot. */
fun duesWidget(w: Float, h: Float, dues: List<DueEntity>, today: Long, c: WidgetColors): WidgetFace {
    val shown = dues.sortedBy { it.nextDue }.take(((h - 20f) / ROW).toInt().coerceIn(1, 5))
    if (shown.isEmpty()) return WidgetFace(false, digits("--", 6f, w / 2 - dotWidth("--") * 3f, h / 2 - 25f, c.mid),
        listOf(Label("Nothing due", w / 2, h / 2 + 30f, 14f, c.dim, Label.Align.CENTER, w - 36f)), "Nothing due")
    val wide = w >= WIDE
    val left = 18f
    val right = w - 18f
    val rowH = (h - 16f) / shown.size
    val dots = mutableListOf<Dot>()
    val labels = mutableListOf<Label>()
    shown.forEachIndexed { i, d ->
        val top = 8f + rowH * i + (rowH - 52f) / 2
        val days = d.nextDue - today
        val color = if (days <= HOT_DAYS) c.red else c.text
        val date = LocalDate.ofEpochDay(d.nextDue).let { "%02d %s".format(Locale.US, it.dayOfMonth, it.month.name.take(3)) }
        if (i > 0) { val n = ((right - left) / 6f).toInt(); repeat(n + 1) { dots += Dot(left + (right - left) * it / n, 8f + rowH * i, .8f, c.off) } }
        if (wide) {
            val pitch = 2.7f
            val dateW = dotWidth(date) * pitch
            dots += digits(date, pitch, right - dateW, top + 1f, color)
            labels += Label(d.title, left, top + 13f, 14f, c.text, maxWidth = right - left - dateW - 10f)
            labels += Label(due(days), right, top + 49f, 12f, if (days <= HOT_DAYS) c.red else c.dim, Label.Align.END, 90f)
            if (d.paymentsMade() > 0 || d.principal != null) {
                dots += payments(d, left, top + 28f, right - left, c)
                labels += Label(d.progress(), left, top + 49f, 12f, c.dim, maxWidth = right - left - 96f)
            } else labels += Label("৳" + Fmt.whole(d.amount), left, top + 49f, 12f, c.dim, maxWidth = right - left - 96f)
        } else {
            val pitch = fitPitch(date, 2.9f, right - left)
            labels += Label(d.title, left, top + 11f, 13f, c.text, maxWidth = right - left)
            dots += digits(date, pitch, left, top + 17f, color)
            labels += Label(due(days), left, top + 51f, 12f, if (days <= HOT_DAYS) c.red else c.dim, maxWidth = right - left)
        }
    }
    return WidgetFace(false, dots, labels, shown.joinToString(". ") { "${it.title}, ৳${Fmt.money(it.amount)}, ${due(it.nextDue - today).lowercase()}" })
}

private fun due(days: Long) = when {
    days < -1 -> "${-days} days late"; days == -1L -> "1 day late"; days == 0L -> "Today"; days == 1L -> "Tomorrow"; else -> "In $days days"
}

/** Paid payments filled, the next one a ring, later ones small. The oldest paid ones drop off when they don't fit. */
private fun payments(d: DueEntity, x: Float, y: Float, width: Float, c: WidgetColors): List<Dot> {
    val made = d.paymentsMade()
    val n = made + d.paymentsLeft()
    val room = (width / STEP).toInt().coerceIn(3, 16)
    val from = (made + 3 - room).coerceIn(0, maxOf(0, n - room))
    return (from until minOf(n, from + room)).mapIndexed { i, p ->
        Dot(x + 4.2f + i * STEP, y, if (p <= made) 4.2f else 1.8f, if (p <= made) c.red else c.mid, ring = p == made)
    }
}

/** The month as a calendar of spending days, above the totals. */
fun monthWidget(w: Float, h: Float, month: YearMonth, daily: LongArray, summary: Summary, today: Int, c: WidgetColors): WidgetFace {
    val face = daysFace(month, daily, today, null)
    val scale = minOf(w / 358f, h / 338f)
    val start = 24f * scale + 2f
    val end = w - start
    val base = h - 26f * scale
    val spentHeight = 7 * 5.4f * scale
    val above = base - spentHeight - 7f
    // The rows of the calendar share the room between the title and the totals.
    val shift = month.atDay(1).dayOfWeek.value - 1
    val rows = (shift + daily.size - 1) / 7 + 1
    val calendarTop = 20f * scale + 24f
    val step = (above - 14f - calendarTop) / rows
    val column = (end - start) / 7
    val grow = minOf(step, column, 40f) / dayRow(month)
    // The last dots of the face are its total, which is drawn smaller here to leave room for the income.
    val calendar = face.dots.take(daily.size).mapIndexed { i, d ->
        val cell = i + shift
        Dot(start + column * (cell % 7 + .5f), calendarTop + step * (cell / 7 + .5f), d.r * grow, themed(d, c))
    }
    val spent = Fmt.whole(summary.spent)
    val income = Fmt.whole(summary.income)
    val spentPitch = fitPitch(spent, 5.4f * scale, (end - start) * .56f)
    val incomePitch = fitPitch(income, 3.2f * scale, (end - start) * .36f)
    val dots = calendar +
        digits(spent, spentPitch, start, base - 7 * spentPitch, c.red) +
        digits(income, incomePitch, end - dotWidth(income) * incomePitch, base - 7 * incomePitch, c.text)
    return WidgetFace(false, dots, listOf(
        Label(face.title, start, 20f * scale + 14f, 14f, c.text, maxWidth = 200f * scale),
        Label("Spent", start, above, 12f, c.dim, maxWidth = 120f * scale),
        Label("In", end, above, 12f, c.dim, Label.Align.END, 100f * scale),
    ), "${face.title}. Spent ৳${Fmt.money(summary.spent)}, money in ৳${Fmt.money(summary.income)}")
}

/** [daysFace] is coloured for the black card in the app. */
private fun themed(d: Dot, c: WidgetColors): Color = when (d.color) {
    app.dotledger.ui.RED -> c.red
    app.dotledger.ui.ON -> c.text
    app.dotledger.ui.OFF -> c.off
    else -> c.mid
}
