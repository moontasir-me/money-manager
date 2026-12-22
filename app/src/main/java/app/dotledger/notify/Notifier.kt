package app.dotledger.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.dotledger.container
import app.dotledger.widget.DuesWidget
import app.dotledger.MainActivity
import app.dotledger.R
import java.util.concurrent.TimeUnit

enum class NoticeTone(val color:Int) {
    URGENT(0xFFD71921.toInt()), WARNING(0xFFB77C20.toInt()), SUCCESS(0xFF28705C.toInt()), NEUTRAL(0xFF6E6E6E.toInt())
}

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

    private fun appOpAllowed(ctx:Context):Boolean {
        if(Build.VERSION.SDK_INT<33) return true
        val op=android.app.AppOpsManager.permissionToOp(Manifest.permission.POST_NOTIFICATIONS) ?: return true
        val mode=ctx.getSystemService(android.app.AppOpsManager::class.java).unsafeCheckOpNoThrow(op,android.os.Process.myUid(),ctx.packageName)
        return mode==android.app.AppOpsManager.MODE_ALLOWED || mode==android.app.AppOpsManager.MODE_DEFAULT
    }
    fun allowed(ctx: Context) = appOpAllowed(ctx) && NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun reminder(ctx: Context, id: Long, title: String, text: String, urgent:Boolean=true) =
        post(ctx,CH_DUES,(10_000+id).toInt(),title,text,tone=if(urgent)NoticeTone.URGENT else NoticeTone.WARNING)
    /** Use the same ID as posting; cancellation also works when notification permission is off. */
    fun cancelReminder(ctx: Context, id: Long) {
        NotificationManagerCompat.from(ctx).cancel((10_000 + id).toInt())
    }

    /** One notification per provider, so the bKash and IDLC SMS of one installment don't stack. */
    fun dps(ctx: Context, provider: String, title: String, text: String) =
        post(ctx, CH_ACTIVITY, 400_000 + (provider.hashCode() and 0xFFFF), title, text,tone=NoticeTone.SUCCESS)

    fun activity(ctx: Context, title: String, text: String,tone:NoticeTone=NoticeTone.NEUTRAL) =
        post(ctx, CH_ACTIVITY, (System.currentTimeMillis() % 100_000).toInt() + 200_000, title, text,tone=tone)

    fun lowBalance(ctx:Context,account:app.dotledger.model.Account,amount:Long,limit:Long)=
        post(ctx,CH_DUES,500000+account.ordinal,"${account.label} low balance · ৳${app.dotledger.ui.Fmt.money(amount)}",
            "Below your ৳${app.dotledger.ui.Fmt.money(limit)} limit. Open Ledger to review.",tone=NoticeTone.URGENT)

    /** Payments found in the inbox that the live receiver never delivered. */
    fun caught(ctx: Context, lines: List<String>) = post(
        ctx, CH_ACTIVITY, 300_002, if (lines.size == 1) "Missed SMS added" else "${lines.size} missed SMS added",
        lines.takeLast(5).joinToString("\n"), tone = NoticeTone.SUCCESS,
    )

    /** Payment-like messages the parser could not read. */
    fun unread(ctx: Context, count: Int) = post(
        ctx, CH_DUES, 300_003, if (count == 1) "A payment SMS wasn't read" else "$count payment SMS weren't read",
        "Not recorded yet. See Settings → Not understood.", tab = MainActivity.TAB_SETUP, tone = NoticeTone.WARNING,
    )

    /** Opens that month's detail. */
    fun summary(ctx: Context, month: java.time.YearMonth, title: String, text: String) =
        post(ctx, CH_ACTIVITY, 300_001, title, text, tab = MainActivity.TAB_STATS, month = month.toString())

    /** Opens the Stats tab, where statements are uploaded. */
    fun statement(ctx: Context, title: String, text: String) = post(ctx, CH_DUES, 300_000, title, text, tab = MainActivity.TAB_STATS,tone=NoticeTone.WARNING)

    private fun post(ctx: Context, channel: String, id: Int, title: String, text: String, tab: Int = -1, month: String? = null,tone:NoticeTone=NoticeTone.NEUTRAL): Boolean {
        if (!allowed(ctx)) return false
        if (ctx.getSystemService(NotificationManager::class.java).getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return false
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
            .setColor(tone.color)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (channel == CH_DUES) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        return try { NotificationManagerCompat.from(ctx).notify(id, n); true } catch (_: SecurityException) { false }
    }
}

/** Runs every few hours; each reminder stage fires once (3 days before, 1 day before, on the day, overdue). */
class DueWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.container
        catchUp(applicationContext)
        container.ledger.checkAlerts()
        container.dues.sendDueReminders()
        container.statements.sendMonthlySummary()
        container.statements.sendMonthlyReminder()
        DuesWidget.refresh(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "dues", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<DueWorker>(4, TimeUnit.HOURS).build(),
            )
        }
    }
}

/** Adds inbox SMS the live receiver missed, so a reminder is never sent for something already paid. */
suspend fun catchUp(ctx: Context) {
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return
    runCatching { ctx.container.ledger.syncRecent(ctx.contentResolver, announce = true) }
}

/**
 * Woken by Android when the SMS inbox changes, even if the live broadcast never reached the app.
 * The delay lets the live receiver record the message first.
 */
class InboxWatcher(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try {
            catchUp(applicationContext)
            runCatching { applicationContext.container.ledger.checkAlerts() }
            runCatching { applicationContext.container.dues.sendDueReminders() }
        } finally {
            // Content triggers fire once; queue the next one behind this run.
            watch(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        return Result.success()
    }

    companion object {
        fun watch(ctx: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
            val inboxChanged = Constraints.Builder()
                .addContentUriTrigger(Telephony.Sms.CONTENT_URI, true)
                .setTriggerContentUpdateDelay(20, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(2, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "inbox", policy, OneTimeWorkRequestBuilder<InboxWatcher>().setConstraints(inboxChanged).build(),
            )
        }
    }
}
