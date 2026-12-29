package app.dotledger.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.ui.theme.N
import app.dotledger.ui.theme.Palette
import java.time.YearMonth
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val CHART_W = 318f
private const val CHART_H = 270f
private const val BAR_DOTS = 16

private fun barDots(daily: LongArray, day: Int?, c: Palette): List<Dot> = buildList {
    val step = CHART_W / daily.size
    val max = daily.max().coerceAtLeast(1)
    val red = day ?: daily.indices.maxBy { daily[it] }
    daily.forEachIndexed { i, v ->
        val lit = if (v > 0) ceil(v.toDouble() / max * BAR_DOTS).toInt().coerceIn(1, BAR_DOTS) else 0
        repeat(BAR_DOTS) { j ->
            add(Dot(i * step + step / 2, 258 - j * 15.5f, if (j < lit) 4f else 1.1f, if (j >= lit) c.faint else if (i == red) c.red else c.text))
        }
    }
}

/** The slice at [share] (0..1, clockwise from the top). */
fun sliceAt(amounts: List<Long>, share: Float): Int {
    val total = amounts.sum().coerceAtLeast(1)
    var end = 0L
    amounts.forEachIndexed { i, v -> end += v; if (share < end.toDouble() / total) return i }
    return amounts.lastIndex
}

private fun pieDots(cats: List<Pair<String, Long>>, picked: Int, c: Palette): List<Dot> {
    val amounts = cats.map { it.second }
    val looks = listOf(4.4f to c.text, 4.2f to c.dim, 2.6f to c.text, 2.4f to c.dim, 3.4f to c.faint)
    val ring = buildList {
        repeat(7) { r ->
            val radius = 50 + r * 12.4f
            val n = (2 * PI * radius / 12.4).roundToInt()
            repeat(n) { i ->
                val share = i / n.toFloat()
                val k = sliceAt(amounts, share)
                val a = share * 2 * PI - PI / 2
                val out = radius + if (k == picked) 6 else 0
                val (size, color) = looks[k % looks.size]
                add(share to Dot(CHART_W / 2 + cos(a).toFloat() * out, CHART_H / 2 + sin(a).toFloat() * out, if (k == picked) 5f else size, if (k == picked) c.red else color))
            }
        }
    }.sortedBy { it.first }.map { it.second }
    val text = "${(amounts[picked] * 100.0 / amounts.sum().coerceAtLeast(1)).roundToInt()}%"
    return ring + digits(text, 3.6f, CHART_W / 2 - dotWidth(text) * 1.8f, CHART_H / 2 - 12.6f, c.text)
}

/** A month's spending per day or per category: the same dots rearranged. Drag to read a day or a category. */
@Composable
fun SpendCard(month: YearMonth, daily: LongArray, cats: List<Pair<String, Long>>, spent: Long, note: String?, onReport: () -> Unit) {
    val c = N.c
    var byCategory by rememberSaveable { mutableStateOf(false) }
    var picked by remember(month) { mutableIntStateOf(0) }
    var day by remember(month) { mutableStateOf<Int?>(null) }
    val slice = picked.coerceIn(0, (cats.size - 1).coerceAtLeast(0))
    val pie = byCategory && cats.isNotEmpty()
    val chart = remember(daily, cats, pie, slice, day, c) { if (pie) pieDots(cats, slice, c) else barDots(daily, day, c) }
    val current = day
    val value = if (pie) cats[slice].second else if (current != null) daily[current] else spent
    val label = if (pie) cats[slice].first else if (current != null) Fmt.epochDay(month.atDay(current + 1).toEpochDay()) else listOfNotNull("Spent", note).joinToString(" · ")
    val text = Fmt.whole(value)
    val number = remember(text, c) { digits(text, fitPitch(text, 5.4f, 190f), 0f, 2f, c.text) }

    NCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MorphDots(number, 190f, Modifier.weight(1f).aspectRatio(190f / 42), millis = 380, description = "$label ৳${Fmt.money(value)}")
            Spacer(Modifier.width(16.dp))
            Switch(pie) { byCategory = it }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption(label, Modifier.weight(1f), size = 12.sp)
            Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onReport).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Caption("Report ↗", color = c.text, size = 12.sp)
            }
        }
        val description = if (pie) "Spending by category" else "Daily spending. " + daily.withIndex().filter { it.value > 0 }.joinToString(". ") { (i, v) -> "Day ${i + 1}: ${Fmt.money(v)}" }
        MorphDots(chart, CHART_W, Modifier.fillMaxWidth().aspectRatio(CHART_W / CHART_H).pointerInput(pie, daily, cats) {
            fun read(x: Float, y: Float) {
                val unit = CHART_W / size.width
                if (pie) {
                    val dx = x * unit - CHART_W / 2
                    val dy = y * unit - CHART_H / 2
                    if (hypot(dx, dy) in 40f..140f) picked = sliceAt(cats.map { it.second }, ((atan2(dy, dx) / (2 * PI) + 1.25) % 1.0).toFloat())
                } else day = (x * unit / CHART_W * daily.size).toInt().coerceIn(daily.indices)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                if (slop != null) {
                    read(slop.position.x, slop.position.y)
                    horizontalDrag(slop.id) { read(it.position.x, it.position.y); it.consume() }
                    day = null
                } else if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) {
                    val before = day
                    read(down.position.x, down.position.y)
                    // A second tap on the same day goes back to the whole month.
                    if (!pie && before == day) day = null
                }
            }
        }, millis = if (day != null) 240 else 750, description = description)
        Spacer(Modifier.height(12.dp))
        cats.forEachIndexed { i, (name, v) ->
            val on = pie && i == slice
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(if (on) c.surface2 else c.surface)
                .selectable(on, role = Role.Tab) { picked = i; byCategory = true }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Body(name, Modifier.weight(1f), color = if (on) c.red else c.text, maxLines = 1)
                Body(Fmt.money(v), color = if (on) c.red else c.text, size = 14.sp)
            }
        }
    }
}

@Composable
private fun Switch(second: Boolean, onChange: (Boolean) -> Unit) {
    val c = N.c
    val x by animateDpAsState(if (second) 48.dp else 0.dp, spring(.68f, 420f), label = "chart switch")
    Box(Modifier.clip(CircleShape).background(c.surface2).padding(4.dp)) {
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x.roundToPx(), 0) }.size(48.dp, 44.dp).clip(CircleShape).background(c.text))
        Row {
            listOf("Days" to DotIcons.STATS, "Categories" to DotIcons.THEME).forEachIndexed { i, (name, icon) ->
                val on = (i == 1) == second
                Box(Modifier.size(48.dp, 44.dp).clip(CircleShape).semantics { contentDescription = name }.selectable(on, role = Role.Tab) { onChange(i == 1) },
                    contentAlignment = Alignment.Center) { DotIcon(icon, 17.dp, if (on) c.bg else c.dim) }
            }
        }
    }
}
