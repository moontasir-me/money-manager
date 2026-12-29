package app.dotledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.data.Accounting
import app.dotledger.data.BalanceEntity
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import app.dotledger.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

private const val GRID = 358f
private const val TILE = 173f
private const val STEP = 185f
private const val RIM = 44
const val HISTORY_DAYS = 30

/** Tiles alternate circle and square, like Nothing's quick settings. */
private fun round(i: Int) = i % 4 == 0 || i % 4 == 3

private fun rim(circle: Boolean): List<Pair<Float, Float>> = List(RIM) { j ->
    if (circle) {
        val a = j / RIM.toFloat() * 2 * PI - PI / 2
        TILE / 2 + cos(a).toFloat() * 74 to TILE / 2 + sin(a).toFloat() * 74
    } else {
        val r = 24f; val s = TILE - 26; val st = s - 2 * r
        val side = st + PI.toFloat() * r / 2
        var d = (j / RIM.toFloat() * side * 4 + st / 2) % (side * 4)
        val q = floor(d / side).toInt().coerceIn(0, 3)
        d -= q * side
        val (u, w) = if (d < st) r + d to 0f else ((d - st) / r).let { r + st + sin(it) * r to r - cos(it) * r }
        val (x, y) = when (q) { 0 -> u to w; 1 -> s - w to u; 2 -> s - u to s - w; else -> w to s - u }
        x + 13 to y + 13
    }
}

private fun amountText(p: Long?) = if (p == null) "--" else (if (p < 0) "-" else "") + Fmt.whole(p)
private fun isLow(p: Long?, limit: Long) = p != null && limit > 0 && p < limit

/** The number, then a rim that fills up towards the low-balance limit. */
private fun tileDots(i: Int, bal: Long?, limit: Long, c: Palette, dx: Float = 0f, dy: Float = 0f): List<Dot> {
    val low = isLow(bal, limit)
    val color = if (low) c.red else c.text
    val text = amountText(bal)
    val p = fitPitch(text, 4f, 100f)
    val lit = when { bal == null || bal <= 0 -> 0; limit <= 0 -> RIM; else -> (bal.toFloat() / limit * RIM).roundToInt().coerceIn(1, RIM) }
    return digits(text, p, dx + TILE / 2 - dotWidth(text) * p / 2, dy + TILE / 2 - 3.5f * p, color) +
        rim(round(i)).mapIndexed { j, (x, y) ->
            Dot(dx + x, dy + y, if (j < lit) 3f else 1.7f, if (j < lit) color else c.faint, blink = low && j == lit - 1)
        }
}

/** One frame of the Glyph-style signal: the first [n] rim dots are lit. */
private fun signalDots(i: Int, bal: Long?, limit: Long, c: Palette, n: Int): List<Dot> {
    val base = tileDots(i, bal, limit, c)
    val first = base.size - RIM
    return base.mapIndexed { k, d -> if (k < first) d else Dot(d.x, d.y, if (k - first < n) 4f else 1.4f, if (k - first < n) c.red else c.faint) }
}

/** The balance on each of the last 30 days, with a dotted line at the limit. */
private fun historyDots(days: List<Long?>, limit: Long, day: Int?, c: Palette): List<Dot> {
    val shown = days.getOrNull(day ?: days.lastIndex)
    val known = days.filterNotNull()
    val top = maxOf(limit, known.maxOrNull() ?: 0L, 1L) * 1.08f
    val bottom = minOf(0L, known.minOrNull() ?: 0L).toFloat()
    fun y(v: Long) = 322 - (v - bottom) / (top - bottom) * 165
    val text = amountText(shown)
    return buildList {
        addAll(digits(text, fitPitch(text, 7f, 300f), 28f, 62f, if (isLow(shown, limit)) c.red else c.text))
        days.forEachIndexed { j, v ->
            val current = j == (day ?: days.lastIndex)
            if (v != null) add(Dot(28 + j * 10.4f, y(v), if (current) 5.2f else 3.6f, if (current || isLow(v, limit)) c.red else c.text, blink = current && day == null))
        }
        if (limit > 0) days.indices.forEach { j -> add(Dot(28 + j * 10.4f, y(limit), 1.4f, c.dim)) }
    }
}

/** Clips from a tile's outline at 0 to the whole card at 1. */
private class Reveal(val left: Float, val top: Float, val corner: Float, val t: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val u = size.width / GRID
        val k = t.coerceAtMost(1f)
        val rect = Rect(left * u * (1 - k), top * u * (1 - k), size.width - (GRID - TILE - left) * u * (1 - k), size.height - (GRID - TILE - top) * u * (1 - k))
        return Outline.Rounded(RoundRect(rect, CornerRadius((corner + (36 - corner) * k) * u)))
    }
}

/** [signal] is the id of the newest SMS entry of an account that just arrived. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AccountGrid(
    accounts: Map<Account, AccBal>,
    limits: Map<Account, Long>,
    txns: List<TxnEntity>,
    snapshots: List<BalanceEntity>,
    signal: Map<Account, Long>,
    onSelect: (Account?) -> Unit,
    onEntries: (Account) -> Unit,
    onCheckPhone: () -> Unit,
) {
    val c = N.c
    val density = androidx.compose.ui.platform.LocalDensity.current
    val tiles = accounts.entries.toList()
    val rows = (tiles.size + 1) / 2
    val height = rows * STEP - (STEP - TILE)
    var opened by remember { mutableIntStateOf(-1) }
    // Stays set while the card closes.
    var card by remember { mutableIntStateOf(-1) }
    val view = remember { BringIntoViewRequester() }
    fun close() { opened = -1; onSelect(null) }
    BackHandler(enabled = opened >= 0) { close() }

    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(GRID / height).bringIntoViewRequester(view)) {
        val unit = maxWidth / GRID
        tiles.forEachIndexed { i, (account, bal) ->
            Box(Modifier.offset(unit * (i % 2 * STEP), unit * (i / 2 * STEP)).size(unit * TILE)) {
                AccountTile(i, account, bal, limits[account] ?: 0L, signal[account] ?: 0L) {
                    if (card < 0) { card = i; opened = i; onSelect(account) }
                }
            }
        }
        tiles.getOrNull(card)?.let { (account, bal) ->
            val i = card
            val limit = limits[account] ?: 0L
            val topRow = (i / 2).coerceAtMost((rows - 2).coerceAtLeast(0))
            val left = i % 2 * STEP
            val top = (i / 2 - topRow) * STEP
            val open = opened == i
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now()
            val days = rememberCalculated(account, txns, snapshots, today) {
                Accounting.history(account, txns, snapshots, (HISTORY_DAYS - 1 downTo 0).map { today.minusDays(it - 1L).atStartOfDay(zone).toInstant().toEpochMilli() })
            }
            var day by remember(i) { mutableStateOf<Int?>(null) }
            var t by remember(i) { mutableFloatStateOf(0f) }
            val dots = remember(i) { MorphState(tileDots(i, bal.amount, limit, c, left, top)) }
            LaunchedEffect(open) {
                if (open) launch { view.bringIntoView(Rect(0f, 0f, 1f, with(density) { (unit * (height + 110)).toPx() })) }
                animate(t, if (open) 1f else 0f, animationSpec = spring(if (open) .78f else Spring.DampingRatioNoBouncy, 260f)) { v, _ -> t = v }
                if (!open) card = -1
            }
            LaunchedEffect(open, days, day, c) {
                if (!open) dots.morph(tileDots(i, bal.amount, limit, c, left, top), 420)
                else if (days != null) dots.morph(historyDots(days, limit, day, c), if (day == null) 650 else 220)
            }
            Box(
                Modifier.offset(y = unit * (topRow * STEP)).size(unit * GRID)
                    .graphicsLayer { clip = true; shape = Reveal(left, top, if (round(i)) TILE / 2 else 36f, t.coerceAtLeast(0f)) }
                    .background(c.surface)
                    .then(if (!open) Modifier else Modifier
                        .semantics { contentDescription = "${account.label}, last $HISTORY_DAYS days"; onClick("Close") { close(); true } }
                        .pointerInput(i) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                fun at(x: Float) = ((x / size.width * GRID - 28) / 10.4f).roundToInt().coerceIn(0, HISTORY_DAYS - 1)
                                val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                                if (slop != null) {
                                    day = at(slop.position.x)
                                    horizontalDrag(slop.id) { day = at(it.position.x); it.consume() }
                                    day = null
                                } else if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) close()
                            }
                        }),
            ) {
                DotCanvas(dots, GRID, Modifier.fillMaxSize())
                Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 14.dp, top = 10.dp).graphicsLayer { alpha = ((t - .5f) * 2).coerceIn(0f, 1f) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Body(account.label, Modifier.weight(1f), maxLines = 1)
                    Caption(day?.let { Fmt.epochDay(today.minusDays((HISTORY_DAYS - 1 - it).toLong()).toEpochDay()) } ?: Fmt.ago(bal.updated).lowercase(), size = 12.sp)
                    if (account == Account.PHONE) IconTap(DotIcons.REFRESH, "Check phone balance") { onCheckPhone() }
                    IconTap(DotIcons.ARROW, "${account.label} entries") { onEntries(account) }
                }
            }
        }
    }
}

@Composable
private fun IconTap(icon: Array<String>, description: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = description }.clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) { DotIcon(icon, 16.dp) }
}

@Composable
private fun AccountTile(i: Int, account: Account, bal: AccBal, limit: Long, signal: Long, onOpen: () -> Unit) {
    val c = N.c
    val low = isLow(bal.amount, limit)
    val dots = remember { MorphState(tileDots(i, bal.amount, limit, c)) }
    var shown by remember { mutableStateOf(bal.amount) }
    var signalled by remember { mutableLongStateOf(0L) }
    LaunchedEffect(bal.amount, limit, c, signal) {
        if (signal > signalled) {
            // The entry and its balance arrive separately; wait for both.
            delay(120)
            signalled = signal
            if (motionEnabled()) {
                for (n in 0..RIM step 4) { dots.snap(signalDots(i, shown, limit, c, n)); delay(28) }
                for (n in listOf(0, RIM, 0, RIM)) { delay(220); dots.snap(signalDots(i, shown, limit, c, n)) }
                delay(260)
            }
        }
        shown = bal.amount
        dots.morph(tileDots(i, bal.amount, limit, c))
    }
    val state = when { bal.amount == null -> "no balance"; low -> "low"; bal.estimated -> "estimated"; else -> null }
    Box(
        Modifier.fillMaxSize().clip(if (round(i)) CircleShape else RoundedCornerShape(36.dp)).background(c.surface)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(account.label, bal.amount?.let { "৳" + Fmt.money(it) }, state).joinToString(", ")
            }
            .clickable(role = Role.Button, onClick = onOpen),
    ) {
        DotCanvas(dots, TILE, Modifier.fillMaxSize())
        Caption(account.label, Modifier.align(Alignment.Center).offset(y = (-34).dp), color = c.text, size = 14.sp)
        Caption(listOfNotNull(bal.amount?.let { Fmt.frac(it) }, state).joinToString(" · "), Modifier.align(Alignment.Center).offset(y = 32.dp), size = 11.sp)
    }
}
