package app.dotledger.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.data.DueEntity
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The top card. Its five pages are five arrangements of the same dots. */
object HeroPage { const val BALANCE = 0; const val MONTH = 1; const val DAYS = 2; const val DUE = 3; const val PHONE = 4 }

private const val W = 358f
private const val H = 338f
private const val LAST = HeroPage.PHONE

/** Red, a little lighter than the brand red so that small dots stay clear on black. */
private val RED = Color(0xFFE5303A)
private val ON = Color.White
private val MID = Color(0xFF8B8A85)
private val LOW = Color(0xFF5E5D58)
private val OFF = Color(0xFF333333)

class HeroFace(val title: String, val right: String, val description: String, val dots: List<Dot>)

private fun number(text: String, max: Float, y: Float, color: Color, x: Float = 24f, width: Float = 310f) =
    digits(text, fitPitch(text, max, width), x, y, color)

/** Every dot is worth the same amount of taka, coloured by account. */
fun balanceFace(accounts: Map<Account, AccBal>, selected: Account?): HeroFace {
    val money = accounts.filterKeys { it != Account.PHONE }
    val known = money.filterValues { it.amount != null }
    val total = known.values.sumOf { it.amount!! }
    val unit = dotUnit(known.values.sumOf { maxOf(0L, it.amount!!) } / 100, 144)
    val owner = known.flatMap { (a, b) -> List((maxOf(0L, b.amount!!) / 100f / unit).roundToInt()) { a } }
    val colors = mapOf(Account.BKASH to RED, Account.EBL to ON, Account.DBBL to MID)
    val dots = List(144) { i ->
        val a = owner.getOrNull(i)
        val on = a != null && (selected == null || selected == a)
        val color = if (a == null || !on) OFF else if (selected != null) RED else colors[a] ?: LOW
        Dot(30f + i % 24 * 13f, 66f + i / 24 * 13f, if (a == null) 1.6f else if (on && selected != null) 5.2f else 4f, color)
    }
    val text = if (known.isEmpty()) "--" else (if (total < 0) "-" else "") + Fmt.whole(total)
    return HeroFace(
        "Balance" + if (known.size < money.size) " · ${known.size}/${money.size}" else "",
        "1 dot = ৳" + Fmt.whole(unit * 100),
        if (known.isEmpty()) "Balance unavailable" else "Balance ৳" + Fmt.money(total),
        dots + number(text, 9f, 232f, ON),
    )
}

/** Spent as a share of income, with both amounts underneath. */
fun monthFace(month: YearMonth, s: Summary): HeroFace {
    val share = if (s.income > 0) s.spent.toFloat() / s.income else 0f
    val dots = buildList {
        for ((radius, n) in listOf(98f to 54, 84f to 46)) repeat(n) { i ->
            val a = i / n.toFloat() * 2 * PI - PI / 2
            val lit = i / n.toFloat() < share
            add(Dot(179 + cos(a).toFloat() * radius, 158 + sin(a).toFloat() * radius, if (lit) 4.6f else 2f, if (lit) RED else OFF))
        }
        val text = if (s.income > 0) "${(share * 100).toInt().coerceAtMost(999)}%" else "--"
        val pitch = fitPitch(text, 7f, 130f)
        addAll(digits(text, pitch, 179 - dotWidth(text) * pitch / 2, 158 - 3.5f * pitch, ON))
        val spent = Fmt.whole(s.spent)
        val p = fitPitch(spent, 4f, 148f)
        addAll(number(Fmt.whole(s.income), 4f, 286f, ON, width = 148f))
        addAll(digits(spent, p, 334 - dotWidth(spent) * p, 286f, RED))
    }
    val name = month.month.getDisplayName(TextStyle.FULL, Locale.US)
    return HeroFace(name, "Spent of income", "$name. Money in ৳${Fmt.money(s.income)}, money out ৳${Fmt.money(s.spent)}", dots)
}

private fun dayRow(month: YearMonth): Float = if (month.atDay(1).dayOfWeek.value - 1 + month.lengthOfMonth() > 35) 29f else 34f

/** A calendar whose dots grow with the day's spending. */
fun daysFace(month: YearMonth, daily: LongArray, today: Int, picked: Int?): HeroFace {
    val shift = month.atDay(1).dayOfWeek.value - 1
    val max = daily.max().coerceAtLeast(1)
    val name = month.month.getDisplayName(TextStyle.FULL, Locale.US)
    val value = if (picked == null) daily.sum() else daily[picked]
    val dots = daily.mapIndexed { i, v ->
        val cell = i + shift
        val share = v.toFloat() / max
        val color = when { i == picked || i == today -> RED; i > today -> OFF; share > .65f -> ON; else -> MID }
        val r = if (i > today) 1.6f else if (v <= 0) (if (i == today) 3f else 2f) else 3f + sqrt(share) * (if (dayRow(month) < 30f) 10f else 13f)
        Dot(41f + cell % 7 * 46f, 76f + cell / 7 * dayRow(month), r, color, blink = i == today)
    }
    val title = if (picked == null) name else "${picked + 1} $name"
    return HeroFace(title, "Spent", "$title, spent ৳${Fmt.money(value)}", dots + number(Fmt.whole(value), 7f, 262f, ON))
}

/** The day under ([x], [y]) in [daysFace], or null. */
fun dayAt(month: YearMonth, x: Float, y: Float): Int? {
    val col = ((x - 41) / 46).roundToInt()
    val row = ((y - 76) / dayRow(month)).roundToInt()
    if (col !in 0..6 || row < 0) return null
    return (row * 7 + col - (month.atDay(1).dayOfWeek.value - 1)).takeIf { it in 0 until month.lengthOfMonth() }
}

/** Days until the next payment, above the coming two weeks. */
fun dueFace(dues: List<DueEntity>, today: Long): HeroFace {
    val next = dues.minByOrNull { it.nextDue }
        ?: return HeroFace("Nothing due", "", "Nothing due", number("--", 12f, 96f, MID) + List(14) { Dot(30f + it * 23, 276f, 3f, MID) })
    val days = next.nextDue - today
    val upcoming = dues.flatMap { d ->
        if (d.everyDays > 0) generateSequence(d.nextDue - today) { it + d.everyDays }.takeWhile { it < 14 }.toList() else listOf(d.nextDue - today)
    }.toSet()
    val text = (if (days < 0) -days else days).coerceAtMost(999).toString().padStart(2, '0')
    val right = when { days < -1 -> "days late"; days == -1L -> "day late"; days == 0L -> "due today"; days == 1L -> "day left"; else -> "days left" }
    val dots = number(text, 18f, 74f, if (days <= 0) RED else ON) + List(14) { i ->
        val due = i.toLong() in upcoming
        Dot(30f + i * 23, 276f, if (due) 8f else 3f, if (due) RED else MID, blink = due && i.toLong() == days && days <= HOT_DAYS)
    }
    return HeroFace(next.title, right, "${next.title}, ৳${Fmt.money(next.amount)}, ${Fmt.dueIn(next.nextDue).lowercase()}", dots)
}

/** Phone balance as signal strength: four bars at twice the low limit. */
fun phoneFace(bal: AccBal?, limit: Long, status: String?): HeroFace {
    val amount = bal?.amount
    val base = (if (limit > 0) limit else 2000L).toFloat()
    val bars = if (amount == null || amount <= 0) 0 else ceil(amount / base * 2).toInt().coerceIn(1, 6)
    val low = amount != null && limit > 0 && amount < limit
    val dots = buildList {
        repeat(6) { row ->
            val n = 9 + row * 5
            repeat(n) { i ->
                val a = PI * (1 + i / (n - 1.0))
                val lit = row < bars
                add(Dot(179 + cos(a).toFloat() * (28 + row * 24), 214 + sin(a).toFloat() * (28 + row * 24), if (lit) 4.2f else 2f,
                    if (!lit) OFF else if (low || row == bars - 1) RED else ON))
            }
        }
        addAll(number(if (amount == null) "--" else (if (amount < 0) "-" else "") + Fmt.whole(amount) + Fmt.frac(amount), 8f, 254f, ON))
    }
    val hint = status?.lowercase()?.replaceFirstChar { it.uppercase() } ?: if (bal?.estimated == true) "Estimated · tap to check" else "Tap to check"
    return HeroFace("Phone", hint, if (amount == null) "Phone balance unavailable" else "Phone balance ৳" + Fmt.money(amount), dots)
}

/** Room for a page with two amounts in the crores. */
const val HERO_DOTS = 800

/** Drawn dots, kept in arrays so that swiping allocates nothing per frame. */
private class Frame(val size: Int = HERO_DOTS) {
    val x = FloatArray(size)
    val y = FloatArray(size)
    val r = FloatArray(size)
    val color = LongArray(size)
    var count = 0
    fun copyFrom(o: Frame) {
        o.x.copyInto(x); o.y.copyInto(y); o.r.copyInto(r); o.color.copyInto(color); count = o.count
    }
}

@Stable
class HeroState(start: Int = 0) {
    var page by mutableIntStateOf(start)
        private set
    private var position by mutableFloatStateOf(start.toFloat())
    /** The page whose dots are mostly showing. */
    val shown by derivedStateOf { position.roundToInt().coerceIn(0, LAST) }

    private var faces by mutableStateOf<List<HeroFace>>(emptyList())
    private var blend by mutableFloatStateOf(1f)
    private var push by mutableFloatStateOf(0f)
    private var finger by mutableStateOf(Offset.Zero)
    private val last = Frame()
    private val before = Frame()
    private var moving: Job? = null
    private var pressing: Job? = null

    fun drag(to: Float) { moving?.cancel(); position = to.coerceIn(0f, LAST.toFloat()) }
    val at: Float get() = position

    suspend fun go(target: Int) {
        page = target.coerceIn(0, LAST)
        moving?.cancel()
        kotlinx.coroutines.coroutineScope {
            moving = launch { animate(position, page.toFloat(), animationSpec = tween(620, easing = FastOutSlowInEasing)) { v, _ -> position = v } }
        }
    }

    /** New figures: the dots on screen travel to their new places. */
    suspend fun show(new: List<HeroFace>) {
        val first = faces.isEmpty()
        before.copyFrom(last)
        faces = new
        if (first || last.count == 0) return
        blend = 0f
        try { animate(0f, 1f, animationSpec = tween(480, easing = LinearEasing)) { v, _ -> blend = v } } finally { blend = 1f }
    }

    fun touch(at: Offset) { finger = at }
    suspend fun press(on: Boolean) = kotlinx.coroutines.coroutineScope {
        pressing?.cancel()
        pressing = launch { animate(push, if (on && motionEnabled()) 1f else 0f, animationSpec = spring(.7f, 380f)) { v, _ -> push = v } }
    }

    fun DrawScope.drawHero(lit: Boolean, power: Float) {
        val pages = faces
        if (pages.isEmpty()) return
        val k = position.toInt().coerceIn(0, LAST)
        val f = position - k
        val a = pages[k].dots
        val b = pages[minOf(LAST, k + 1)].dots
        val s = size.width / W
        val still = f == 0f && blend >= 1f
        val n = minOf(last.size, maxOf(a.size, if (f > 0f) b.size else 0, if (blend < 1f) before.count else 0))
        for (i in 0 until n) {
            val p = a.getOrNull(i)
            val q = if (f > 0f) b.getOrNull(i) else p
            val order = queue(i, n)
            var x: Float; var y: Float; var r: Float; var color: Color
            if (p == null && q == null) {
                x = before.x[i]; y = before.y[i]; r = 0f; color = Color(before.color[i].toULong())
            } else if (f == 0f) {
                x = p!!.x; y = p.y; r = p.r; color = p.color
            } else {
                var t = (f * 1.6f - order * .6f).coerceIn(0f, 1f)
                t = t * t * (3 - 2 * t)
                val bow = sin(t * PI).toFloat() * if (i % 2 == 0) -16f else 16f
                val sx = p?.x ?: q!!.x; val sy = p?.y ?: (q!!.y + 30); val sr = p?.r ?: 0f
                val ex = q?.x ?: p!!.x; val ey = q?.y ?: (p!!.y - 30); val er = q?.r ?: 0f
                x = sx + (ex - sx) * t + bow
                y = sy + (ey - sy) * t + bow * .5f
                r = sr + (er - sr) * t
                color = if (t < .5f) (p ?: q!!).color else (q ?: p!!).color
            }
            if (blend < 1f) {
                val t = staggered(order, blend)
                val known = i < before.count
                x = (if (known) before.x[i] else x).let { it + (x - it) * t }
                y = (if (known) before.y[i] else y).let { it + (y - it) * t }
                r = (if (known) before.r[i] else 0f).let { it + (r - it) * t }
                if (known && t < .5f) color = Color(before.color[i].toULong())
            }
            last.x[i] = x; last.y[i] = y; last.r[i] = r; last.color[i] = color.value.toLong()
            if (still && !lit && p?.blink == true) r *= .3f
            if (push > .01f) {
                val dx = x - finger.x
                val dy = y - finger.y
                val d = hypot(dx, dy).coerceAtLeast(1f)
                val near = maxOf(0f, 1 - d / 85)
                x += dx / d * near * near * 46 * push
                y += dy / d * near * near * 46 * push
                r *= 1 + near * .5f * push
            }
            if (r > .15f && (power >= 1f || powered(order, power))) drawCircle(color, r * s, Offset(x * s, y * s))
        }
        last.count = n
    }

    companion object { val Saver = Saver<HeroState, Int>({ it.page }, { HeroState(it) }) }
}

private val PAGES = listOf("Balance" to DotIcons.DATA, "Month" to DotIcons.THEME, "Days" to DotIcons.STATS, "Due" to DotIcons.LOAN, "Phone" to DotIcons.PHONE)

@Composable
fun rememberHero(): HeroState = rememberSaveable(saver = HeroState.Saver) { HeroState() }

/** [onTap] gets the page and the touched point in design units. [alert] marks the Due icon. */
@Composable
fun Hero(state: HeroState, faces: List<HeroFace>, alert: Boolean, onTap: (Int, Offset) -> Unit) {
    val c = N.c
    val scope = rememberCoroutineScope()
    val lit = LocalBlink.current
    val power = LocalPower.current
    val tapped by rememberUpdatedState(onTap)
    LaunchedEffect(faces) { state.show(faces) }
    val face = faces[state.shown]
    androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(W / H).clip(RoundedCornerShape(36.dp)).background(c.ink)
                .semantics { contentDescription = face.description; onClick { tapped(state.shown, Offset(-1f, -1f)); true } }
                .pointerInput(state) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val unit = W / size.width
                        state.touch(down.position * unit)
                        scope.launch { state.press(true) }
                        val start = state.at
                        val origin = start.roundToInt()
                        var moved = 0f
                        val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over -> change.consume(); moved = over }
                        if (slop != null) {
                            horizontalDrag(slop.id) { change ->
                                moved = change.position.x - down.position.x
                                state.touch(change.position * unit)
                                state.drag(start - moved * unit / 260f)
                                change.consume()
                            }
                            val d = state.at - start
                            scope.launch { state.go(if (d > .15f) origin + 1 else if (d < -.15f) origin - 1 else origin) }
                        } else if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) {
                            tapped(state.shown, down.position * unit)
                        }
                        scope.launch { state.press(false) }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) { with(state) { drawHero(lit.value, power.value) } }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp)) {
                Caption(face.title, Modifier.weight(1f), color = c.inkDim)
                Spacer(Modifier.width(12.dp))
                Caption(face.right, color = c.inkDim)
            }
        }
        Row(horizontalArrangement = Arrangement.Center) {
            PAGES.forEachIndexed { i, (name, icon) ->
                Box(
                    Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "$name card" }
                        .selectable(i == state.page, role = Role.Tab) { scope.launch { state.go(i) } },
                    contentAlignment = Alignment.Center,
                ) {
                    DotIcon(icon, if (i == state.page) 18.dp else 14.dp, if (i == state.page) c.red else c.dim)
                    if (alert && i == HeroPage.DUE) Canvas(Modifier.offset(12.dp, (-12).dp).size(5.dp)) { if (lit.value) drawCircle(c.red) }
                }
            }
        }
    }
}

/** A payment this close is shown in red. */
const val HOT_DAYS = 3L
