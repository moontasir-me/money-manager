package app.dotledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.data.MonthReports
import app.dotledger.data.Slice
import app.dotledger.ui.theme.N
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Full-screen monthly summary: dot pie of spending by category, then the month's key numbers. */
@Composable
fun MonthDetailScreen(vm: MainVm, month: YearMonth, onClose: () -> Unit) {
    val txns by vm.txns.collectAsStateWithLifecycle()
    val statements by vm.statements.collectAsStateWithLifecycle()
    val name by vm.prefs.userName.collectAsStateWithLifecycle()
    val report = rememberCalculated(txns, month) { MonthReports.build(txns, month) } ?: return
    val colors = sliceColors(report.slices.size)
    val c = N.c
    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(
            Modifier.statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(c.surface).tap(onClose),
                        contentAlignment = Alignment.Center,
                    ) { DotIcon(DotIcons.ARROW, 14.dp, c.text, Modifier.rotate(180f)) }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        DotText(month.month.getDisplayName(TextStyle.SHORT, Locale.US).uppercase(), pitch = 3.2.dp)
                        Spacer(Modifier.height(4.dp))
                        Caption("${month.year} · ${name.ifBlank { "Your" }}${if (name.isBlank()) "" else "'s"} month")
                    }
                }
            }

            // ---------- pie ----------
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.surface).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (report.spent <= 0) {
                        Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                            Caption("No spending recorded this month", size = 15.sp)
                        }
                    } else {
                        Box(Modifier.fillMaxWidth(0.82f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                            DotPie(report.slices, colors, Modifier.fillMaxSize())
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Caption("Spent", size = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                DotText(Fmt.whole(report.spent), pitch = 3.dp)
                                report.change?.let {
                                    Spacer(Modifier.height(8.dp))
                                    Caption(
                                        (if (it >= 0) "+$it%" else "$it%") + " vs " +
                                            month.minusMonths(1).month.getDisplayName(TextStyle.SHORT, Locale.US),
                                        color = if (it > 0) c.red else c.dim, size = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ---------- categories ----------
            if (report.slices.isNotEmpty()) {
                item { SectionTitle("Categories") }
                item {
                    NCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                        report.slices.forEachIndexed { i, s ->
                            SliceRow(s, colors[i], report.spent)
                            if (i < report.slices.lastIndex) Hairline()
                        }
                    }
                }
            }

            // ---------- numbers ----------
            item { SectionTitle("The month") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile("In", Fmt.whole(report.income), Modifier.weight(1f))
                    Tile(if (report.net >= 0) "Saved" else "Over", Fmt.whole(kotlin.math.abs(report.net)), Modifier.weight(1f), red = report.net < 0)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile("Per day", Fmt.whole(report.dailyAverage), Modifier.weight(1f))
                    Tile("Entries", "${report.entries}", Modifier.weight(1f))
                }
            }
            if (report.dps > 0 || report.loanRepaid > 0 || report.fees > 0) item {
                NCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (report.dps > 0) KeyValue("DPS saved", Fmt.money(report.dps))
                        if (report.loanRepaid > 0) KeyValue("Loan repaid", Fmt.money(report.loanRepaid))
                        if (report.fees > 0) KeyValue("Fees", Fmt.money(report.fees))
                    }
                }
            }
            report.biggest?.let { b ->
                item {
                    NCard(Modifier.fillMaxWidth()) {
                        Caption("Biggest expense", size = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Body(b.counterparty ?: b.category, maxLines = 1)
                                Caption("${b.category} · ${Fmt.shortDate(b.timestamp)}", size = 12.sp)
                            }
                            Text(Fmt.money(b.amount + b.fee), color = c.red, fontSize = 17.sp, fontWeight = FontWeight.Medium, style = Tabular)
                        }
                    }
                }
            }
            if (report.byAccount.isNotEmpty()) {
                item { SectionTitle("By account") }
                item {
                    NCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            report.byAccount.forEach { (acc, amount) ->
                                Column {
                                    KeyValue(acc, Fmt.money(amount))
                                    Spacer(Modifier.height(8.dp))
                                    DotBar(amount.toFloat() / report.spent.coerceAtLeast(1), dots = 30, dot = 5.dp, color = c.text)
                                }
                            }
                        }
                    }
                }
            }

            // ---------- statement status ----------
            item { SectionTitle("Statements") }
            item {
                NCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        listOf("BKASH" to "bKash", "EBL" to "EBL", "DBBL" to "DBBL").forEach { (key, label) ->
                            val s = statements.firstOrNull { it.account == key && it.month == month.toString() }
                            KeyValue(
                                label,
                                when {
                                    s == null -> "Not uploaded"
                                    s.missing == 0 -> "Checked · ${s.rows} rows"
                                    else -> "${s.missing} to review"
                                },
                                valueColor = if (s != null && s.missing > 0) c.red else if (s == null) c.dim else c.text,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Largest category in red, the rest in descending monochrome shades. */
@Composable
private fun sliceColors(n: Int): List<Color> {
    val c = N.c
    return List(n) { i ->
        when (i) {
            0 -> c.red
            else -> c.text.copy(alpha = (0.9f - (i - 1) * 0.14f).coerceAtLeast(0.18f))
        }
    }
}

/**
 * Nothing-style pie: a disc of dots where each dot takes the colour of the slice its angle falls
 * in, with a hole in the middle for the total. Fills clockwise when it appears.
 */
@Composable
private fun DotPie(slices: List<Slice>, colors: List<Color>, modifier: Modifier) {
    val total = slices.sumOf { it.amount }.toFloat().coerceAtLeast(1f)
    val ends = remember(slices) {
        var acc = 0f
        slices.map { acc += it.amount / total; acc }
    }
    val reveal = remember(slices) { Animatable(0f) }
    LaunchedEffect(slices) { reveal.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val empty = N.c.faint

    Canvas(modifier.semantics { contentDescription="Spending by category. "+slices.joinToString(". "){"${it.category}: ${Fmt.money(it.amount)}"} }) {
        val grid = 23
        val step = size.minDimension / grid
        val outer = size.minDimension / 2f
        val inner = outer * 0.52f
        val r = step * 0.36f
        for (gy in 0 until grid) for (gx in 0 until grid) {
            val x = step * gx + step / 2
            val y = step * gy + step / 2
            val dx = x - center.x
            val dy = y - center.y
            val d = hypot(dx, dy)
            if (d > outer - step * 0.2f || d < inner) continue
            // 0 at 12 o'clock, growing clockwise
            var frac = (atan2(dx, -dy) / (2 * Math.PI)).toFloat()
            if (frac < 0) frac += 1f
            val color = if (frac > reveal.value) empty
            else colors.getOrElse(ends.indexOfFirst { frac <= it }.coerceAtLeast(0)) { empty }
            drawCircle(color, r, Offset(x, y))
        }
    }
}

@Composable
private fun SliceRow(s: Slice, color: Color, total: Long) {
    val pct = (s.amount * 100f / total.coerceAtLeast(1)).roundToInt()
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Body(s.category, maxLines = 1)
            Caption("${s.count} ${if (s.count == 1) "entry" else "entries"}", size = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Fmt.money(s.amount), color = N.c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, style = Tabular)
            Caption("$pct%", size = 12.sp)
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier, red: Boolean = false) {
    Column(modifier.clip(RoundedCornerShape(28.dp)).background(N.c.surface).padding(20.dp)) {
        Caption(label, size = 13.sp)
        Spacer(Modifier.height(14.dp))
        DotText(value, pitch = 3.2.dp, color = if (red) N.c.red else N.c.text)
    }
}

@Composable
private fun KeyValue(key: String, value: String, valueColor: Color = N.c.text) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = N.c.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(value, color = valueColor, fontSize = 15.sp, style = Tabular)
    }
}
