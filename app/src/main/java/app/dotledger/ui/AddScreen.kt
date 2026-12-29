package app.dotledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.model.Account
import app.dotledger.model.Direction
import app.dotledger.ui.theme.NothingFonts
import app.dotledger.ui.theme.NothingRed
import kotlinx.coroutines.launch
import kotlin.math.hypot

private val GLASS = Color(0x24FFFFFF)
private const val DELETE = '<'
private val CHECK = arrayOf(".......", "......#", ".....#.", "#...#..", ".#.#...", "..#....", ".......")
private val BACK = Array(7) { DotIcons.ARROW[it].reversed() }

/** Applies one keypad key; at most nine digits before the point and two after it. */
fun typeAmount(amount: String, key: Char): String = when {
    key == DELETE -> amount.dropLast(1)
    key == '.' -> if ('.' in amount) amount else amount.ifEmpty { "0" } + "."
    '.' in amount -> if (amount.substringAfter('.').length < 2) amount + key else amount
    amount == "0" -> key.toString()
    amount.length < 9 -> amount + key
    else -> amount
}

/** "1234.5" → "1,234.5" while typing. */
fun groupAmount(amount: String): String {
    val whole = amount.substringBefore('.').ifEmpty { "0" }.reversed().chunked(3).joinToString(",").reversed()
    return whole + if ('.' in amount) "." + amount.substringAfter('.') else ""
}

private class Circle(val center: Offset, val start: Float, val t: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val full = hypot(maxOf(center.x, size.width - center.x), maxOf(center.y, size.height - center.y))
        val r = start + (full - start) * t
        return Outline.Rounded(RoundRect(Rect(center, r), CornerRadius(r)))
    }
}

/** New entry. The red button at [from] (root pixels) grows into this screen and shrinks back when it closes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddScreen(vm: MainVm, from: Offset, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(true) }
    var t by remember { mutableFloatStateOf(0f) }
    var dir by remember { mutableStateOf(Direction.OUT) }
    var account by remember { mutableStateOf(Account.CASH) }
    var amount by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Food") }
    var note by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf<String?>(null) }
    var custom by remember(dir) { mutableStateOf(vm.prefs.customCats(dir)) }
    var saving by remember { mutableStateOf(false) }
    val parsed = Fmt.parseInput(amount.removeSuffix("."))

    LaunchedEffect(open) {
        animate(t, if (open) 1f else 0f, animationSpec = tween(if (open) 520 else 380, easing = FastOutSlowInEasing)) { v, _ -> t = v }
        if (!open) onDismiss()
    }
    BackHandler { open = false }

    val shown = groupAmount(amount)
    val amountDots = remember(shown) {
        val p = minOf(11f, 342f / (dotWidth(shown) + 3))
        val top = 42 - 3.5f * p
        digits(shown, p, 0f, top, Color.White) + List(7) { Dot((dotWidth(shown) + 1.5f) * p, top + it * p + p / 2, p * .38f, Color.White, blink = true) }
    }
    val word = remember(dir) { digits(dir.name, 3f, 0f, 0f, Color.White) }
    val arrow = remember(dir) { iconDots(if (dir == Direction.IN) DotIcons.IN else DotIcons.OUT, 28f, Color.White) }
    val keyboard = WindowInsets.isImeVisible

    Column(
        Modifier.fillMaxSize().graphicsLayer { clip = true; shape = Circle(from, 28.dp.toPx(), t) }.background(NothingRed)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .systemBarsPadding().imePadding().padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(CircleShape).semantics(mergeDescendants = true) { contentDescription = if (dir == Direction.OUT) "Money out. Switch to money in" else "Money in. Switch to money out" }
                .clickable(role = Role.Button) {
                    dir = if (dir == Direction.OUT) Direction.IN else Direction.OUT
                    category = if (dir == Direction.OUT) "Food" else "Received"
                    naming = null
                }.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(GLASS), contentAlignment = Alignment.Center) { MorphDots(arrow, 28f, Modifier.size(28.dp)) }
                Spacer(Modifier.width(14.dp))
                MorphDots(word, 54f, Modifier.size(54.dp, 21.dp))
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "Close" }.clickable(role = Role.Button) { open = false }, contentAlignment = Alignment.Center) {
                DotText("X", pitch = 3.dp, color = Color.White)
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            MorphDots(amountDots, 342f, Modifier.fillMaxWidth().aspectRatio(342f / 84), millis = 340, description = "Amount ৳$shown")
            Spacer(Modifier.height(10.dp))
            Chips(listOf(Account.CASH, Account.BKASH, Account.EBL, Account.DBBL).map { it.label }, account.label) { name -> account = Account.entries.first { it.label == name } }
            Spacer(Modifier.height(8.dp))
            Chips(categoriesFor(dir, custom).let { if (category in it) it else it + category } + NEW, category) { if (it == NEW) naming = if (naming == null) "" else null else category = it }
            Spacer(Modifier.height(8.dp))
            naming?.let { name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(name, "Category name", Modifier.weight(1f)) { naming = it.take(24) }
                    Spacer(Modifier.width(8.dp))
                    Chip("Add", true) {
                        val n = name.trim()
                        if (n.isNotEmpty()) { vm.prefs.addCustomCat(dir, n); custom = vm.prefs.customCats(dir); category = n; naming = null }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Field(note, "Note", Modifier.fillMaxWidth()) { note = it.take(80) }
        }
        Spacer(Modifier.height(10.dp))
        if (!keyboard) listOf("123", "456", "789", ".0$DELETE").forEach { row ->
            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    val name = when (key) { DELETE -> "Delete"; '.' -> "Decimal point"; else -> key.toString() }
                    Box(Modifier.weight(1f).height(58.dp).clip(CircleShape).background(GLASS).semantics { contentDescription = name }
                        .clickable(role = Role.Button) { amount = typeAmount(amount, key) }, contentAlignment = Alignment.Center) {
                        if (key == DELETE) DotIcon(BACK, 22.dp, Color.White) else DotText(key.toString(), pitch = 3.4.dp, color = Color.White)
                    }
                }
            }
        }
        val ready = parsed != null && !saving
        Box(Modifier.fillMaxWidth().height(58.dp).alpha(if (ready) 1f else .4f).clip(CircleShape).background(Color.White).semantics { contentDescription = "Save" }
            .clickable(enabled = ready, role = Role.Button) {
                if (parsed != null) scope.launch {
                    saving = true
                    if (vm.createEntry(account, dir, parsed, category, note.trim())) open = false else saving = false
                }
            }, contentAlignment = Alignment.Center) { DotIcon(CHECK, 26.dp, NothingRed) }
    }
}

private const val NEW = "+ New"

@Composable
private fun Chips(names: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEach { Chip(it, it == selected) { onSelect(it) } }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (on) Color.White else GLASS).selectable(on, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { Caption(text, color = if (on) NothingRed else Color.White, size = 14.sp) }
}

@Composable
private fun Field(value: String, hint: String, modifier: Modifier, onChange: (String) -> Unit) {
    val style = TextStyle(color = Color.White, fontSize = 15.sp, fontFamily = NothingFonts.body)
    BasicTextField(value, onChange, modifier.semantics { contentDescription = hint }.clip(RoundedCornerShape(24.dp)).background(GLASS).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp),
        singleLine = true, textStyle = style, cursorBrush = SolidColor(Color.White),
        decorationBox = { inner -> Box { if (value.isEmpty()) Caption(hint, color = Color.White, size = 15.sp); inner() } })
}
