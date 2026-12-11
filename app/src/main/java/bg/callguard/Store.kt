package bg.callguard

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/** Настройки в SharedPreferences и лог на последните [MAX] блокирани обаждания във файл. */
class Store(context: Context) {

    data class Entry(val time: Long, val number: String, val reason: String)

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("callguard", Context.MODE_PRIVATE)
    private val logFile = File(app.filesDir, "blocked.log")

    var settings: Settings
        get() = Settings(
            enabled = prefs.getBoolean(K_ENABLED, true),
            allowContacts = prefs.getBoolean(K_CONTACTS, true),
            allowHidden = prefs.getBoolean(K_HIDDEN, true),
        )
        set(value) {
            prefs.edit()
                .putBoolean(K_ENABLED, value.enabled)
                .putBoolean(K_CONTACTS, value.allowContacts)
                .putBoolean(K_HIDDEN, value.allowHidden)
                .apply()
        }

    fun addBlocked(number: String, reason: String) = synchronized(LOCK) {
        val entries = (read() + Entry(System.currentTimeMillis(), number, reason)).takeLast(MAX)
        val tmp = File(logFile.path + ".tmp")
        tmp.writeText(entries.joinToString("") { "${it.time}\t${clean(it.number)}\t${clean(it.reason)}\n" })
        tmp.renameTo(logFile)
        touchLog()
    }

    /** Отворения екран се абонира тук, за да опресни списъка, щом се появи нов запис. */
    fun onLogChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_LOG_VERSION) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    fun removeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(l)

    private fun touchLog() = prefs.edit().putLong(K_LOG_VERSION, System.nanoTime()).apply()

    /** Най-новите първи. */
    fun blocked(): List<Entry> = synchronized(LOCK) { read().asReversed() }

    fun clear() = synchronized(LOCK) {
        logFile.delete()
        touchLog()
    }

    private fun read(): List<Entry> {
        if (!logFile.exists()) return emptyList()
        return logFile.readLines().mapNotNull { line ->
            val p = line.split('\t')
            val time = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            if (p.size < 3) null else Entry(time, p[1], p[2])
        }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    companion object {
        const val MAX = 200
        private val LOCK = Any()
        private const val K_ENABLED = "enabled"
        private const val K_CONTACTS = "allow_contacts"
        private const val K_HIDDEN = "allow_hidden"
        private const val K_LOG_VERSION = "log_version"
    }
}
