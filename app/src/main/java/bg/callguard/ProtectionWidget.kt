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
 * Уиджетът на началния екран: дали защитата е включена, колко обаждания са блокирани днес и бутон
 * за пауза за час или за включване отново. Опреснява се при всяка смяна ([update]), а в полунощ, в
 * края на паузата и поне веднъж на час с аларма, която не буди телефона: уиджетът се вижда чак
 * когато екранът светне.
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
     * Бутонът и алармата. Отделно от [ProtectionWidget], което е exported заради системата: иначе
     * всяко приложение би могло да спре защитата.
     *
     * Бутонът носи действието, което показва, а не "превключи": уиджетът може да е остарял (алармата
     * за края на паузата закъснява), и тогава "Включи" не бива да пуска нова пауза. Без ролята
     * паузата няма смисъл: само опресняваме, за да се види "Настрой".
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

        /** Една нишка: опресняванията вървят по ред и последното показва последното състояние. */
        private val io = Executors.newSingleThreadExecutor()

        /** Статистиката се чете от файл, затова във фонова нишка. Без добавени уиджети не прави нищо. */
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

        /** [done] се изпълнява след вече поисканите опреснявания: за goAsync() на приемниците. */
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
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(android.R.id.background, open)
            // Без ролята паузата няма смисъл: бутонът отваря приложението, където се настройва.
            views.setOnClickPendingIntent(
                R.id.widgetButton,
                when {
                    !role -> open
                    on -> actionIntent(context, ACTION_PAUSE)
                    else -> actionIntent(context, ACTION_RESUME)
                },
            )
            manager.updateAppWidget(ids, views)

            // Броят "днес" започва отначало в полунощ, а паузата свършва сама: тогава уиджетът се опреснява.
            // И поне веднъж на час: ролята може да се отнеме от настройките (друго приложение за спам),
            // а за това системата не съобщава. Алармата не буди телефона, затова не харчи батерия.
            val now = System.currentTimeMillis()
            var next = minOf(Notifier.nextTime(0, now), now + ROLE_CHECK_MS)
            if (until in (now + 1) until Protection.FOREVER) next = minOf(next, until)
            alarms?.set(AlarmManager.RTC, next, refreshIntent(context))
        }

        /** Различните action-и правят PendingIntent-ите различни. */
        private fun actionIntent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, ActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun refreshIntent(context: Context): PendingIntent = actionIntent(context, ACTION_REFRESH)
    }
}
