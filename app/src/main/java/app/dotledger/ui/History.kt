package app.dotledger.ui

import java.time.Instant
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.data.BalanceEntity
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Last 12 months as paired dot columns: money in (ink) and money out (red).
 * Tap a month to open it below.
 */
@Composable
fun MonthsCard(txns: List<TxnEntity>, selected: YearMonth, onSelect: (YearMonth) -> Unit) {
    val c = N.c
    val now = YearMonth.now()
    val months = remember(now) { (11 downTo 0).map { now.minusMonths(it.toLong()) } }
    val sums = remember(txns) {
        val byMonth = txns.filter { it.counted() }.groupBy { it.month() }
        months.map { m -> summarize(byMonth[m].orEmpty()) }
    }
    val year = remember(txns) { summarize(txns.filter { it.month().year == now.year }) }
    val inColor = c.text
    val outColor = c.red
    val off = c.faint
    val sel = months.indexOf(selected)

    NCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DotIcon(DotIcons.STATS, 14.dp, c.red)
            Spacer(Modifier.weight(1f))
            DotIcon(DotIcons.IN, 10.dp, inColor); Spacer(Modifier.width(6.dp)); Label("IN", size = 9.sp)
            Spacer(Modifier.width(14.dp))
            DotIcon(DotIcons.OUT, 10.dp, outColor); Spacer(Modifier.width(6.dp)); Label("OUT", size = 9.sp)
        }
        Spacer(Modifier.height(18.dp))
        val rows = 12
        Canvas(
            Modifier.fillMaxWidth().height(140.dp).pointerInput(months) {
                detectTapGestures { p ->
                    val i = (p.x / (size.width / months.size)).toInt().coerceIn(0, months.lastIndex)
                    onSelect(months[i])
                }
            },
        ) {
            val slot = size.width / months.size
            val col = slot / 3f
            val rowStep = size.height / rows
            val r = minOf(col, rowStep) * 0.36f
            val max = sums.maxOf { maxOf(it.income, it.spent) }.coerceAtLeast(1L)
            fun lit(v: Long) = if (v > 0) maxOf(1, (v.toDouble() / max * rows).roundToInt()) else 0
            sums.forEachIndexed { i, s ->
                val x0 = slot * i + col * 0.5f
                val dimmed = sel >= 0 && i != sel
                for ((k, pair) in listOf(s.income to inColor, s.spent to outColor).withIndex()) {
                    val n = lit(pair.first)
                    val x = x0 + col * (k + 0.5f)
                    for (j in 0 until rows) {
                        val on = j < n
                        val color = if (on) pair.second.copy(alpha = if (dimmed) 0.35f else 1f) else off
                        drawCircle(color, r, Offset(x, size.height - rowStep * j - rowStep / 2))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            months.forEachIndexed { i, m ->
                Label(m.month.name.take(1), Modifier.weight(1f), color = if (i == sel) c.red else c.dim, size = 9.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Hairline(Modifier)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("${now.year}", color = c.text)
            Spacer(Modifier.weight(1f))
            DotIcon(DotIcons.IN, 10.dp, inColor); Spacer(Modifier.width(6.dp)); Label(Fmt.whole(year.income), color = c.text)
            Spacer(Modifier.width(14.dp))
            DotIcon(DotIcons.OUT, 10.dp, outColor); Spacer(Modifier.width(6.dp)); Label(Fmt.whole(year.spent), color = c.red)
        }
        Spacer(Modifier.height(8.dp))
        Row {
            Label("SAVED")
            Spacer(Modifier.weight(1f))
            val net = year.income - year.spent
            Label((if (net < 0) "−" else "+") + Fmt.whole(net), color = if (net < 0) c.red else c.text)
        }
    }
}

/**
 * Total balance (bKash + EBL + DBBL) over the last 90 days, rebuilt from every recorded
 * balance: each day carries each account's latest known balance forward.
 */
@Composable
fun BalanceTrendCard(all: List<BalanceEntity>) {
    val c = N.c
    val points = remember(all) {
        val zone = ZoneId.systemDefault()
        val accounts = setOf(Account.BKASH.name, Account.EBL.name, Account.DBBL.name)
        val rows = all.filter { it.account in accounts }.sortedBy { it.timestamp }
        if (rows.isEmpty()) return@remember emptyList<Long>()
        val today = LocalDate.now()
        val start = today.minusDays(89)
        val latest = HashMap<String, Long>()
        var idx = 0
        // seed with balances before the window
        while (idx < rows.size && Instant.ofEpochMilli(rows[idx].timestamp).atZone(zone).toLocalDate() < start) {
            latest[rows[idx].account] = rows[idx].amount; idx++
        }
        (0 until 90).map { d ->
            val day = start.plusDays(d.toLong())
            while (idx < rows.size && !Instant.ofEpochMilli(rows[idx].timestamp).atZone(zone).toLocalDate().isAfter(day)) {
                latest[rows[idx].account] = rows[idx].amount; idx++
            }
            latest.values.sum()
        }
    }
    if (points.isEmpty()) return
    val line = c.text
    val red = c.red
    val off = c.faint
    NCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DotIcon(DotIcons.HOME, 14.dp, c.red)
            Spacer(Modifier.weight(1f))
            Label("90D", size = 9.sp)
        }
        Spacer(Modifier.height(18.dp))
        val cols = 45
        val rows = 10
        Canvas(Modifier.fillMaxWidth().height(100.dp)) {
            val step = size.width / cols
            val rowStep = size.height / rows
            val r = minOf(step, rowStep) * 0.34f
            // two days per column
            val vals = (0 until cols).map { points[minOf(points.lastIndex, it * 2 + 1)] }
            val lo = vals.min()
            val hi = vals.max()
            val span = (hi - lo).coerceAtLeast(1L)
            vals.forEachIndexed { i, v ->
                val level = ((v - lo).toDouble() / span * (rows - 1)).roundToInt()
                for (j in 0 until rows) {
                    val color = when {
                        j == level -> if (i == cols - 1) red else line
                        j < level -> off
                        else -> null
                    }
                    if (color != null) drawCircle(color, r, Offset(step * i + step / 2, size.height - rowStep * j - rowStep / 2))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Label(Fmt.whole(points.first()))
            Spacer(Modifier.weight(1f))
            Label(Fmt.whole(points.last()), color = c.text)
        }
    }
}
