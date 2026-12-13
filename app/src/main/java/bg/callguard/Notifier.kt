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
 * Известията за блокирани обаждания: по едно за всяко обаждане или едно обобщение на ден.
 * И двете са тихи (без звук и вибрация). Без WorkManager: обобщението е неточна аларма
 * на AlarmManager, която се насрочва наново след рестарт.
 */
object Notifier {

    private const val TAG = "CallGuard"
    private const val CH_CALLS = "blocked_calls"
    private const val CH_SUMMARY = "daily_summary"
    // id 1 е на CallerNotifier, който го маха при всяко входящо обаждане: тези id трябва да са различни.
    private const val ID_SUMMARY = 10
    /** Известията за обаждания имат едно id и се различават по tag (номера), за да няма сблъсъци. */
    private const val ID_CALL = 11
    private const val ACTION_ALLOW = "bg.callguard.ALLOW"
    private const val ACTION_SUMMARY = "bg.callguard.SUMMARY"
    private const val EXTRA_PATTERN = "pattern"
    private const val EXTRA_TAG = "tag"
    private const val SUMMARY_WINDOW_MS = 15 * 60 * 1000L

    /** На Android 13+ трябва разрешение; по-рано известията може да са спрени само от настройките. */
    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return manager(context).areNotificationsEnabled()
    }

    /** Известие за едно блокирано обаждане, с бутон "Пускай този номер", ако номерът не е скрит. */
    /** При [BlockAction.SILENCE] обаждането още звъни тихо и може да се вдигне, затова пише "Заглушен". */
    fun blockedCall(context: Context, number: String, reason: String, home: Country, action: BlockAction) {
        if (!canPost(context)) return
        val ctx = Lang.wrap(context)
        createChannels(ctx)
        val hidden = Texts.isHidden(number)
        // Същият номер замества предишното си известие, вместо да трупа нови.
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
        // Заглушен от графика номер не би звъннал и от белия списък, затова бутонът само би объркал.
        val pattern = if (hidden || reason == Reason.SCHEDULE_SILENCED.name) null else NumberRules.listPattern(number, home)
        if (pattern != null) {
            // Различните data правят PendingIntent-ите различни, затова бутоните не си пречат.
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

    /** Обобщението; не се показва, ако от предишното насам няма блокирани обаждания. */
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
     * Насрочва (или маха) алармата за обобщението според настройките. Вика се при всяко отваряне,
     * след рестарт и смяна на часа, затова не отлага вече насрочена аларма: иначе отваряне на
     * приложението в 20:05 би преместило обобщението от 20:00 за утре.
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
        // Неточна аларма в прозорец от 15 минути: не иска разрешение за точни аларми. Без прозорец
        // (setAndAllowWhileIdle) системата я отлага с до час.
        alarms.setWindow(AlarmManager.RTC_WAKEUP, at, SUMMARY_WINDOW_MS, pi)
    }

    /**
     * Кога да звънне алармата. Вече насрочената [planned] остава, ако е за избрания час; ако е минала,
     * без да е звъннала (телефонът е бил изключен, приложението спряно), обобщението се показва веднага.
     * Иначе: следващият път с час [minutes].
     */
    fun plan(planned: Long, minutes: Int, now: Long): Long {
        if (planned > 0 && minutesOfDay(planned) == minutes) {
            // В прозореца си алармата остава непроменена, за да не започне прозорецът отначало.
            return if (now < planned + SUMMARY_WINDOW_MS) planned else now
        }
        return nextTime(minutes, now)
    }

    private fun minutesOfDay(time: Long): Int {
        val c = Calendar.getInstance().apply { timeInMillis = time }
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    /** Следващият момент с час [minutes] от полунощ, строго след [now]. */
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
        // Свой идентификатор, за да не споделя PendingIntent с MainActivity.openHome (виж там).
        Intent(context, MainActivity::class.java)
            .setIdentifier("log")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_SHOW_LOG, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Имената на каналите следват езика на приложението, затова се обновяват при всяко известие. */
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

    /** Бутонът "Пускай винаги" от известието и алармата за обобщението. */
    class NotifyReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_ALLOW -> {
                    val pattern = intent.getStringExtra(EXTRA_PATTERN) ?: return
                    // "Пускай винаги": постоянен запис, дори ако номерът е бил блокиран временно.
                    Store(context).addToList(true, pattern)
                    manager(context).cancel(intent.getStringExtra(EXTRA_TAG), ID_CALL)
                    val ctx = Lang.wrap(context)
                    Toast.makeText(ctx, ctx.getString(R.string.list_added_allow, pattern), Toast.LENGTH_SHORT).show()
                }
                ACTION_SUMMARY -> {
                    // Четенето на лога е I/O: правим го във фонова нишка, докато приемникът е жив.
                    val pending = goAsync()
                    Thread {
                        try {
                            dailySummary(context)
                        } catch (e: Exception) {
                            Log.w(TAG, "daily summary failed", e)
                        } finally {
                            // Тази аларма звънна: следващата е за утре.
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
     * След рестарт, обновяване или смяна на часа алармите се губят или изместват: насрочваме наново.
     * Това важи и за алармата на уиджета, а с часа може да се смени и денят на "блокирани днес".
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
