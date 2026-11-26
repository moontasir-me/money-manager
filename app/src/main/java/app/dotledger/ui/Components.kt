package app.dotledger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.data.TxnEntity
import app.dotledger.ui.theme.N
import java.time.YearMonth
import kotlin.math.roundToInt

val Mono = FontFamily.Monospace

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = N.c.dim, size: TextUnit = 11.sp) {
    Text(
        text.uppercase(), modifier, color = color, fontFamily = Mono, fontSize = size,
        letterSpacing = 1.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Body(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = N.c.text,
    size: TextUnit = 15.sp,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text, modifier, color = color, fontSize = size, fontWeight = weight, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, lineHeight = size * 1.35f,
    )
}

/** Secondary text in the system font, sentence case — the default for anything that isn't a number. */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier, color: Color = N.c.dim, size: TextUnit = 13.sp, maxLines: Int = 1) {
    Text(text, modifier, color = color, fontSize = size, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Tabular figures so amounts line up in lists. */
val Tabular = TextStyle(fontFeatureSettings = "tnum")


fun Modifier.tap(onClick: () -> Unit): Modifier = composed {
    clickable(remember { MutableInteractionSource() }, null, onClick = onClick)
}

fun Modifier.dotGrid(color: Color, spacing: Dp = 14.dp, radius: Dp = 1.dp): Modifier = drawBehind {
    val s = spacing.toPx()
    val r = radius.toPx()
    var y = s / 2
    while (y < size.height) {
        var x = s / 2
        while (x < size.width) {
            drawCircle(color, r, Offset(x, y)); x += s
        }
        y += s
    }
}

@Composable
fun NCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.clip(shape).background(N.c.surface)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = N.c
    Box(
        modifier.clip(CircleShape)
            .background(if (selected) c.text else c.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) c.bg else c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun NButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    val c = N.c
    // Monochrome pills, like Nothing OS; red is reserved for destructive actions.
    val bg = when {
        filled && danger -> c.red
        filled -> c.text
        else -> c.surface2
    }
    val fg = when {
        filled && danger -> Color.White
        filled -> c.bg
        danger -> c.red
        else -> c.text
    }
    Box(
        modifier.alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun NField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    singleLine: Boolean = true,
    mono: Boolean = false,
    size: TextUnit = 15.sp,
) {
    val c = N.c
    val family = if (mono) Mono else FontFamily.Default
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface2)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        singleLine = singleLine,
        keyboardOptions = keyboard,
        cursorBrush = SolidColor(c.red),
        textStyle = TextStyle(color = c.text, fontSize = size, fontFamily = family),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, color = c.dim, fontSize = size, fontFamily = family)
                inner()
            }
        },
    )
}

@Composable
fun RedDot(modifier: Modifier = Modifier, size: Dp = 6.dp) {
    Box(modifier.size(size).clip(CircleShape).background(N.c.red))
}

@Composable
fun DotBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    dots: Int = 28,
    color: Color = N.c.red,
    dot: Dp = 6.dp,
    off: Color = N.c.faint,
) {
    val f = fraction.coerceIn(0f, 1f)
    val lit = if (f > 0f) maxOf(1, (f * dots).roundToInt()) else 0
    Canvas(modifier.fillMaxWidth().height(dot)) {
        val step = size.width / dots
        val r = minOf(step, size.height) * 0.4f
        for (i in 0 until dots) drawCircle(if (i < lit) color else off, r, Offset(step * i + step / 2, size.height / 2))
    }
}

/** Glyph-matrix style column chart: one column of dots per day. */
@Composable
fun DotChart(values: LongArray, highlight: Int, modifier: Modifier = Modifier, rows: Int = 10) {
    val on = N.c.red
    val red = N.c.text
    val off = N.c.faint
    Canvas(modifier.fillMaxWidth().height(110.dp)) {
        if (values.isEmpty()) return@Canvas
        val step = size.width / values.size
        val rowStep = size.height / rows
        val r = minOf(step, rowStep) * 0.36f
        val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1L
        for (i in values.indices) {
            val lit = if (values[i] > 0) maxOf(1, ((values[i].toDouble() / max) * rows).roundToInt()) else 0
            for (j in 0 until rows) {
                val color = if (j < lit) (if (i == highlight) red else on) else off
                drawCircle(color, r, Offset(step * i + step / 2, size.height - rowStep * j - rowStep / 2))
            }
        }
    }
}

@Composable
fun Header(title: String, right: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RedDot(size = 10.dp)
        Spacer(Modifier.width(12.dp))
        DotText(title, pitch = 3.6.dp)
        Spacer(Modifier.weight(1f))
        if (right != null) Caption(right)
    }
}

@Composable
private fun ArrowBtn(symbol: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).alpha(if (enabled) 1f else 0.3f).clip(CircleShape).border(1.dp, N.c.line, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(symbol, color = N.c.text, fontSize = 18.sp, fontFamily = Mono) }
}

@Composable
fun MonthSwitcher(month: YearMonth, onChange: (YearMonth) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ArrowBtn("‹") { onChange(month.minusMonths(1)) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Label(Fmt.monthLabel(month), color = N.c.text, size = 13.sp)
        }
        ArrowBtn("›", enabled = month < YearMonth.now()) { onChange(month.plusMonths(1)) }
    }
}

/** Integer part in dots, decimals in small mono – reads instantly, keeps paisa visible. */
@Composable
fun AmountDots(
    paisa: Long?,
    pitch: Dp,
    modifier: Modifier = Modifier,
    prefix: String = "৳",
    color: Color = N.c.text,
    fracColor: Color = N.c.dim,
    prefixColor: Color = N.c.dim,
) {
    val c = N.c
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        if (prefix.isNotEmpty()) {
            Text(prefix, color = prefixColor, fontSize = (pitch.value * 3.4f).sp, modifier = Modifier.padding(end = 6.dp))
        }
        if (paisa == null) {
            DotText("--", pitch = pitch, color = fracColor)
        } else {
            DotText((if (paisa < 0) "-" else "") + Fmt.whole(paisa), pitch = pitch, color = color, modifier = Modifier.weight(1f, fill = false))
            Text(Fmt.frac(paisa), color = fracColor, fontFamily = Mono, fontSize = (pitch.value * 2.6f).coerceAtLeast(10f).sp,
                modifier = Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
fun TxnRow(t: TxnEntity, onClick: () -> Unit, showDate: Boolean = false) {
    val c = N.c
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (t.isOut()) c.surface2 else c.redSoft),
            contentAlignment = Alignment.Center,
        ) {
            DotText(t.acc().short, pitch = 2.6.dp, color = if (t.isOut()) c.text else c.red)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Body(t.counterparty ?: t.category, maxLines = 1)
            val whenStr = if (showDate) Fmt.shortDate(t.timestamp) + " " + Fmt.time(t.timestamp) else Fmt.time(t.timestamp)
            Caption("${t.category} · $whenStr", size = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                Fmt.signed(t),
                color = when { !t.counted() -> c.dim; t.isOut() -> c.text; else -> c.red },
                fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, style = Tabular,
            )
            if (t.fee > 0) Caption("Fee " + Fmt.money(t.fee), size = 11.sp)
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(N.c.line))
}

@Composable
fun Empty(text: String) {
    NCard(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
            Caption(text)
        }
    }
}

/** Section heading in the system font, with an optional action on the right. */
@Composable
fun SectionTitle(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = N.c.text, fontSize = 19.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        if (action != null && onAction != null) Caption(action, Modifier.tap(onAction), color = N.c.text, size = 14.sp)
    }
}

/**
 * Glyph-style dot ring used as a decoration on the hero widget. A few dots are lit red; the
 * share that is lit follows [fraction] (spent ÷ income) so it also carries information.
 */
@Composable
fun DotRing(fraction: Float, modifier: Modifier = Modifier, rings: Int = 5) {
    val c = N.c
    val lit = c.red
    val dim = c.onInk.copy(alpha = 0.22f)
    val f = fraction.coerceIn(0f, 1f)
    Canvas(modifier) {
        val cx = size.width / 2
        val cy = size.height / 2
        val maxR = minOf(cx, cy)
        // rings start one step out, leaving an empty centre for the % label
        val step = maxR / (rings + 1.5f)
        val dotR = step * 0.15f
        for (ring in 1..rings) {
            val r = step * (ring + 1)
            val n = (2 * Math.PI * r / (step * 0.62f)).toInt().coerceAtLeast(6)
            for (i in 0 until n) {
                val a = -Math.PI / 2 + 2 * Math.PI * i / n
                // Only the outer ring carries meaning: a red arc for spent ÷ income.
                val red = ring == rings && i < (f * n).toInt()
                drawCircle(
                    if (red) lit else dim, if (red) dotR * 1.25f else dotR,
                    Offset(cx + (r * Math.cos(a)).toFloat(), cy + (r * Math.sin(a)).toFloat()),
                )
            }
        }
    }
}

/** Card heading in the system font. */
@Composable
fun CardTitle(text: String, color: Color = N.c.text) {
    Text(text.lowercase().replaceFirstChar { it.uppercase() }, color = color, fontSize = 16.sp, fontWeight = FontWeight.Medium)
}

/** Single Glyph-style ring of dots on a light surface: the red arc is [fraction] (spent ÷ income). */
@Composable
fun SpendRing(fraction: Float, modifier: Modifier = Modifier, dots: Int = 44) {
    val lit = N.c.red
    val off = N.c.line
    val f = fraction.coerceIn(0f, 1f)
    Canvas(modifier) {
        val r = minOf(size.width, size.height) / 2f * 0.9f
        val dot = r * 0.055f
        val on = (f * dots).roundToInt()
        for (i in 0 until dots) {
            val a = -Math.PI / 2 + 2 * Math.PI * i / dots
            drawCircle(
                if (i < on) lit else off,
                if (i < on) dot * 1.25f else dot,
                Offset(center.x + (r * Math.cos(a)).toFloat(), center.y + (r * Math.sin(a)).toFloat()),
            )
        }
    }
}
