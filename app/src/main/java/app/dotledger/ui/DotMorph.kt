package app.dotledger.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** One dot, in design units that the canvas scales to its real width. */
@Immutable
class Dot(
    val x: Float, val y: Float, val r: Float, val color: Color,
    val ring: Boolean = false,
    /** Follows the shared blink clock: hard on/off, never a fade. */
    val blink: Boolean = false,
)

/** Radius of a dot as a share of the gap to the next one. Amounts use only these three sizes, so rows stay even. */
object DotSize {
    const val NONE = .05f
    const val NORMAL = .14f
    const val HIGH = .21f
}

/** Whether [amount] stands out: over twice the average of the [amounts] that aren't zero. */
fun isHigh(amount: Long, amounts: List<Long>): Boolean {
    val some = amounts.filter { it > 0 }
    return some.isNotEmpty() && amount > 2 * some.average()
}

/** Dots per character. Equal slots mean a digit that doesn't change doesn't move. */
private const val DIGIT_DOTS = 20

fun dotWidth(text: String): Int = DotFont.cols(text)

/** [text] as dots with its top-left corner at ([x], [y]). */
fun digits(text: String, pitch: Float, x: Float, y: Float, color: Color): List<Dot> = buildList {
    var left = x
    for (ch in text) {
        val glyph = DotFont.glyph(ch)
        val on = buildList { glyph.forEachIndexed { row, line -> line.forEachIndexed { col, v -> if (v == '#') add(col to row) } } }
        if (on.isNotEmpty()) repeat(DIGIT_DOTS) { i ->
            val (col, row) = on[i % on.size]
            add(Dot(left + col * pitch + pitch / 2, y + row * pitch + pitch / 2, pitch * .38f, color))
        }
        left += (glyph[0].length + 1) * pitch
    }
}

/** The largest pitch up to [max] at which [text] fits in [width]. */
fun fitPitch(text: String, max: Float, width: Float): Float = minOf(max, width / dotWidth(text).coerceAtLeast(1))

/** Each dot flickers once, then stays on. [order] is its place in the queue and [u] the progress, both 0..1. */
fun powered(order: Float, u: Float): Boolean {
    val v = u - order * .7f
    return v > .22f || (v > 0f && v < .08f)
}

/** Spreads neighbouring dots across the queue, so shapes don't fill in from one side. */
fun queue(i: Int, n: Int): Float = if (n == 0) 0f else (i * 37 % n) / n.toFloat()

/** Progress of dot [order] in a morph at [u]: staggered, easing out. */
fun staggered(order: Float, u: Float): Float = 1f - (1f - (u * 1.5f - order * .5f).coerceIn(0f, 1f)).pow(3)

/** The shared blink clock and the power-on progress of the current screen. */
val LocalBlink = staticCompositionLocalOf<State<Boolean>> { mutableStateOf(true) }
val LocalPower = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(1f) }

/** False when the phone is set to remove animations. */
fun motionEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled()

/** One slow clock for every blinking dot (0.6 s on, 0.6 s off). It stops while the app is in the background. */
@Composable
fun BlinkClock(content: @Composable () -> Unit) {
    val lit = remember { mutableStateOf(true) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(600)
                lit.value = !lit.value || !motionEnabled()
            }
        }
    }
    CompositionLocalProvider(LocalBlink provides lit, content = content)
}

/** Dots inside [content] flicker on when the screen opens, like a display powering up. */
@Composable
fun PowerOn(content: @Composable () -> Unit) {
    val power = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { animate(0f, 1f, animationSpec = tween(750, easing = LinearEasing)) { v, _ -> power.floatValue = v } }
    CompositionLocalProvider(LocalPower provides power, content = content)
}

/** Moves one set of dots into another: extra dots split off existing ones, missing ones merge back. */
@Stable
class MorphState(initial: List<Dot>) {
    private var from = initial
    private var to = initial
    private var progress by mutableFloatStateOf(1f)
    private var blinks by mutableStateOf(initial.any { it.blink })

    // The dot being drawn. Fields rather than objects, so a frame allocates nothing.
    private var x = 0f
    private var y = 0f
    private var r = 0f
    private var color = Color.Unspecified
    private var ring = false

    private fun at(i: Int, n: Int) {
        val s = from.getOrNull(i)
        val e = to.getOrNull(i)
        val sp = s ?: from.takeIf { it.isNotEmpty() }?.let { it[i % it.size] } ?: e!!
        val ep = e ?: to.takeIf { it.isNotEmpty() }?.let { it[i % it.size] } ?: s!!
        val t = if (progress >= 1f) 1f else staggered(queue(i, n), progress)
        val dx = ep.x - sp.x
        val dy = ep.y - sp.y
        val bow = if (t <= 0f || t >= 1f) 0f else sin(t * PI).toFloat() * minOf(14f, hypot(dx, dy) * .12f) * (if (i % 2 == 0) -1 else 1)
        val sr = s?.r ?: 0f
        x = sp.x + dx * t + bow
        y = sp.y + dy * t - bow
        r = sr + ((e?.r ?: 0f) - sr) * t
        val look = if (t < .5f) sp else ep
        color = look.color
        ring = look.ring
    }

    private fun current(): List<Dot> {
        if (progress >= 1f) return to
        val n = maxOf(from.size, to.size)
        return List(n) { at(it, n); Dot(x, y, r, color, ring) }
    }

    suspend fun morph(target: List<Dot>, millis: Int = 560) {
        if (target === to && progress >= 1f) return
        from = current()
        to = target
        progress = 0f
        blinks = target.any { it.blink }
        animate(0f, 1f, animationSpec = tween(millis, easing = LinearEasing)) { v, _ -> progress = v }
        progress = 1f
    }

    fun snap(target: List<Dot>) {
        from = target
        to = target
        // A new value redraws even when the previous morph had already finished.
        progress = if (progress == 1f) 1.001f else 1f
        blinks = target.any { it.blink }
    }

    fun DrawScope.drawDots(scale: Float, lit: State<Boolean>, power: State<Float>) {
        val moving = progress < 1f
        val n = if (moving) maxOf(from.size, to.size) else to.size
        val u = power.value
        val dimmed = blinks && !moving && !lit.value
        for (i in 0 until n) {
            if (u < 1f && !powered(queue(i, n), u)) continue
            at(i, n)
            val radius = (if (dimmed && to[i].blink) r * .3f else r) * scale
            if (radius < .15f) continue
            if (ring) drawCircle(color, (radius - scale).coerceAtLeast(0f), Offset(x * scale, y * scale), style = Stroke(2 * scale))
            else drawCircle(color, radius, Offset(x * scale, y * scale))
        }
    }
}

/** Draws [state] on a canvas [width] design units wide. */
@Composable
fun DotCanvas(state: MorphState, width: Float, modifier: Modifier, description: String? = null) {
    val lit = LocalBlink.current
    val power = LocalPower.current
    Canvas(modifier.then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)) {
        with(state) { drawDots(size.width / width, lit, power) }
    }
}

/** Dots that morph whenever [dots] changes; pass a remembered list. */
@Composable
fun MorphDots(dots: List<Dot>, width: Float, modifier: Modifier, millis: Int = 560, description: String? = null) {
    val state = remember { MorphState(dots) }
    LaunchedEffect(dots) { state.morph(dots, millis) }
    DotCanvas(state, width, modifier, description)
}

/** A 7x7 icon as dots, for icons that change shape. */
fun iconDots(icon: Array<String>, size: Float, color: Color): List<Dot> = buildList {
    val p = size / 7
    icon.forEachIndexed { y, line -> line.forEachIndexed { x, v -> if (v == '#') add(Dot(x * p + p / 2, y * p + p / 2, p * .37f, color)) } }
}

/** A round amount per dot (10, 20, 50, 100…) so that [total] taka needs at most [dots]. */
fun dotUnit(total: Long, dots: Int): Long {
    var unit = 10L
    var step = 0
    while (abs(total) > unit * dots) { unit = if (step % 3 == 1) unit / 2 * 5 else unit * 2; step++ }
    return unit
}
