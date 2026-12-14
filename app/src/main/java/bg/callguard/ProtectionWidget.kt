package bg.callguard

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import java.util.concurrent.Executors

/**
 * The home screen widget: whether protection is on, how many calls were blocked today, and a button
 * to pause for an hour or turn it back on. It refreshes on every change ([update]), and at midnight, at
 * the end of a pause and at least once an hour via an alarm that does not wake the phone: the widget is
 * only seen once the screen turns on.
 */
class ProtectionWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        update(context)
        whenDone { pending.finish() }
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(refreshIntent(context))
    }

    /**
     * The button and the alarm. Separate from [ProtectionWidget], which is exported for the system:
     * otherwise any app could pause protection.
     *
     * The button carries the action it shows, not "toggle": the widget may be stale (the alarm for the
     * end of the pause runs late), and then "Turn on" must not start a new pause. Without the role a
     * pause makes no sense: we only refresh, so "Set up" shows.
     */
    class ActionReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PAUSE -> if (Protection.hasRole(context)) Protection.quickPause(context) else update(context)
                ACTION_RESUME -> Protection.resume(context)
                ACTION_REFRESH -> update(context)
                else -> return
            }
            val pending = goAsync()
            whenDone { pending.finish() }
        }
    }

    companion object {
        private const val TAG = "CallGuard"
        private const val ACTION_PAUSE = "bg.callguard.WIDGET_PAUSE"
        private const val ACTION_RESUME = "bg.callguard.WIDGET_RESUME"
        private const val ACTION_REFRESH = "bg.callguard.WIDGET_REFRESH"
        private const val ROLE_CHECK_MS = 60 * 60 * 1000L

        /** One thread: refreshes run in order and the last one shows the latest state. */
        private val io = Executors.newSingleThreadExecutor()

        /** The statistics are read from a file, so on a background thread. Does nothing if no widgets are added. */
        fun update(context: Context) {
            val app = context.applicationContext
            io.execute {
                try {
                    render(app)
                } catch (e: Exception) {
                    Log.w(TAG, "could not update the widget", e)
                }
            }
        }

        /** [done] runs after the refreshes already requested: for the receivers' goAsync(). */
        fun whenDone(done: () -> Unit) = io.execute(done)

        private fun render(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ProtectionWidget::class.java))
            val alarms = context.getSystemService(AlarmManager::class.java)
            if (ids.isEmpty()) {
                alarms?.cancel(refreshIntent(context))
                return
            }
            val ctx = Lang.wrap(context)
            val store = Store(context)
            val role = Protection.hasRole(context)
            val until = if (role) store.pausedUntil else 0L
            val on = role && until == 0L
            val today = store.blockedToday()
            val fg = ctx.getColor(if (on) R.color.on_primary_container else R.color.on_warning_container)

            val views = RemoteViews(context.packageName, R.layout.widget_protection)
            views.setInt(android.R.id.background, "setBackgroundResource", if (on) R.drawable.bg_status_on else R.drawable.bg_status_off)
            views.setImageViewResource(R.id.widgetIcon, if (on) R.drawable.ic_shield_check else R.drawable.ic_shield_alert)
            views.setInt(R.id.widgetIcon, "setColorFilter", if (on) ctx.getColor(R.color.primary) else fg)
            views.setTextColor(R.id.widgetTitle, fg)
            views.setTextColor(R.id.widgetDetail, fg)
            views.setTextViewText(
                R.id.widgetTitle,
                ctx.getString(
                    when {
                        !role -> R.string.status_off_title
                        on -> R.string.status_on_title
                        else -> R.string.status_paused_title
                    },
                ),
            )
            val count = ctx.resources.getQuantityString(R.plurals.blocked_today, today, today)
            views.setTextViewText(
                R.id.widgetDetail,
                when {
                    !role -> ctx.getString(R.string.widget_not_set_up)
                    until == Protection.FOREVER -> ctx.getString(R.string.widget_paused, count)
                    until != 0L -> ctx.getString(R.string.widget_paused_until, Protection.time(ctx, until), count)
                    else -> count
                },
            )
            views.setTextViewText(
                R.id.widgetButton,
                ctx.getString(
                    when {
                        !role -> R.string.widget_set_up
                        on -> R.string.pause
                        else -> R.string.widget_resume
                    },
                ),
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                MainActivity.openHome(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(android.R.id.background, open)
            // Without the role a pause makes no sense: the button opens the app, where it is set up.
            views.setOnClickPendingIntent(
                R.id.widgetButton,
                when {
                    !role -> open
                    on -> actionIntent(context, ACTION_PAUSE)
                    else -> actionIntent(context, ACTION_RESUME)
                },
            )
            manager.updateAppWidget(ids, views)

            // The "today" count starts over at midnight, and a pause ends by itself: the widget refreshes then.
            // And at least once an hour: the role can be taken away in settings (another spam app),
            // and the system does not report that. The alarm does not wake the phone, so it costs no battery.
            val now = System.currentTimeMillis()
            var next = minOf(Notifier.nextTime(0, now), now + ROLE_CHECK_MS)
            if (until in (now + 1) until Protection.FOREVER) next = minOf(next, until)
            alarms?.set(AlarmManager.RTC, next, refreshIntent(context))
        }

        /** Different actions make the PendingIntents distinct. */
        private fun actionIntent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, ActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun refreshIntent(context: Context): PendingIntent = actionIntent(context, ACTION_REFRESH)
    }
}
