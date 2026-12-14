package bg.callguard

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date

/**
 * The "Recent calls" tab: blocked calls, allowed calls (to block a number with one tap) and
 * statistics on blocked calls.
 */
class RecentTab(private val a: MainActivity, savedInstanceState: Bundle?) {

    private val store = a.store
    private val page: ScrollView = a.findViewById(R.id.pageRecent)

    private val logCard: View = a.findViewById(R.id.logCard)
    private val logEmpty: TextView = a.findViewById(R.id.logEmpty)
    private val logHint: TextView = a.findViewById(R.id.logHint)
    private val logBox: LinearLayout = a.findViewById(R.id.logBox)
    private val logMore: TextView = a.findViewById(R.id.logMore)

    private val recentEmpty: TextView = a.findViewById(R.id.recentEmpty)
    private val recentHint: TextView = a.findViewById(R.id.recentHint)
    private val recentBox: LinearLayout = a.findViewById(R.id.recentBox)
    private val clearRecent: View = a.findViewById(R.id.clearRecent)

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

    /** The last log read, to show it again when notes change. */
    private var log: List<Store.Entry>? = null
    /** null until the file has been read on a background thread. */
    private var recent: List<Store.Entry>? = null
    private var stats: Stats? = null
    private var statsDays = savedInstanceState?.getInt(STATE_STATS_DAYS, 7) ?: 7
    private var logListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var recentListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /** At midnight (or when the time changes) the chart must shift by one day. */
    private val dateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = showStats()
    }
    private var scrollToLogPending = false

    init {
        a.findViewById<View>(R.id.clearLog).setOnClickListener { confirmClear() }
        clearRecent.setOnClickListener { confirmClearRecent() }
        resetStats.setOnClickListener { confirmResetStats() }
        range7.setOnClickListener { setStatsRange(7) }
        range30.setOnClickListener { setStatsRange(30) }
    }

    fun onResume() {
        refreshLog()
        refreshRecent()
        logListener = store.onLogChanged { refreshLog() }
        recentListener = store.onRecentChanged { refreshRecent() }
        a.registerReceiver(dateReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
    }

    fun onPause() {
        logListener?.let { store.removeListener(it) }
        logListener = null
        recentListener?.let { store.removeListener(it) }
        recentListener = null
        a.unregisterReceiver(dateReceiver)
    }

    fun onSaveInstanceState(out: Bundle) {
        out.putInt(STATE_STATS_DAYS, statsDays)
    }

    /** The lists changed: the notes next to blocked calls and which allowed calls show come from them. */
    fun listsChanged() {
        log?.let { showLog(it) }
        showRecent()
    }

    // --- Blocked calls ---------------------------------------------------------------------

    /** The files are read on a background thread; only the last [LOG_ROWS] entries are shown on screen. */
    fun refreshLog() {
        a.load({ store.blocked() to store.stats() }) { (entries, stats) ->
            log = entries
            showLog(entries)
            this.stats = stats
            showStats()
        }
    }

    private fun showLog(entries: List<Store.Entry>) {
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
            // For a hidden number the reason is the same as the title, so we show only the time. For the
            // blacklist, also the note of the entry that blocked it: "In the blacklist · Dentist · 14:05".
            val note = if (hidden) null else Reason.of(e.reason)?.let { NumberRules.listNote(e.number, it, home, lists, e.pattern) }
            row.findViewById<TextView>(R.id.detail).text =
                if (hidden) time else listOfNotNull(Texts.logReason(a, e.reason, home), note, time).joinToString(" · ")
            // A number silenced by a schedule would not ring from the whitelist either: "Always allow" would only confuse.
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
     * The notification and the count on the "Home" card open the list of blocked calls. We scroll
     * after [showLog] has filled it: when opened from the notification it is still empty.
     */
    fun scrollToLogWhenShown() {
        if (log == null) scrollToLogPending = true else scrollToLog()
    }

    private fun scrollToLog() {
        // The rows may have just been added: scroll after the next layout pass, when the height is right.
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

    // --- Allowed calls ---------------------------------------------------------------------

    private fun refreshRecent() {
        a.load({ store.recent() }) { recent ->
            this.recent = recent
            showRecent()
        }
    }

    /**
     * Allowed calls, one row per number (its last call). Numbers already in a list are not shown:
     * the list decides them, not the rule that let them through.
     * Numbers are stored in international form, so they do not depend on the currently selected country.
     */
    private fun showRecent() {
        val entries = recent ?: return
        val home = a.home()
        val lists = store.lists()
        val rows = entries
            .mapNotNull { e -> NumberRules.listPattern(e.number, home)?.let { it to e } }
            .distinctBy { it.first }
            .filter { !NumberRules.isListed(it.first, home, lists) }
        recentEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        recentHint.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        // Hidden entries (already in a list) are not shown, so with no rows the button would only confuse.
        clearRecent.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE

        val locale = a.appLocale()
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale)
        recentBox.removeAllViews()
        for ((pattern, e) in rows) {
            val row = a.layoutInflater.inflate(R.layout.item_recent, recentBox, false)
            row.findViewById<TextView>(R.id.number).text = e.number
            // "Number from Bulgaria" is the country of the number itself, not the one selected now.
            val country = Countries.forNumber(pattern, preferred = home) ?: home
            row.findViewById<TextView>(R.id.detail).text =
                "${Texts.logReason(a, e.reason, country)} · ${format.format(Date(e.time))}"
            row.findViewById<View>(R.id.block).apply {
                contentDescription = a.getString(R.string.recent_block_desc, e.number)
                setOnClickListener { a.addToList(white = false, pattern) }
            }
            row.setOnClickListener { chooseRecentList(e.number, pattern) }
            recentBox.addView(row)
        }
    }

    private fun chooseRecentList(number: String, pattern: String) {
        AlertDialog.Builder(a)
            .setTitle(number)
            .setMessage(R.string.recent_choice_text)
            .setPositiveButton(R.string.add_block) { _, _ -> a.addToList(white = false, pattern) }
            .setNeutralButton(R.string.add_allow) { _, _ -> a.addToList(white = true, pattern) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmClearRecent() {
        AlertDialog.Builder(a)
            .setTitle(R.string.recent_clear_title)
            .setMessage(R.string.recent_clear_text)
            .setPositiveButton(R.string.log_clear) { _, _ -> a.background { store.clearRecent() } }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Statistics ------------------------------------------------------------------------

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
        // 7 days: the weekday under each bar. 30 days: the date under every seventh, the last one being today.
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
    }
}
