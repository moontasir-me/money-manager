package app.dotledger.ui.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/** Use fonts supplied by the phone's ROM; proprietary Nothing fonts are never redistributed. */
object NothingFonts {
    private val files by lazy {
        listOf("/system/fonts", "/product/fonts", "/system/product/fonts", "/system_ext/fonts")
            .flatMap { path -> File(path).listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.canRead() && it.extension.lowercase() in setOf("ttf", "otf") }
            .distinctBy { it.absolutePath }
    }
    private fun find(vararg names: String): FontFamily? {
        for (name in names) {
            val candidates = files.filter { it.nameWithoutExtension.lowercase().replace("-", "").replace("_", "").startsWith(name) }
                .sortedBy { if (it.name.contains("Regular", true) || it.nameWithoutExtension.equals(name,true)) 0 else 1 }
            for (file in candidates) runCatching { FontFamily(Font(file)) }.getOrNull()?.let { return it }
        }
        return null
    }
    val dot: FontFamily? by lazy { find("ndot57", "ndot55", "ndot") }
    val body: FontFamily by lazy { find("ntype82regular", "ntype82", "nothingfontregular", "nothingfont") ?: FontFamily.Default }
    val headline: FontFamily by lazy { find("ntype82headline") ?: body }
    val mono: FontFamily by lazy { find("ntype82mono", "nothingfontmono") ?: body }
}
