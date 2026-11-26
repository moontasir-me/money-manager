package app.dotledger.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.widget.RemoteViews
import app.dotledger.container
import app.dotledger.data.DueKind
import app.dotledger.MainActivity
import app.dotledger.R
import app.dotledger.data.DueEntity
import app.dotledger.ui.DotFont
import app.dotledger.ui.DotIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Home-screen widget: next loan installment and next DPS, drawn as dot-matrix. */
class DuesWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshAsync(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        refreshAsync(context)

    private fun refreshAsync(context: Context) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { refresh(context) } finally { pending.finish() }
        }
    }

    companion object {
        /** Re-draws every placed widget. Safe to call from any coroutine; never throws. */
        suspend fun refresh(context: Context) {
            runCatching { draw(context) }
        }

        private suspend fun draw(context: Context) {
            val ctx = context.applicationContext
            val manager = AppWidgetManager.getInstance(ctx)
            val ids = manager.getAppWidgetIds(ComponentName(ctx, DuesWidget::class.java))
            if (ids.isEmpty()) return
            val container = ctx.container
            val dues = runCatching { container.dao.activeDues() }.getOrDefault(emptyList())
            val loan = dues.filter { it.kind == DueKind.LOAN }.minByOrNull { it.nextDue }
            val dps = dues.filter { it.kind == DueKind.DPS }.minByOrNull { it.nextDue }
            // "system" → light bitmap for day, dark bitmap for night; a forced app theme uses it for both.
            val forced = when (container.prefs.theme.value) { "dark" -> true; "light" -> false; else -> null }
            val open = PendingIntent.getActivity(
                ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val density = ctx.resources.displayMetrics.density
            for (id in ids) {
                val o = manager.getAppWidgetOptions(id)
                val wDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 170
                val hDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 170
                var w = (wDp * density).toInt()
                var h = (hDp * density).toInt()
                val scale = minOf(1f, 700f / maxOf(w, h))       // keep RemoteViews bitmap small
                w = (w * scale).toInt(); h = (h * scale).toInt()
                val day = DuesRenderer.render(w, h, density * scale, loan, dps, forced ?: false)
                val night = if (forced != null) day else DuesRenderer.render(w, h, density * scale, loan, dps, true)
                val views = RemoteViews(ctx.packageName, R.layout.widget_dues).apply {
                    setImageViewBitmap(R.id.widget_image, day)
                    setImageViewBitmap(R.id.widget_image_dark, night)
                    for (v in intArrayOf(R.id.widget_image, R.id.widget_image_dark)) {
                        setContentDescription(v, describe(loan, dps))
                        setOnClickPendingIntent(v, open)
                    }
                }
                manager.updateAppWidget(id, views)
            }
        }

        private fun describe(loan: DueEntity?, dps: DueEntity?) = listOfNotNull(
            loan?.let { "Loan due ${LocalDate.ofEpochDay(it.nextDue)}" },
            dps?.let { "DPS due ${LocalDate.ofEpochDay(it.nextDue)}" },
        ).joinToString(", ").ifEmpty { "No dues" }
    }
}

/** Draws the widget: two rows (loan, DPS), each = dot icon + days-left, then the big dot-matrix day. */
object DuesRenderer {
    private val month = DateTimeFormatter.ofPattern("MMM", Locale.US)

    fun render(w: Int, h: Int, density: Float, loan: DueEntity?, dps: DueEntity?, dark: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val bg = if (dark) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
        val fg = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        val dim = if (dark) 0xFF8A8A8A.toInt() else 0xFF7A7A7A.toInt()
        val faint = if (dark) 0xFF2A2A2A.toInt() else 0xFFE4E4E4.toInt()
        val red = if (dark) 0xFFE5202A.toInt() else 0xFFD71921.toInt()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = 26 * density
        paint.color = bg
        cv.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, paint)

        // faint dot grid texture
        paint.color = faint
        val gs = 14 * density
        var gy = gs / 2
        while (gy < h) { var gx = gs / 2; while (gx < w) { cv.drawCircle(gx, gy, 0.9f * density, paint); gx += gs }; gy += gs }

        val pad = 16 * density
        val rowH = (h - pad * 2) / 2f
        drawRow(cv, paint, pad, pad, w - pad * 2, rowH, DotIcons.LOAN, loan, fg, dim, red, density)

        // dotted divider
        paint.color = faint
        val dy = pad + rowH
        var dx = pad
        while (dx < w - pad) { cv.drawCircle(dx, dy, 1.4f * density, paint); dx += 6 * density }

        drawRow(cv, paint, pad, pad + rowH, w - pad * 2, rowH, DotIcons.DPS, dps, fg, dim, red, density)
        return bmp
    }

    private fun drawRow(
        cv: Canvas, paint: Paint, x: Float, y: Float, width: Float, rowH: Float,
        icon: Array<String>, due: DueEntity?, fg: Int, dim: Int, red: Int, density: Float,
    ) {
        val days = due?.let { it.nextDue - LocalDate.now().toEpochDay() }
        val hot = days != null && days <= 3
        val accent = if (hot) red else fg

        // line 1: icon (left) · days left (right)
        val iconPitch = minOf(rowH * 0.24f / 7f, 3.2f * density)
        val top = y + rowH * 0.12f
        drawGlyph(cv, paint, icon, x, top, iconPitch, red)
        if (days != null) {
            val label = when {
                days < 0 -> "-${-days}D"
                days == 0L -> "0D"
                else -> "${days}D"
            }
            val cols = DotFont.cols(label)
            drawText(cv, paint, label, x + width - cols * iconPitch, top, iconPitch, if (hot) red else dim)
        }

        // line 2: big day number + month / amount
        val bigPitch = minOf(rowH * 0.46f / 7f, (width * 0.5f) / 11f)
        val bigTop = y + rowH - rowH * 0.1f - bigPitch * 7
        if (due == null) {
            drawText(cv, paint, "--", x, bigTop, bigPitch, dim)
            return
        }
        val date = LocalDate.ofEpochDay(due.nextDue)
        val dd = date.dayOfMonth.toString().padStart(2, '0')
        drawText(cv, paint, dd, x, bigTop, bigPitch, accent)

        val tx = x + DotFont.cols(dd) * bigPitch + 10 * density
        paint.typeface = Typeface.MONOSPACE
        paint.letterSpacing = 0.12f
        paint.textSize = bigPitch * 2.3f
        paint.color = accent
        cv.drawText(month.format(date).uppercase(), tx, bigTop + bigPitch * 3.2f, paint)
        paint.color = dim
        paint.textSize = bigPitch * 1.9f
        val amt = "%,d".format(due.amount / 100)
        val maxW = x + width - tx
        if (paint.measureText(amt) <= maxW) cv.drawText(amt, tx, bigTop + bigPitch * 6.8f, paint)
    }

    private fun drawGlyph(cv: Canvas, paint: Paint, g: Array<String>, x: Float, y: Float, pitch: Float, color: Int) {
        paint.color = color
        val r = pitch * 0.38f
        for (row in g.indices) for (col in g[row].indices) {
            if (g[row][col] == '#') cv.drawCircle(x + col * pitch + pitch / 2, y + row * pitch + pitch / 2, r, paint)
        }
    }

    private fun drawText(cv: Canvas, paint: Paint, text: String, x: Float, y: Float, pitch: Float, color: Int) {
        var cx = x
        for (ch in text) {
            val g = DotFont.glyph(ch)
            drawGlyph(cv, paint, g, cx, y, pitch, color)
            cx += (g[0].length + 1) * pitch
        }
    }
}
