package bg.callguard

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.text.format.DateFormat
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The "Home" tab: the state of protection and the pause, and your lists ([ListsSection]). The count of
 * blocked calls on the card opens their list in "Recent" ([RecentTab]).
 */
class HomeTab(private val a: MainActivity) {

    private val store = a.store
    private val statusCard: View = a.findViewById(R.id.statusCard)
    private val statusIcon: ImageView = a.findViewById(R.id.statusIcon)
    private val statusTitle: TextView = a.findViewById(R.id.statusTitle)
    private val statusText: TextView = a.findViewById(R.id.statusText)
    private val enableButton: Button = a.findViewById(R.id.enableButton)
    private val pauseButton: Button = a.findViewById(R.id.pauseButton)
    private val blockedCount: TextView = a.findViewById(R.id.blockedCount)
    private var logListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var pauseListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /** The one-hour pause ends by itself, without a settings write: the card is refreshed from here then. */
    private val pauseEnded = Runnable { a.pauseChanged() }
    /** Schedules start and end without a settings write: while the screen is open, we check every minute. */
    private val scheduleTick = Runnable { a.scheduleTick() }
    /** A change of time or time zone can turn a schedule on or off. */
    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = a.scheduleTick()
    }

    init {
        // Without the role the button requests it; with it (then only visible while paused) it turns protection back on.
        enableButton.setOnClickListener { if (a.hasRole()) Protection.resume(a) else a.requestRole() }
        pauseButton.setOnClickListener { choosePause() }
        blockedCount.setOnClickListener { a.showBlockedCalls() }
    }

    fun onResume() {
        refreshStatus()
        refreshCount()
        logListener = store.onLogChanged { refreshCount() }
        pauseListener = store.onPauseChanged { a.pauseChanged() }
        a.registerReceiver(timeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
    }

    fun onPause() {
        logListener?.let { store.removeListener(it) }
        logListener = null
        pauseListener?.let { store.removeListener(it) }
        pauseListener = null
        statusCard.removeCallbacks(pauseEnded)
        statusCard.removeCallbacks(scheduleTick)
        a.unregisterReceiver(timeReceiver)
    }

    // --- Status ----------------------------------------------------------------------------

    fun refreshStatus() {
        // Protection works as long as CallGuard holds the role: the lists and hidden numbers do not depend on the country filter.
        val role = a.hasRole()
        val until = if (role) store.pausedUntil else 0L
        val on = role && until == 0L
        val schedules = store.schedules
        val schedule = if (on) Schedules.shown(Schedules.active(schedules, LocalDateTime.now())) else null
        val fg = a.getColor(if (on) R.color.on_primary_container else R.color.on_warning_container)
        statusCard.setBackgroundResource(if (on) R.drawable.bg_status_on else R.drawable.bg_status_off)
        statusIcon.setImageResource(if (on) R.drawable.ic_shield_check else R.drawable.ic_shield_alert)
        statusIcon.imageTintList = ColorStateList.valueOf(if (on) a.getColor(R.color.primary) else fg)
        statusTitle.setTextColor(fg)
        statusText.setTextColor(fg)
        blockedCount.setTextColor(fg)
        statusTitle.setText(
            when {
                !role -> R.string.status_off_title
                schedule != null -> R.string.status_schedule_title
                on -> R.string.status_on_title
                else -> R.string.status_paused_title
            },
        )
        statusText.text = when {
            !role -> a.getString(R.string.status_off_text)
            schedule != null -> scheduleStatus(schedules, schedule.mode)
            on -> a.getString(R.string.status_on_text)
            until == Protection.FOREVER -> a.getString(R.string.status_paused_text)
            else -> a.getString(R.string.status_paused_until, Protection.time(a, until))
        }
        enableButton.setText(if (role) R.string.resume else R.string.enable)
        enableButton.visibility = if (on) View.GONE else View.VISIBLE
        pauseButton.visibility = if (on) View.VISIBLE else View.GONE
        statusCard.removeCallbacks(pauseEnded)
        if (until != 0L && until != Protection.FOREVER) {
            statusCard.postDelayed(pauseEnded, (until - System.currentTimeMillis()).coerceAtLeast(0) + 500)
        }
        statusCard.removeCallbacks(scheduleTick)
        if (schedules.isNotEmpty()) {
            // Just after the start of the next minute: schedules are accurate to the minute.
            val now = System.currentTimeMillis()
            statusCard.postDelayed(scheduleTick, MINUTE_MS - now % MINUTE_MS + 500)
        }
    }

    /**
     * "Until 07:00 only … ring" with the mode's real end: for a whole day or back-to-back schedules it
     * is not the end of a single schedule. On another day, with the day ("Until Mon 00:00"); if it never ends, no time.
     */
    private fun scheduleStatus(schedules: List<Schedule>, mode: ScheduleMode): String {
        val now = LocalDateTime.now()
        val until = Schedules.activeUntil(schedules, mode, now)
            ?: return a.getString(
                when (mode) {
                    ScheduleMode.LIST_AND_CONTACTS -> R.string.status_schedule_contacts_always
                    ScheduleMode.ALLOWED_LIST -> R.string.status_schedule_allowed_always
                    ScheduleMode.SILENCE_ALL -> R.string.status_schedule_silence_always
                },
            )
        val time = if (until.toLocalDate() == now.toLocalDate()) {
            formatTime(a, until.hour * 60 + until.minute)
        } else {
            // A skeleton with the day and time in the phone's format (12/24 hours).
            val skeleton = "EEE" + if (DateFormat.is24HourFormat(a)) "Hmm" else "hmm"
            until.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(a.appLocale(), skeleton), a.appLocale()))
        }
        return a.getString(
            when (mode) {
                ScheduleMode.LIST_AND_CONTACTS -> R.string.status_schedule_contacts
                ScheduleMode.ALLOWED_LIST -> R.string.status_schedule_allowed
                ScheduleMode.SILENCE_ALL -> R.string.status_schedule_silence
            },
            time,
        )
    }

    private fun choosePause() {
        val labels = arrayOf(a.getString(R.string.pause_hour), a.getString(R.string.pause_forever))
        AlertDialog.Builder(a)
            .setTitle(R.string.pause_title)
            .setItems(labels) { _, which ->
                val until = if (which == 0) System.currentTimeMillis() + Protection.QUICK_PAUSE_MS else Protection.FOREVER
                // The screen is refreshed by the pause listener (onResume), as with "Turn back on".
                Protection.pause(a, until)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Blocked count ---------------------------------------------------------------------

    /** "12 calls blocked ›": the total counter is read on a background thread. */
    private fun refreshCount() {
        a.load({ store.totalBlocked() }) { total ->
            blockedCount.text = if (total == 0L) {
                a.getString(R.string.log_empty)
            } else {
                val n = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                a.resources.getQuantityString(R.plurals.blocked_count, n, n)
            } + " ›"
            // TalkBack says where a tap leads, not just the count.
            blockedCount.contentDescription = a.getString(R.string.blocked_count_open, blockedCount.text.removeSuffix(" ›"))
        }
    }

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}
