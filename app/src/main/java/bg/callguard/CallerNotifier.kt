package bg.callguard

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * A heads-up notification "Call from Austria" while the phone rings. The channel has high importance
 * so it shows on top, but no sound or vibration: the phone is already ringing. Without READ_PHONE_STATE
 * we cannot tell when the call ended, so the notification times out after [TIMEOUT_MS] and is removed
 * on the next incoming call ([cancel]). There is only one: a new one replaces the old one.
 */
object CallerNotifier {

    private const val CHANNEL = "caller_country"
    private const val ID = 1
    private const val TIMEOUT_MS = 45_000L

    /**
     * Notifications are allowed: Android 13+ needs POST_NOTIFICATIONS, and the user can also turn
     * off all of the app's notifications or just this channel.
     */
    fun canPost(context: Context): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val nm = manager(context)
        val channelOff = nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        return granted && nm.areNotificationsEnabled() && !channelOff
    }

    fun show(context: Context, number: String, notice: CallerNotice) {
        // The service has no Activity, so the app's language is applied here.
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
            MainActivity.openHome(ctx),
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
            // Nothing to do; the notification times out by itself anyway.
        }
    }

    private fun ensureChannel(ctx: Context, nm: NotificationManager) {
        val channel = NotificationChannel(CHANNEL, ctx.getString(R.string.notice_channel), NotificationManager.IMPORTANCE_HIGH)
        channel.description = ctx.getString(R.string.notice_channel_desc)
        channel.setSound(null, null)
        channel.enableVibration(false)
        // If the channel already exists, the system updates only its name and description (in the current language).
        nm.createNotificationChannel(channel)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
