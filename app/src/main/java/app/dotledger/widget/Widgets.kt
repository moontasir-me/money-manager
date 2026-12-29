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
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import app.dotledger.MainActivity
import app.dotledger.R
import app.dotledger.container
import app.dotledger.model.Account
import app.dotledger.ui.accountBalances
import app.dotledger.ui.dailySpend
import app.dotledger.ui.month
import app.dotledger.ui.summarize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.YearMonth

/** Total balance, 2×2. */
class BalanceWidget : LedgerWidget()

/** Next loan and DPS payments, 4×2. */
class DuesWidget : LedgerWidget()

/** This month's spending, 4×4. */
class MonthWidget : LedgerWidget()

abstract class LedgerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) = redraw(context)

    private fun redraw(context: Context) {
        val pending = goAsync()
        Widgets.scope.launch { try { Widgets.refresh(context, this@LedgerWidget::class.java) } finally { pending.finish() } }
    }
}

object Widgets {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val drawing = Mutex()
    private val all = listOf(BalanceWidget::class.java, DuesWidget::class.java, MonthWidget::class.java)

    /** Re-draws every placed widget. Safe to call from any coroutine; never throws. */
    suspend fun refresh(context: Context) = all.forEach { refresh(context, it) }

    /** Re-draws in the background, even if the caller goes away. */
    fun refreshLater(context: Context) { scope.launch { refresh(context) } }

    internal suspend fun refresh(context: Context, type: Class<out LedgerWidget>) {
        // One at a time, so an older drawing can't replace a newer one.
        drawing.withLock { runCatching { draw(context.applicationContext, type) } }
    }

    private suspend fun draw(ctx: Context, type: Class<out LedgerWidget>) {
        val manager = AppWidgetManager.getInstance(ctx)
        val ids = manager.getAppWidgetIds(ComponentName(ctx, type))
        if (ids.isEmpty()) return
        val face = faces(ctx, type)
        // "system": the light and the dark picture are both sent. A theme forced in the app is used for both.
        val forced = when (ctx.container.prefs.theme.value) { "dark" -> WidgetColors.DARK; "light" -> WidgetColors.LIGHT; else -> null }
        val tab = if (type == MonthWidget::class.java) MainActivity.TAB_STATS else MainActivity.TAB_HOME
        val open = PendingIntent.getActivity(
            ctx, 100 + tab, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        for (id in ids) {
            val o = manager.getAppWidgetOptions(id)
            val w = (o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 170).toFloat()
            val h = (o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 170).toFloat()
            val scale = minOf(ctx.resources.displayMetrics.density, MAX_PIXELS / maxOf(w, h))
            val day = face(w, h, forced ?: WidgetColors.LIGHT)
            val light = WidgetRenderer.render(day, w, h, scale, forced ?: WidgetColors.LIGHT)
            val dark = if (forced != null) light else WidgetRenderer.render(face(w, h, WidgetColors.DARK), w, h, scale, WidgetColors.DARK)
            manager.updateAppWidget(id, RemoteViews(ctx.packageName, R.layout.widget).apply {
                setImageViewBitmap(R.id.widget_image, light)
                setImageViewBitmap(R.id.widget_image_dark, dark)
                for (v in intArrayOf(R.id.widget_image, R.id.widget_image_dark)) {
                    setContentDescription(v, day.description)
                    setOnClickPendingIntent(v, open)
                }
            })
        }
    }

    /** Reads the figures once; the result draws them at any size. */
    private suspend fun faces(ctx: Context, type: Class<out LedgerWidget>): (Float, Float, WidgetColors) -> WidgetFace {
        val dao = ctx.container.dao
        val today = LocalDate.now()
        return when (type) {
            BalanceWidget::class.java -> {
                val accounts = accountBalances(dao.allTxns(), dao.allBalances())
                val limits = Account.entries.associateWith { ctx.container.prefs.lowLimit(it) };
                { w, h, c -> balanceWidget(w, h, accounts, limits, c) }
            }
            MonthWidget::class.java -> {
                val month = YearMonth.from(today)
                val txns = dao.allTxns().filter { it.month() == month }
                val daily = dailySpend(txns, month)
                val summary = summarize(txns);
                { w, h, c -> monthWidget(w, h, month, daily, summary, today.dayOfMonth - 1, c) }
            }
            else -> {
                val dues = dao.activeDues();
                { w, h, c -> duesWidget(w, h, dues, today.toEpochDay(), c) }
            }
        }
    }

    /** Keeps both pictures well under the size a launcher accepts. */
    private const val MAX_PIXELS = 900f
}

object WidgetRenderer {
    /** [scale] is pixels per dp. */
    fun render(face: WidgetFace, w: Float, h: Float, scale: Float, c: WidgetColors): Bitmap {
        val bitmap = Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val cv = Canvas(bitmap)
        cv.scale(scale, scale)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = c.card.toArgb()
        if (face.round) cv.drawCircle(w / 2, h / 2, minOf(w, h) / 2, paint) else cv.drawRoundRect(0f, 0f, w, h, 26f, 26f, paint)
        for (d in face.dots) {
            paint.color = d.color.toArgb()
            paint.style = if (d.ring) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeWidth = 1.5f
            cv.drawCircle(d.x, d.y, if (d.ring) d.r - .75f else d.r, paint)
        }
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
        for (l in face.labels) {
            text.color = l.color.toArgb()
            text.textSize = l.size
            text.textAlign = when (l.align) { Label.Align.START -> Paint.Align.LEFT; Label.Align.CENTER -> Paint.Align.CENTER; Label.Align.END -> Paint.Align.RIGHT }
            cv.drawText(TextUtils.ellipsize(l.text, text, l.maxWidth, TextUtils.TruncateAt.END).toString(), l.x, l.y, text)
        }
        return bitmap
    }
}
