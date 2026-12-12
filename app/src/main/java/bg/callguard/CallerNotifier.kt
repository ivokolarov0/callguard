package bg.callguard

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Изскачащо известие "Обаждане от Австрия", докато телефонът звъни. Каналът е с висока важност,
 * за да се показва отгоре, но без звук и вибрация: телефонът вече звъни. Без READ_PHONE_STATE не
 * разбираме кога обаждането е свършило, затова известието изтича само след [TIMEOUT_MS] и се маха
 * при следващото входящо обаждане ([cancel]). Известието е едно: новото заменя старото.
 */
object CallerNotifier {

    private const val CHANNEL = "caller_country"
    private const val ID = 1
    private const val TIMEOUT_MS = 45_000L

    /**
     * Известията са разрешени: на Android 13+ трябва POST_NOTIFICATIONS, а и потребителят може да
     * спре всички известия на приложението или само този канал.
     */
    fun canPost(context: Context): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val nm = manager(context)
        val channelOff = nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        return granted && nm.areNotificationsEnabled() && !channelOff
    }

    fun show(context: Context, number: String, notice: CallerNotice) {
        // Услугата няма Activity, затова езикът на приложението се прилага тук.
        val ctx = Lang.wrap(context)
        val nm = manager(ctx)
        ensureChannel(ctx, nm)
        val locale = ctx.resources.configuration.locales[0]
        val title = ctx.getString(
            R.string.notice_title,
            "${Countries.flag(notice.country.iso)} ${Countries.name(notice.country, locale)}",
        )
        val detail = ctx.getString(if (notice.allowedList) R.string.notice_allowed else R.string.notice_not_listed)
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield_check)
            .setContentTitle(title)
            .setContentText(if (number.isBlank()) detail else "$number · $detail")
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MS)
            .setShowWhen(true)
            .build()
        nm.notify(ID, notification)
    }

    fun cancel(context: Context) {
        try {
            manager(context).cancel(ID)
        } catch (e: Exception) {
            // Няма какво да се направи; известието така или иначе изтича само.
        }
    }

    private fun ensureChannel(ctx: Context, nm: NotificationManager) {
        val channel = NotificationChannel(CHANNEL, ctx.getString(R.string.notice_channel), NotificationManager.IMPORTANCE_HIGH)
        channel.description = ctx.getString(R.string.notice_channel_desc)
        channel.setSound(null, null)
        channel.enableVibration(false)
        // Ако каналът вече съществува, системата обновява само името и описанието (на текущия език).
        nm.createNotificationChannel(channel)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
