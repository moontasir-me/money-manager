package app.dotledger.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.dotledger.container
import app.dotledger.widget.DuesWidget
import app.dotledger.MainActivity
import app.dotledger.R
import java.util.concurrent.TimeUnit

object Notifier {
    private const val CH_DUES = "dues"
    private const val CH_ACTIVITY = "activity"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_DUES, "Payment reminders", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Loan installments, DPS and your own reminders" },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ACTIVITY, "Loan & DPS activity", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "When a loan or DPS SMS is recorded" },
        )
    }

    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun reminder(ctx: Context, id: Long, title: String, text: String) = post(ctx, CH_DUES, (10_000 + id).toInt(), title, text)
    /** One notification per provider, so the bKash and IDLC SMS of one installment don't stack. */
    fun dps(ctx: Context, provider: String, title: String, text: String) =
        post(ctx, CH_ACTIVITY, 400_000 + (provider.hashCode() and 0xFFFF), title, text)

    fun activity(ctx: Context, title: String, text: String) =
        post(ctx, CH_ACTIVITY, (System.currentTimeMillis() % 100_000).toInt() + 200_000, title, text)

    /** Opens that month's detail. */
    fun summary(ctx: Context, month: java.time.YearMonth, title: String, text: String) =
        post(ctx, CH_ACTIVITY, 300_001, title, text, tab = MainActivity.TAB_STATS, month = month.toString())

    /** Opens the Stats tab, where statements are uploaded. */
    fun statement(ctx: Context, title: String, text: String) = post(ctx, CH_DUES, 300_000, title, text, tab = MainActivity.TAB_STATS)

    private fun post(ctx: Context, channel: String, id: Int, title: String, text: String, tab: Int = -1, month: String? = null) {
        if (!allowed(ctx)) return
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (tab >= 0) intent.putExtra(MainActivity.EXTRA_TAB, tab)
        if (month != null) intent.putExtra(MainActivity.EXTRA_MONTH, month)
        val open = PendingIntent.getActivity(
            ctx, if (month != null) 20 else if (tab >= 0) 10 + tab else 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(0xFFD71921.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (channel == CH_DUES) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (_: SecurityException) { }
    }
}

/** Runs twice a day; each reminder stage fires once (3 days before, 1 day before, on the day, overdue). */
class DueWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.container
        val canReadSms = ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        if (canReadSms) runCatching { container.ledger.syncRecent(applicationContext.contentResolver) }
        container.dues.sendDueReminders()
        container.statements.sendMonthlySummary()
        container.statements.sendMonthlyReminder()
        DuesWidget.refresh(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "dues", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DueWorker>(12, TimeUnit.HOURS).build(),
            )
        }
    }
}
