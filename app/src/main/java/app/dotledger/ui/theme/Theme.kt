package app.dotledger.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Nothing OS palette: true black / paper white, greys, and one red accent used sparingly. */
@Immutable
data class Palette(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val line: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    val red: Color,
    val dark: Boolean,
    /** Hero "widget" surface: near-black in both themes, like Nothing's lock-screen widgets. */
    val ink: Color = Color(0xFF111111),
    val onInk: Color = Color(0xFFFFFFFF),
    val inkDim: Color = Color(0xFF8A8A8A),
    val inkFaint: Color = Color(0xFF2A2A2A),
    /** Red at low strength for tinted chips / highlights. */
    val redSoft: Color = Color(0x1FD71921),
)

val DarkPalette = Palette(
    bg = Color(0xFF000000), surface = Color(0xFF111111), surface2 = Color(0xFF1C1C1C),
    line = Color(0xFF2A2A2A), text = Color(0xFFFFFFFF), dim = Color(0xFF8C8C8C),
    faint = Color(0xFF262626), red = Color(0xFFE5202A), dark = true,
    ink = Color(0xFF1A1A1A), inkFaint = Color(0xFF2E2E2E), redSoft = Color(0x29E5202A),
)

val LightPalette = Palette(
    bg = Color(0xFFF3F2EF), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFEDECE8),
    line = Color(0xFFDADADA), text = Color(0xFF000000), dim = Color(0xFF6E6E6E),
    faint = Color(0xFFE2E2E2), red = Color(0xFFD71921), dark = false,
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

object N {
    val c: Palette
        @Composable @ReadOnlyComposable get() = LocalPalette.current
}

@Composable
fun LedgerTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) DarkPalette else LightPalette
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = p.text, onPrimary = p.bg, secondary = p.dim, onSecondary = p.bg,
        background = p.bg, onBackground = p.text, surface = p.surface, onSurface = p.text,
        surfaceVariant = p.surface2, onSurfaceVariant = p.dim, outline = p.line, outlineVariant = p.line,
        error = p.red, surfaceContainer = p.surface, surfaceContainerLow = p.surface,
        surfaceContainerHigh = p.surface2, surfaceContainerHighest = p.surface2, surfaceContainerLowest = p.bg,
        surfaceTint = Color.Transparent,
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
