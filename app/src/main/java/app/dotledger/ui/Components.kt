package app.dotledger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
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

val Mono = app.dotledger.ui.theme.NothingFonts.mono

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = N.c.dim, size: TextUnit = 11.sp) {
    Text(text,modifier,color=color,fontSize=size,fontFamily=app.dotledger.ui.theme.NothingFonts.body,
        letterSpacing=.3.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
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


fun Modifier.tap(onClick: () -> Unit): Modifier = clickable(onClick = onClick)

@Composable
fun NCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.clip(shape).background(N.c.surface).border(0.5.dp, N.c.line.copy(alpha=.45f), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = N.c
    Box(
        modifier.heightIn(min = 48.dp).clip(CircleShape)
            .background(if (selected) c.text else c.surface2)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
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
        filled && danger -> app.dotledger.ui.theme.NothingRed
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
        modifier.heightIn(min = 50.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(bg)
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
    val family = if (mono) Mono else app.dotledger.ui.theme.NothingFonts.body
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.semantics { contentDescription = placeholder }.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface2)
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
    Box(modifier.size(size).clip(CircleShape).background(app.dotledger.ui.theme.NothingRed))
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
    Canvas(modifier.fillMaxWidth().height(110.dp).semantics { contentDescription="Daily spending. "+values.mapIndexed { i,v->if(v>0) "Day ${i+1}: ${Fmt.money(v)}" else null }.filterNotNull().joinToString(". ") }) {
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
        RedDot(size = 6.dp)
        Spacer(Modifier.width(10.dp))
        Text(title.lowercase().replaceFirstChar{it.uppercase()},color=N.c.text,fontSize=24.sp,
            fontFamily=app.dotledger.ui.theme.NothingFonts.headline)
        Spacer(Modifier.weight(1f))
        if (right != null) Caption(right)
    }
}

@Composable
private fun ArrowBtn(symbol: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).alpha(if (enabled) 1f else 0.3f).clip(CircleShape).border(1.dp, N.c.line, CircleShape)
            .semantics { contentDescription = if (symbol == "‹") "Previous month" else "Next month" }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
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
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = if (paisa == null) "Balance unavailable" else prefix + Fmt.money(paisa) }, verticalAlignment = Alignment.Bottom) {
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
            Modifier.size(40.dp).clip(CircleShape).background(if (t.isOut()) c.redSoft else c.surface2),
            contentAlignment = Alignment.Center,
        ) {
            DotText(t.acc().short, pitch = 2.6.dp, color = if (t.isOut()) c.red else c.text)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Body(t.note?.takeIf { it.isNotBlank() } ?: t.counterparty ?: t.category, maxLines = 1)
            val whenStr = if (showDate) Fmt.shortDate(t.timestamp) + " " + Fmt.time(t.timestamp) else Fmt.time(t.timestamp)
            Caption("${t.category} · $whenStr", size = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(Fmt.signed(t),modifier=Modifier.widthIn(max=140.dp),fontSize=15.sp,style=Tabular,
                color=if(!t.counted())c.dim else if(t.isOut())c.red else c.text,maxLines=1)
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
        Column(Modifier.fillMaxWidth().padding(vertical=22.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            DotIcon(DotIcons.PLUS,20.dp,N.c.dim)
            Spacer(Modifier.height(12.dp))
            Caption(text,size=12.sp,maxLines=2)
        }
    }
}

/** Section heading in the system font, with an optional action on the right. */
@Composable
fun SectionTitle(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Body(text,size=19.sp,weight=FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        if (action != null && onAction != null) Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onAction).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Caption(action, color = N.c.text, size = 13.sp)
        }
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

/** Matrix integer with quieter NType decimals, matching Nothing's numeric hierarchy. */
@Composable
fun MoneyAmount(paisa: Long?, modifier: Modifier = Modifier, size: TextUnit = 28.sp, color: Color = N.c.text, symbol: Boolean = true) {
    Row(modifier.semantics(mergeDescendants=true) { contentDescription=paisa?.let{(if(symbol) "৳" else "")+Fmt.money(it)} ?: "Balance unavailable" },
        verticalAlignment=Alignment.Bottom) {
        if(symbol && paisa!=null) {
            Text("৳",color=color,fontSize=(size.value*.6f).sp,fontFamily=app.dotledger.ui.theme.NothingFonts.body)
            Spacer(Modifier.width(5.dp))
        }
        DotText(paisa?.let{(if(it<0) "-" else "")+Fmt.whole(it)} ?: "--",Modifier.weight(1f,fill=false),pitch=(size.value/7f).dp,color=color)
        if(paisa!=null) Text(Fmt.frac(paisa),Modifier.padding(start=4.dp,bottom=2.dp),
            color=color.copy(alpha=.6f),fontSize=(size.value*.4f).coerceAtLeast(10f).sp,
            fontFamily=app.dotledger.ui.theme.NothingFonts.body,style=Tabular)
    }
}
