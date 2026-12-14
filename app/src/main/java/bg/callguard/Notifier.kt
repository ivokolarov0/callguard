package bg.callguard

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/**
 * Notifications for blocked calls: one per call or one summary a day.
 * Both are silent (no sound or vibration). No WorkManager: the summary is an inexact
 * AlarmManager alarm that is rescheduled after a reboot.
 */
object Notifier {

    private const val TAG = "CallGuard"
    private const val CH_CALLS = "blocked_calls"
    private const val CH_SUMMARY = "daily_summary"
    // id 1 belongs to CallerNotifier, which removes it on every incoming call: these ids must differ.
    private const val ID_SUMMARY = 10
    /** Call notifications share one id and differ by tag (the number), so they do not collide. */
    private const val ID_CALL = 11
    private const val ACTION_ALLOW = "bg.callguard.ALLOW"
    private const val ACTION_SUMMARY = "bg.callguard.SUMMARY"
    private const val EXTRA_PATTERN = "pattern"
    private const val EXTRA_TAG = "tag"
    private const val SUMMARY_WINDOW_MS = 15 * 60 * 1000L

    /** Android 13+ needs a permission; earlier, notifications can only be turned off in settings. */
    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return manager(context).areNotificationsEnabled()
    }

    /** A notification for one blocked call, with an "Allow this number" button if the number is not hidden. */
    /** With [BlockAction.SILENCE] the call still rings silently and can be answered, so it says "Silenced". */
    fun blockedCall(context: Context, number: String, reason: String, home: Country, action: BlockAction) {
        if (!canPost(context)) return
        val ctx = Lang.wrap(context)
        createChannels(ctx)
        val hidden = Texts.isHidden(number)
        // The same number replaces its previous notification instead of piling up new ones.
        val tag = if (hidden) "" else number
        val builder = Notification.Builder(ctx, CH_CALLS)
            .setSmallIcon(R.drawable.ic_shield_check)
            .setColor(ctx.getColor(R.color.primary))
            .setContentTitle(
                ctx.getString(
                    when (action) {
                        BlockAction.REJECT -> R.string.notify_call_title
                        BlockAction.SILENCE -> R.string.notify_call_title_silenced
                    },
                    if (hidden) ctx.getString(R.string.hidden_number) else number,
                ),
            )
            .setContentText(Texts.logReason(ctx, reason, home))
            .setCategory(Notification.CATEGORY_STATUS)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setAutoCancel(true)
            .setContentIntent(openLog(ctx))
        // A number silenced by a schedule would not ring from the whitelist either, so the button would only confuse.
        val pattern = if (hidden || reason == Reason.SCHEDULE_SILENCED.name) null else NumberRules.listPattern(number, home)
        if (pattern != null) {
            // Different data make the PendingIntents distinct, so the buttons do not interfere.
            val allow = Intent(ctx, NotifyReceiver::class.java)
                .setAction(ACTION_ALLOW)
                .setData(Uri.fromParts("callguard", pattern, null))
                .putExtra(EXTRA_PATTERN, pattern)
                .putExtra(EXTRA_TAG, tag)
            val pi = PendingIntent.getBroadcast(ctx, 0, allow, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(Notification.Action.Builder(null, ctx.getString(R.string.notify_allow), pi).build())
        }
        post(ctx, tag, ID_CALL, builder.build())
    }

    /** The summary; not shown if no calls were blocked since the previous one. */
    fun dailySummary(context: Context) {
        val summary = Store(context).takeSummary()
        if (summary.count == 0L || !canPost(context)) return
        val ctx = Lang.wrap(context)
        createChannels(ctx)
        val n = summary.count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val locale = Texts.locale(ctx)
        val since = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale).format(Date(summary.since))
        val notification = Notification.Builder(ctx, CH_SUMMARY)
            .setSmallIcon(R.drawable.ic_shield_check)
            .setColor(ctx.getColor(R.color.primary))
            .setContentTitle(ctx.resources.getQuantityString(R.plurals.blocked_count, n, n))
            .setContentText(ctx.getString(R.string.notify_summary_text, since))
            .setCategory(Notification.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openLog(ctx))
            .build()
        post(ctx, null, ID_SUMMARY, notification)
    }

    /**
     * Schedules (or removes) the summary alarm according to the settings. It is called on every launch,
     * after a reboot and a time change, so it does not postpone an already scheduled alarm: otherwise
     * opening the app at 20:05 would move the 20:00 summary to tomorrow.
     */
    fun schedule(context: Context) {
        val store = Store(context)
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = summaryIntent(context)
        if (store.notifyMode != NotifyMode.DAILY) {
            alarms.cancel(pi)
            store.summaryNext = 0
            return
        }
        val at = plan(store.summaryNext, store.summaryMinutes, System.currentTimeMillis())
        store.summaryNext = at
        // An inexact alarm in a 15-minute window: it needs no exact alarm permission. Without a window
        // (setAndAllowWhileIdle) the system defers it by up to an hour.
        alarms.setWindow(AlarmManager.RTC_WAKEUP, at, SUMMARY_WINDOW_MS, pi)
    }

    /**
     * When the alarm should fire. An already scheduled [planned] stays if it is for the chosen time; if it
     * passed without firing (the phone was off, the app stopped), the summary is shown right away.
     * Otherwise: the next time at [minutes].
     */
    fun plan(planned: Long, minutes: Int, now: Long): Long {
        if (planned > 0 && minutesOfDay(planned) == minutes) {
            // Within its window the alarm stays unchanged, so the window does not start over.
            return if (now < planned + SUMMARY_WINDOW_MS) planned else now
        }
        return nextTime(minutes, now)
    }

    private fun minutesOfDay(time: Long): Int {
        val c = Calendar.getInstance().apply { timeInMillis = time }
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    /** The next moment at [minutes] since midnight, strictly after [now]. */
    fun nextTime(minutes: Int, now: Long): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    private fun summaryIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, NotifyReceiver::class.java).setAction(ACTION_SUMMARY),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openLog(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        // Its own identifier, so it does not share a PendingIntent with MainActivity.openHome (see there).
        Intent(context, MainActivity::class.java)
            .setIdentifier("log")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_SHOW_LOG, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Channel names follow the app's language, so they are updated with every notification. */
    private fun createChannels(ctx: Context) {
        val calls = NotificationChannel(CH_CALLS, ctx.getString(R.string.channel_calls), NotificationManager.IMPORTANCE_LOW)
        val summary = NotificationChannel(CH_SUMMARY, ctx.getString(R.string.channel_summary), NotificationManager.IMPORTANCE_LOW)
        for (ch in listOf(calls, summary)) {
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.setShowBadge(false)
        }
        manager(ctx).createNotificationChannels(listOf(calls, summary))
    }

    private fun post(ctx: Context, tag: String?, id: Int, notification: Notification) {
        try {
            manager(ctx).notify(tag, id, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "no permission to post a notification", e)
        }
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** The "Always allow" button from the notification, and the summary alarm. */
    class NotifyReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_ALLOW -> {
                    val pattern = intent.getStringExtra(EXTRA_PATTERN) ?: return
                    // "Always allow": a permanent entry, even if the number was blocked temporarily.
                    Store(context).addToList(true, pattern)
                    manager(context).cancel(intent.getStringExtra(EXTRA_TAG), ID_CALL)
                    val ctx = Lang.wrap(context)
                    Toast.makeText(ctx, ctx.getString(R.string.list_added_allow, pattern), Toast.LENGTH_SHORT).show()
                }
                ACTION_SUMMARY -> {
                    // Reading the log is I/O: do it on a background thread while the receiver is alive.
                    val pending = goAsync()
                    Thread {
                        try {
                            dailySummary(context)
                        } catch (e: Exception) {
                            Log.w(TAG, "daily summary failed", e)
                        } finally {
                            // This alarm fired: the next one is for tomorrow.
                            Store(context).summaryNext = 0
                            schedule(context)
                            pending.finish()
                        }
                    }.start()
                }
            }
        }
    }

    /**
     * After a reboot, an update or a time change, alarms are lost or shifted: reschedule them.
     * This also applies to the widget's alarm, and a time change can also change the day of "blocked today".
     */
    class RescheduleReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED -> {
                    schedule(context)
                    ProtectionWidget.update(context)
                    val pending = goAsync()
                    ProtectionWidget.whenDone { pending.finish() }
                }
            }
        }
    }
}
