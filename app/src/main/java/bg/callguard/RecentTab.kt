package bg.callguard

import android.app.AlertDialog
import android.content.SharedPreferences
import android.text.format.DateFormat
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date

/** Раздел "Последни обаждания": пуснатите обаждания, за да се блокира номер с едно натискане. */
class RecentTab(private val a: MainActivity) {

    private val store = a.store
    private val recentEmpty: TextView = a.findViewById(R.id.recentEmpty)
    private val recentHint: TextView = a.findViewById(R.id.recentHint)
    private val recentBox: LinearLayout = a.findViewById(R.id.recentBox)
    private val clearRecent: View = a.findViewById(R.id.clearRecent)
    /** null, докато файлът не е прочетен във фонова нишка. */
    private var recent: List<Store.Entry>? = null
    private var recentListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    init {
        clearRecent.setOnClickListener { confirmClearRecent() }
    }

    fun onResume() {
        refreshRecent()
        recentListener = store.onRecentChanged { refreshRecent() }
    }

    fun onPause() {
        recentListener?.let { store.removeListener(it) }
        recentListener = null
    }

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
    fun showRecent() {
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
}
