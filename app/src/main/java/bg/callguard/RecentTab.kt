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
 * Раздел "Последни обаждания": блокираните обаждания, пуснатите (за да се блокира номер с едно
 * натискане) и статистиката на блокираните.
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

    /** Последно прочетеният лог, за да се покаже наново при смяна на бележките. */
    private var log: List<Store.Entry>? = null
    /** null, докато файлът не е прочетен във фонова нишка. */
    private var recent: List<Store.Entry>? = null
    private var stats: Stats? = null
    private var statsDays = savedInstanceState?.getInt(STATE_STATS_DAYS, 7) ?: 7
    private var logListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var recentListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /** В полунощ (или при смяна на часа) графиката трябва да се премести с един ден. */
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

    /** Списъците са се сменили: бележките до блокираните и кои пуснати се виждат идват от тях. */
    fun listsChanged() {
        log?.let { showLog(it) }
        showRecent()
    }

    // --- Блокирани обаждания ---------------------------------------------------------------

    /** Файловете се четат във фонова нишка; на екрана се показват само последните [LOG_ROWS] записа. */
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
     * Известието и броят в картата на "Начало" отварят списъка с блокираните обаждания. Превъртаме,
     * след като [showLog] го е попълнил: при отваряне от известието той още е празен.
     */
    fun scrollToLogWhenShown() {
        if (log == null) scrollToLogPending = true else scrollToLog()
    }

    private fun scrollToLog() {
        // Редовете може току-що да са добавени: превъртаме след следващото подреждане, когато височината е вярна.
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

    // --- Пуснати обаждания -----------------------------------------------------------------

    private fun refreshRecent() {
        a.load({ store.recent() }) { recent ->
            this.recent = recent
            showRecent()
        }
    }

    /**
     * Пуснатите обаждания, по един ред на номер (последното му обаждане). Номерата, които вече са
     * в някой списък, не се показват: решават се от него, а не от правилото, което ги е пуснало.
     * Номерата са записани в международен вид, затова не зависят от текущо избраната държава.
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
        // Скритите (вече в списък) записи не се виждат, затова без редове бутонът само би объркал.
        clearRecent.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE

        val locale = a.appLocale()
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale)
        recentBox.removeAllViews()
        for ((pattern, e) in rows) {
            val row = a.layoutInflater.inflate(R.layout.item_recent, recentBox, false)
            row.findViewById<TextView>(R.id.number).text = e.number
            // "Номер от България" е държавата на самия номер, не на избраната сега.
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
    }
}
