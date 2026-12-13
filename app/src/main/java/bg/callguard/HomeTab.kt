package bg.callguard

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date

/** Раздел "Начало": състоянието на защитата и паузата, блокираните обаждания и статистиката. */
class HomeTab(private val a: MainActivity, savedInstanceState: Bundle?) {

    private val store = a.store
    private val page: ScrollView = a.findViewById(R.id.pageHome)
    private val statusCard: View = a.findViewById(R.id.statusCard)
    private val statusIcon: ImageView = a.findViewById(R.id.statusIcon)
    private val statusTitle: TextView = a.findViewById(R.id.statusTitle)
    private val statusText: TextView = a.findViewById(R.id.statusText)
    private val enableButton: Button = a.findViewById(R.id.enableButton)
    private val pauseButton: Button = a.findViewById(R.id.pauseButton)
    private val blockedCount: TextView = a.findViewById(R.id.blockedCount)
    private val logCard: View = a.findViewById(R.id.logCard)
    private val logEmpty: TextView = a.findViewById(R.id.logEmpty)
    private val logHint: TextView = a.findViewById(R.id.logHint)
    private val logBox: LinearLayout = a.findViewById(R.id.logBox)
    private val logMore: TextView = a.findViewById(R.id.logMore)
    private val resetStats: View = a.findViewById(R.id.resetStats)
    private val statsEmpty: TextView = a.findViewById(R.id.statsEmpty)
    private val statsContent: View = a.findViewById(R.id.statsContent)
    private val range7: TextView = a.findViewById(R.id.range7)
    private val range30: TextView = a.findViewById(R.id.range30)
    private val statsSummary: TextView = a.findViewById(R.id.statsSummary)
    private val statsChart: BarChartView = a.findViewById(R.id.statsChart)
    private val statsReasons: LinearLayout = a.findViewById(R.id.statsReasons)
    private val statsCountriesTitle: View = a.findViewById(R.id.statsCountriesTitle)
    private val statsCountries: LinearLayout = a.findViewById(R.id.statsCountries)
    private val statsNumbersTitle: View = a.findViewById(R.id.statsNumbersTitle)
    private val statsNumbers: LinearLayout = a.findViewById(R.id.statsNumbers)
    private val statsSince: TextView = a.findViewById(R.id.statsSince)
    private var stats: Stats? = null
    /** Последно прочетеният лог и общият брояч, за да се покажат наново при смяна на бележките. */
    private var log: Pair<List<Store.Entry>, Long>? = null
    private var statsDays = savedInstanceState?.getInt(STATE_STATS_DAYS, 7) ?: 7
    private var logListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var pauseListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /** Паузата за час свършва сама, без запис в настройките: тогава картата се опреснява оттук. */
    private val pauseEnded = Runnable { a.pauseChanged() }
    /** Графиците почват и свършват без запис в настройките: докато екранът е отворен, проверяваме всяка минута. */
    private val scheduleTick = Runnable { a.scheduleTick() }
    private val dateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            showStats()
            // Смяна на часа или часовата зона може да включи или изключи график.
            a.scheduleTick()
        }
    }
    private var scrollToLogPending = false

    init {
        // Без ролята бутонът я иска, а с нея (тогава се вижда само при пауза) включва защитата отново.
        enableButton.setOnClickListener { if (a.hasRole()) Protection.resume(a) else a.requestRole() }
        pauseButton.setOnClickListener { choosePause() }
        a.findViewById<View>(R.id.clearLog).setOnClickListener { confirmClear() }
        resetStats.setOnClickListener { confirmResetStats() }
        range7.setOnClickListener { setStatsRange(7) }
        range30.setOnClickListener { setStatsRange(30) }
    }

    fun onResume() {
        refreshStatus()
        refreshLog()
        logListener = store.onLogChanged { refreshLog() }
        pauseListener = store.onPauseChanged { a.pauseChanged() }
        // В полунощ (или при смяна на часа) графиката трябва да се премести с един ден.
        a.registerReceiver(dateReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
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
        a.unregisterReceiver(dateReceiver)
    }

    fun onSaveInstanceState(out: Bundle) {
        out.putInt(STATE_STATS_DAYS, statsDays)
    }

    // --- Състояние -------------------------------------------------------------------------

    fun refreshStatus() {
        // Защитата работи, щом CallGuard има ролята: списъците и скритите номера не зависят от филтъра по държава.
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
            // Малко след началото на следващата минута: графиците са с точност до минута.
            val now = System.currentTimeMillis()
            statusCard.postDelayed(scheduleTick, MINUTE_MS - now % MINUTE_MS + 500)
        }
    }

    /**
     * "До 07:00 звънят само…" с истинския край на режима: при цял ден или графици един след друг той
     * не е краят на един график. Ако е друг ден, с деня ("До пн 00:00"); ако не свършва, без час.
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
            // Скелет с деня и часа по формата на телефона (12/24 часа).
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
                // Екранът се опреснява от слушателя на паузата (onResume), както при "Включи отново".
                Protection.pause(a, until)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Блокирани обаждания ---------------------------------------------------------------

    /** Файловете се четат във фонова нишка; на екрана се показват само последните [LOG_ROWS] записа. */
    fun refreshLog() {
        a.load({ Triple(store.blocked(), store.totalBlocked(), store.stats()) }) { (entries, total, stats) ->
            log = entries to total
            showLog(entries, total)
            this.stats = stats
            showStats()
        }
    }

    /** Списъците са се сменили: бележките до обажданията идват от тях, а файлът не се чете наново. */
    fun listsChanged() {
        log?.let { (entries, total) -> showLog(entries, total) }
    }

    private fun showLog(entries: List<Store.Entry>, total: Long) {
        blockedCount.text = if (total == 0L) {
            a.getString(R.string.log_empty)
        } else {
            val n = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            a.resources.getQuantityString(R.plurals.blocked_count, n, n)
        }
        logEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        logHint.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        logMore.visibility = if (entries.size > LOG_ROWS) View.VISIBLE else View.GONE
        logMore.text = a.getString(R.string.log_more, LOG_ROWS, entries.size)

        val locale = a.appLocale()
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale)
        val home = a.home()
        val lists = store.lists()
        logBox.removeAllViews()
        for (e in entries.take(LOG_ROWS)) {
            val row = a.layoutInflater.inflate(R.layout.item_blocked, logBox, false)
            val hidden = Texts.isHidden(e.number)
            val time = format.format(Date(e.time))
            row.findViewById<TextView>(R.id.number).text = if (hidden) a.getString(R.string.hidden_number) else e.number
            // При скрит номер причината е същата като заглавието, затова показваме само часа. При
            // черния списък и бележката на записа, който го е блокирал: "В черния списък · Зъболекар · 14:05".
            val note = if (hidden) null else Reason.of(e.reason)?.let { NumberRules.listNote(e.number, it, home, lists, e.pattern) }
            row.findViewById<TextView>(R.id.detail).text =
                if (hidden) time else listOfNotNull(Texts.logReason(a, e.reason, home), note, time).joinToString(" · ")
            // Заглушен от графика номер не би звъннал и от белия списък: "Винаги пускай" само би объркало.
            val silenced = e.reason == Reason.SCHEDULE_SILENCED.name
            val pattern = if (hidden || silenced) null else NumberRules.listPattern(e.number, home)
            if (pattern != null) row.setOnClickListener { a.confirmAllow(pattern) }
            logBox.addView(row)
        }
        if (scrollToLogPending) {
            scrollToLogPending = false
            scrollToLog()
        }
    }

    /**
     * Известието отваря приложението на списъка с блокирани обаждания. Превъртаме, след като
     * [showLog] го е попълнил (onResume винаги идва след това): иначе списъкът още е празен.
     */
    fun scrollToLogWhenShown() {
        scrollToLogPending = true
    }

    private fun scrollToLog() {
        // Редовете току-що са добавени: превъртаме след следващото подреждане, когато височината е вярна.
        page.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                page.viewTreeObserver.removeOnGlobalLayoutListener(this)
                page.smoothScrollTo(0, logCard.top)
            }
        })
        page.requestLayout()
    }

    private fun confirmClear() {
        AlertDialog.Builder(a)
            .setTitle(R.string.log_clear_title)
            .setMessage(R.string.log_clear_text)
            .setPositiveButton(R.string.log_clear) { _, _ -> a.background { store.clear() } }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Статистика ------------------------------------------------------------------------

    private fun setStatsRange(days: Int) {
        statsDays = days
        showStats()
    }

    private fun showStats() {
        val stats = stats ?: return
        val locale = a.appLocale()
        val home = a.home()
        statsEmpty.visibility = if (stats.isEmpty()) View.VISIBLE else View.GONE
        statsContent.visibility = if (stats.isEmpty()) View.GONE else View.VISIBLE
        resetStats.visibility = if (stats.isEmpty()) View.GONE else View.VISIBLE
        val sinceFormat = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMyyyy"), locale)
        statsSince.text = a.getString(R.string.stats_since, sinceFormat.format(Date(stats.since)))
        statsSince.visibility = statsContent.visibility
        if (stats.isEmpty()) return

        for ((chip, days) in listOf(range7 to 7, range30 to 30)) {
            val selected = days == statsDays
            chip.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
            chip.setTextColor(a.getColor(if (selected) R.color.on_primary_container else R.color.on_surface_variant))
            chip.isSelected = selected
        }

        val today = Store.day(System.currentTimeMillis())
        val values = stats.lastDays(today, statsDays)
        val sum = values.sum()
        statsSummary.text = a.resources.getQuantityString(R.plurals.stats_last_days, sum, sum, statsDays)
        // 7 дни: денят от седмицата под всеки стълб. 30 дни: датата под всеки седми, като последният е днес.
        val labelFormat = DateTimeFormatter.ofPattern(
            DateFormat.getBestDateTimePattern(locale, if (statsDays <= 7) "EEE" else "dMMM"), locale,
        )
        val labels = values.indices.map { i ->
            val daysAgo = values.size - 1 - i
            if (statsDays <= 7 || daysAgo % 7 == 0) LocalDate.ofEpochDay(today - daysAgo).format(labelFormat) else null
        }
        statsChart.setData(values, labels, showValues = statsDays <= 7)
        statsChart.contentDescription = statsSummary.text

        fillStats(statsReasons, stats.topReasons()) { code ->
            Reason.of(code)?.let { Texts.reason(a, it, home) } ?: code
        }
        val countries = stats.topCountries(TOP_ROWS)
        statsCountriesTitle.visibility = if (countries.isEmpty()) View.GONE else View.VISIBLE
        fillStats(statsCountries, countries) { iso ->
            Countries.byIso(iso)?.let { "${Countries.flag(it.iso)} ${a.countryName(it)}" }
                ?: a.getString(R.string.stats_unknown_country)
        }
        val numbers = stats.topNumbers(TOP_ROWS)
        statsNumbersTitle.visibility = if (numbers.isEmpty()) View.GONE else View.VISIBLE
        fillStats(statsNumbers, numbers, onClick = { a.confirmAllow(it) }) { it }
    }

    private fun fillStats(
        box: LinearLayout,
        rows: List<Pair<String, Int>>,
        onClick: ((String) -> Unit)? = null,
        label: (String) -> String,
    ) {
        box.removeAllViews()
        for ((key, count) in rows) {
            val row = a.layoutInflater.inflate(R.layout.item_stat, box, false)
            row.findViewById<TextView>(R.id.label).text = label(key)
            row.findViewById<TextView>(R.id.count).text = count.toString()
            if (onClick != null) row.setOnClickListener { onClick(key) } else row.background = null
            box.addView(row)
        }
    }

    private fun confirmResetStats() {
        AlertDialog.Builder(a)
            .setTitle(R.string.stats_reset_title)
            .setMessage(R.string.stats_reset_text)
            .setPositiveButton(R.string.stats_reset) { _, _ ->
                a.background {
                    store.resetStats()
                    ProtectionWidget.update(a)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private companion object {
        const val LOG_ROWS = 50
        const val TOP_ROWS = 5
        const val STATE_STATS_DAYS = "stats_days"
        const val MINUTE_MS = 60_000L
    }
}
