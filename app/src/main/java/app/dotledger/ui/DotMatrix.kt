package app.dotledger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dotledger.data.DueKind
import app.dotledger.ui.theme.N

/** 5x7 dot-matrix glyphs, drawn as circles – the Nothing "Ndot" look without bundling a font. */
object DotFont {
    private val g: Map<Char, Array<String>> = mapOf(
        '0' to arrayOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        '1' to arrayOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
        '2' to arrayOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
        '3' to arrayOf("#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###."),
        '4' to arrayOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
        '5' to arrayOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
        '6' to arrayOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
        '7' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
        '8' to arrayOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
        '9' to arrayOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
        'A' to arrayOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'B' to arrayOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
        'C' to arrayOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
        'D' to arrayOf("####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."),
        'E' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
        'F' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
        'G' to arrayOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".####"),
        'H' to arrayOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'I' to arrayOf("###", ".#.", ".#.", ".#.", ".#.", ".#.", "###"),
        'J' to arrayOf("..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##.."),
        'K' to arrayOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
        'L' to arrayOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
        'M' to arrayOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
        'N' to arrayOf("#...#", "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#"),
        'O' to arrayOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'P' to arrayOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
        'Q' to arrayOf(".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"),
        'R' to arrayOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
        'S' to arrayOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
        'T' to arrayOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
        'U' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'V' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
        'W' to arrayOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", ".#.#."),
        'X' to arrayOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
        'Y' to arrayOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
        'Z' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"),
        '.' to arrayOf(".", ".", ".", ".", ".", ".", "#"),
        ',' to arrayOf("..", "..", "..", "..", "..", ".#", "#."),
        ':' to arrayOf(".", ".", "#", ".", "#", ".", "."),
        '-' to arrayOf("....", "....", "....", "####", "....", "....", "...."),
        '−' to arrayOf("....", "....", "....", "####", "....", "....", "...."),
        '+' to arrayOf(".....", "..#..", "..#..", "#####", "..#..", "..#..", "....."),
        '/' to arrayOf("....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#...."),
        '!' to arrayOf("#", "#", "#", "#", "#", ".", "#"),
        '%' to arrayOf("##..#", "##..#", "...#.", "..#..", ".#...", "#..##", "#..##"),
        ' ' to arrayOf("..", "..", "..", "..", "..", "..", ".."),
    )
    private val unknown = arrayOf("###", "#.#", "#.#", "#.#", "#.#", "#.#", "###")
    fun glyph(c: Char): Array<String> = g[c.uppercaseChar()] ?: unknown

    /** Columns needed for [text] (glyph widths + 1-dot gaps). */
    fun cols(text: String): Int = text.sumOf { glyph(it)[0].length } + (text.length - 1).coerceAtLeast(0)
}

/** 7x7 dot icons. */
object DotIcons {
    val HOME = arrayOf("...#...", "..###..", ".#####.", "#######", ".#...#.", ".#...#.", ".#####.")
    val LOG = arrayOf(".......", "##.####", ".......", "##.####", ".......", "##.####", ".......")
    val STATS = arrayOf("......#", "......#", "...#..#", "...#..#", "#..#..#", "#..#..#", "#..#..#")
    val SETUP = arrayOf("..#.#..", ".#####.", "##...##", ".#...#.", "##...##", ".#####.", "..#.#..")
    val IN = arrayOf("...#...", "...#...", "...#...", "#..#..#", ".#.#.#.", "..###..", "...#...")
    val OUT = arrayOf("...#...", "..###..", ".#.#.#.", "#..#..#", "...#...", "...#...", "...#...")
    val BELL = arrayOf("...#...", "..###..", ".#####.", ".#####.", ".#####.", "#######", "...#...")
    val LOAN = arrayOf("...#...", ".#####.", "#######", ".#.#.#.", ".#.#.#.", ".#.#.#.", "#######")
    val DPS = arrayOf("#######", "#.....#", "#.###.#", "#.#.#.#", "#.###.#", "#.....#", "#######")
    val PLUS = arrayOf(".......", "...#...", "...#...", ".#####.", "...#...", "...#...", ".......")
    val ARROW = arrayOf(".......", "...#...", "....#..", "######.", "....#..", "...#...", ".......")
    val PHONE = arrayOf(".#####.", ".#...#.", ".#...#.", ".#...#.", ".#####.", ".#.#.#.", ".#####.")
    val MAIL = arrayOf("#######", "##...##", "#.#.#.#", "#..#..#", "#.....#", "#.....#", "#######")
    val CHAT = arrayOf("#######", "#.....#", "#.###.#", "#.....#", "#######", "##.....", "#......")
    val THEME = arrayOf("..###..", ".###.#.", "####..#", "####..#", "####..#", ".###.#.", "..###..")
    val DATA = arrayOf(".#####.", "#.....#", ".#####.", "#.....#", ".#####.", "#.....#", ".#####.")
    val ALERT = arrayOf("...#...", "..#.#..", "..#.#..", ".#.#.#.", ".#...#.", "#..#..#", "#######")
    val REFRESH = arrayOf("..####.", ".#....#", "#....##", "#...###", "#......", ".#.....", "..####.")
}

/** A 7x7 dot icon; [size] is the full icon size. */
@Composable
fun DotIcon(icon: Array<String>, size: Dp = 20.dp, color: Color = N.c.text, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val rows = icon.size
        val cols = icon[0].length
        val px = this.size.width / maxOf(rows, cols)
        val r = px * 0.36f
        for (y in 0 until rows) for (x in 0 until cols) {
            if (icon[y][x] == '#') drawCircle(color, r, Offset(x * px + px / 2f, y * px + px / 2f))
        }
    }
}

/**
 * Dot-matrix text. [pitch] is the max dot spacing; it shrinks automatically to fit the width
 * so long balances never overflow.
 */
@Composable
fun DotText(
    text: String,
    modifier: Modifier = Modifier,
    pitch: Dp = 4.dp,
    color: Color = N.c.text,
    offColor: Color? = null,
    fill: Float = 0.72f,
) {
    val scaledPitch = pitch * androidx.compose.ui.platform.LocalDensity.current.fontScale
    val actualFont = app.dotledger.ui.theme.NothingFonts.dot
    if (actualFont != null) {
        var fontSize by androidx.compose.runtime.remember(text,pitch) { androidx.compose.runtime.mutableFloatStateOf(pitch.value * 9f) }
        androidx.compose.material3.Text(text.uppercase(java.util.Locale.ROOT),modifier,
            color=color,fontFamily=actualFont,fontWeight=androidx.compose.ui.text.font.FontWeight.Normal,
            fontSize=androidx.compose.ui.unit.TextUnit(fontSize,androidx.compose.ui.unit.TextUnitType.Sp),
            maxLines=1,softWrap=false,letterSpacing=androidx.compose.ui.unit.TextUnit(0f,androidx.compose.ui.unit.TextUnitType.Sp),
            onTextLayout={if(it.didOverflowWidth && fontSize>8f)fontSize=(fontSize*.94f).coerceAtLeast(8f)})
        return
    }
    val glyphs = remember(text) { text.map { DotFont.glyph(it) } }
    val cols = remember(glyphs) { glyphs.sumOf { it[0].length } + (glyphs.size - 1).coerceAtLeast(0) }
    if (cols == 0) return
    BoxWithConstraints(modifier.semantics { contentDescription = text }) {
        val fit = if (constraints.hasBoundedWidth) maxWidth / cols else scaledPitch
        val p = if (fit < scaledPitch) fit else scaledPitch
        Canvas(Modifier.size(p * cols, p * 7)) {
            val px = p.toPx()
            val r = px * fill / 2f
            var x = 0
            for (gl in glyphs) {
                val w = gl[0].length
                for (row in 0 until 7) for (col in 0 until w) {
                    val on = gl[row][col] == '#'
                    if (on || offColor != null) {
                        drawCircle(if (on) color else offColor!!, r, Offset((x + col) * px + px / 2f, row * px + px / 2f))
                    }
                }
                x += w + 1
            }
        }
    }
}

/** Icon for a due's kind: bank for loans, vault for DPS, bell for reminders. */
fun dueIcon(kind: String): Array<String> = when (kind) {
    DueKind.LOAN -> DotIcons.LOAN
    DueKind.DPS -> DotIcons.DPS
    else -> DotIcons.BELL
}
