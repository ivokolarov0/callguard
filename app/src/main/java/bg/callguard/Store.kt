package bg.callguard

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.telephony.TelephonyManager
import android.util.Log
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/**
 * Settings in SharedPreferences, a log of the last [MAX] blocked calls in a file, and
 * statistics ([Stats]) in a separate file that is not wiped together with the log. Allowed calls,
 * which can be blocked from there, are in a third file ([recent]).
 */
class Store(context: Context) {

    /**
     * [pattern]: the blacklist entry that blocked the call, so that exactly its note is shown.
     * Empty for other reasons and in entries from before notes existed.
     */
    data class Entry(val time: Long, val number: String, val reason: String, val pattern: String = "")

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("callguard", Context.MODE_PRIVATE)
    private val logFile = File(app.filesDir, "blocked.log")
    private val statsFile = File(app.filesDir, "stats.txt")
    private val recentFile = File(app.filesDir, "recent.log")

    var settings: Settings
        get() = Settings(
            enabled = prefs.getBoolean(K_ENABLED, true),
            // Not stored: on only if contacts access was already granted (old versions asked for it
            // on launch), otherwise off. A fresh install does not ask for contacts on its own.
            allowContacts = prefs.getBoolean(K_CONTACTS, Contacts.canRead(app)),
            allowHidden = prefs.getBoolean(K_HIDDEN, true),
            home = home(),
            showCountry = prefs.getBoolean(K_SHOW_COUNTRY, false),
            onlyContacts = prefs.getBoolean(K_ONLY_CONTACTS, false),
            paused = pausedUntil != 0L,
            schedule = Schedules.modes(schedules, LocalDateTime.now()),
        )
        set(value) {
            prefs.edit()
                .putBoolean(K_ENABLED, value.enabled)
                .putBoolean(K_CONTACTS, value.allowContacts)
                .putBoolean(K_HIDDEN, value.allowHidden)
                .putBoolean(K_SHOW_COUNTRY, value.showCountry)
                .putBoolean(K_ONLY_CONTACTS, value.onlyContacts)
                .putString(K_COUNTRY, value.home.iso)
                .apply()
        }

    /**
     * The selected country. Determined and stored the first time: on an update from a version without a
     * country choice it stays Bulgaria (how it worked until then), and on a fresh install it comes from the SIM card.
     */
    private fun home(): Country = synchronized(LOCK) {
        Countries.byIso(prefs.getString(K_COUNTRY, null))?.let { return it }
        val country = if (isUpdate()) Countries.DEFAULT else detectCountry()
        prefs.edit().putString(K_COUNTRY, country.iso).apply()
        country
    }

    private fun isUpdate(): Boolean = try {
        @Suppress("DEPRECATION")
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        info.lastUpdateTime != info.firstInstallTime
    } catch (e: Exception) {
        false
    }

    /** The SIM card, then the network, then the phone's region. None of them needs a permission. */
    private fun detectCountry(): Country {
        val tm = app.getSystemService(TelephonyManager::class.java)
        val candidates = listOf(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
        return candidates.firstNotNullOfOrNull { Countries.byIso(it) } ?: Countries.DEFAULT
    }

    /** Notifications for blocked calls. None by default: silent blocking is the point of the app. */
    var notifyMode: NotifyMode
        get() = NotifyMode.entries.firstOrNull { it.name == prefs.getString(K_NOTIFY, null) } ?: NotifyMode.OFF
        set(value) = synchronized(LOCK) {
            val edit = prefs.edit().putString(K_NOTIFY, value.name)
            // The first summary counts only calls after it was turned on, not all calls so far.
            if (value == NotifyMode.DAILY && notifyMode != NotifyMode.DAILY) {
                edit.putLong(K_SUMMARY_BASE, totalBlocked())
                    .putLong(K_SUMMARY_SINCE, System.currentTimeMillis())
                    .remove(K_SUMMARY_NEXT)
            }
            edit.apply()
        }

    /** What happens to a blocked call. Rejected by default, as before this setting existed. */
    var blockAction: BlockAction
        get() = BlockAction.entries.firstOrNull { it.name == prefs.getString(K_BLOCK_ACTION, null) } ?: BlockAction.REJECT
        set(value) = prefs.edit().putString(K_BLOCK_ACTION, value.name).apply()

    /**
     * Until when protection is paused ([Protection]): 0 = not paused, [Protection.FOREVER] = until it is
     * turned back on. An expired pause reads as 0, so its end needs no alarm.
     *
     * The end is by the phone's clock. If the clock is set back the pause would get longer, so it is
     * shortened to [Protection.MAX_TIMED_PAUSE_MS] from now: a longer pause with an end is never set.
     */
    var pausedUntil: Long
        get() = synchronized(LOCK) {
            val now = System.currentTimeMillis()
            val until = prefs.getLong(K_PAUSED_UNTIL, 0)
            when {
                until <= now -> 0
                until != Protection.FOREVER && until > now + Protection.MAX_TIMED_PAUSE_MS -> {
                    val clamped = now + Protection.MAX_TIMED_PAUSE_MS
                    prefs.edit().putLong(K_PAUSED_UNTIL, clamped).apply()
                    clamped
                }
                else -> until
            }
        }
        set(value) = prefs.edit().putLong(K_PAUSED_UNTIL, value).apply()

    /**
     * The schedules with stricter rules. No alarm is needed: the active ones are worked out on every call from
     * local time ([LocalDateTime.now]), so a change of time or time zone does not confuse them.
     */
    var schedules: List<Schedule>
        get() = Schedules.parse(prefs.getString(K_SCHEDULES, null))
        set(value) = prefs.edit().putString(K_SCHEDULES, Schedules.serialize(value)).apply()

    /** The open screen watches the pause: the quick settings tile can change it on top of the screen. */
    fun onPauseChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_PAUSED_UNTIL) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    /** Blocked today, from the statistics: reset with them ([resetStats]), but not by [clear]. */
    fun blockedToday(): Int = stats().days[day(System.currentTimeMillis())] ?: 0

    /** The time of the daily summary, in minutes since midnight (local time). */
    var summaryMinutes: Int
        get() = prefs.getInt(K_SUMMARY_TIME, DEFAULT_SUMMARY_MINUTES).coerceIn(0, 24 * 60 - 1)
        set(value) = prefs.edit().putInt(K_SUMMARY_TIME, value).remove(K_SUMMARY_NEXT).apply()

    /** When the next summary alarm is scheduled (0 = not scheduled). Stored so it is not postponed needlessly. */
    var summaryNext: Long
        get() = prefs.getLong(K_SUMMARY_NEXT, 0)
        set(value) = prefs.edit().putLong(K_SUMMARY_NEXT, value).apply()

    data class Summary(val count: Long, val since: Long)

    /**
     * How many calls were blocked since the last summary (or since it was turned on), and since when;
     * then counting starts over. It uses the total counter, so it does not depend on clearing the log.
     * Uses commit(): it is called from a background thread, and the process may be stopped right after.
     */
    @SuppressLint("ApplySharedPref")
    fun takeSummary(now: Long = System.currentTimeMillis()): Summary = synchronized(LOCK) {
        val total = totalBlocked()
        val base = prefs.getLong(K_SUMMARY_BASE, total)
        val since = prefs.getLong(K_SUMMARY_SINCE, 0)
        prefs.edit().putLong(K_SUMMARY_BASE, total).putLong(K_SUMMARY_SINCE, now).commit()
        Summary((total - base).coerceAtLeast(0), since)
    }

    /**
     * The lists without expired temporary entries. Expired ones are deleted here, on the first read after
     * they end, so no alarm is needed for the end. The decision ([NumberRules.decide]) skips them on its own anyway.
     */
    fun lists(now: Long = System.currentTimeMillis()): NumberLists = synchronized(LOCK) {
        val all = readLists()
        val active = all.active(now)
        if (active !== all) writeLists(active)
        active
    }

    /**
     * Adds the entry to one list and removes it from the other if it was there. [until] = 0: a permanent
     * entry, otherwise the instant it expires. With [note] = null the note stays as it was, if the entry
     * was already in a list.
     */
    fun addToList(white: Boolean, pattern: String, until: Long = 0, note: String? = null) = synchronized(LOCK) {
        writeLists(lists().with(white, pattern, until, note))
    }

    fun removeFromList(white: Boolean, pattern: String) = synchronized(LOCK) {
        writeLists(lists().without(white, pattern))
    }

    /**
     * The note of the entry, in whichever of the two lists it is now (it may have moved while the dialog
     * was open). An empty note removes it. false if the entry is no longer in the lists.
     */
    fun setNote(pattern: String, note: String): Boolean = synchronized(LOCK) {
        val lists = lists()
        if (!lists.isListed(pattern)) return false
        writeLists(lists.withNote(pattern, note))
        true
    }

    data class ImportResult(val added: Int, val removed: Int, val total: Int)

    /**
     * Imports the entries from a file ([ListsFile]): adds them to the current ones or replaces those. The
     * read and the write are under the same [LOCK], so a number added in the meantime (e.g. from a
     * notification) is not lost. null if the import would leave more than [ListsFile.MAX_ENTRIES] entries:
     * then nothing is touched.
     */
    fun importLists(imported: NumberLists, replace: Boolean): ImportResult? = synchronized(LOCK) {
        val current = lists()
        val result = if (replace) imported else ListsFile.merge(current, imported)
        val total = result.white.size + result.black.size
        if (total > ListsFile.MAX_ENTRIES) return null
        writeLists(result)
        ImportResult(ListsFile.added(current, imported), ListsFile.removed(current, result), total)
    }

    /**
     * The whitelist and blacklist are two StringSets, as before temporary entries existed, and the ends of
     * temporary entries and the notes are in separate ones ([K_EXPIRES], [K_NOTES]). So lists from older
     * versions are read without conversion, and an older version reads this one's lists (without ends and notes).
     */
    private fun readLists() = NumberLists(
        white = prefs.getStringSet(K_WHITE, null)?.toSet() ?: emptySet(),
        black = prefs.getStringSet(K_BLACK, null)?.toSet() ?: emptySet(),
        expires = NumberLists.parseExpires(prefs.getStringSet(K_EXPIRES, null)),
        notes = NumberLists.parseNotes(prefs.getStringSet(K_NOTES, null)),
    )

    /** All at once, so a whitelist is never seen without the ends of its temporary entries or without the notes. */
    private fun writeLists(lists: NumberLists) {
        // Sets from getStringSet must not be modified, so copies are written.
        prefs.edit()
            .putStringSet(K_WHITE, HashSet(lists.white))
            .putStringSet(K_BLACK, HashSet(lists.black))
            .putStringSet(K_EXPIRES, lists.serializeExpires())
            .putStringSet(K_NOTES, lists.serializeNotes())
            .apply()
    }

    /**
     * Writes the call to the log. With [count] = false (silenced by a schedule, [Reason.SCHEDULE_SILENCED])
     * it is left out of the statistics and the total counter, and so out of the widget and the daily summary.
     * [pattern]: the blacklist entry that blocked it ([Entry.pattern]).
     */
    fun addBlocked(number: String, reason: String, count: Boolean = true, pattern: String = "") = synchronized(LOCK) {
        val before = read()
        val total = totalOr(counted(before)) + if (count) 1 else 0
        // The statistics load before the log write: if their file is still missing, they are filled from
        // the log without the new call, which is added right after. An error in them must not stop
        // the log, the total counter or the screen refresh.
        val stats = statsStep { readStats(before) }
        val entry = Entry(System.currentTimeMillis(), number, reason, pattern)
        val entries = (before + entry).takeLast(MAX)
        // Old versions do not read the fourth column (the list entry), so it does not bother them.
        writeAtomic(logFile, entries.joinToString("") { e ->
            val extra = if (e.pattern.isEmpty()) "" else "\t${clean(e.pattern)}"
            "${e.time}\t${clean(e.number)}\t${clean(e.reason)}$extra\n"
        })
        if (stats != null && count) statsStep { writeStats(stats.withEntry(entry, home())) }
        prefs.edit().putLong(K_TOTAL, total).apply()
        touchLog()
    }

    /** The log entries that count: without those silenced by a schedule. */
    private fun counted(log: List<Entry>): Int = log.count { it.reason != Reason.SCHEDULE_SILENCED.name }

    private fun <T> statsStep(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "could not update the statistics", e)
        null
    }

    /** The counters for the "Statistics" screen. Not reset by [clear], only by [resetStats]. */
    fun stats(): Stats = synchronized(LOCK) { readStats(null) }

    /** Resets the statistics. The log and the total counter stay. */
    fun resetStats() = synchronized(LOCK) {
        writeStats(Stats(System.currentTimeMillis()))
        touchLog()
    }

    /**
     * The first time (after an update from a version without statistics) the counters are filled from the
     * log entries, so the screen does not start empty. After that the file always exists, even after [resetStats].
     * A corrupt file is not simply overwritten: a copy is kept in stats.txt.bad.
     */
    private fun readStats(log: List<Entry>?): Stats {
        if (statsFile.exists()) {
            Stats.parse(statsFile.readText())?.let { return it }
            Log.w(TAG, "unreadable statistics file, keeping a copy and rebuilding from the log")
            statsFile.copyTo(File(statsFile.path + ".bad"), overwrite = true)
        }
        val entries = (log ?: read()).filter { it.reason != Reason.SCHEDULE_SILENCED.name }
        val home = home()
        val seeded = entries.fold(Stats(entries.firstOrNull()?.time ?: System.currentTimeMillis())) { s, e -> s.withEntry(e, home) }
        writeStats(seeded)
        return seeded
    }

    private fun Stats.withEntry(e: Entry, home: Country): Stats {
        val (number, country) = if (Texts.isHidden(e.number)) "" to Stats.HIDDEN else Stats.keys(e.number, home)
        val reason = Reason.of(e.reason)?.name ?: e.reason
        return add(e.time, day(e.time), number, reason, country)
    }

    private fun writeStats(stats: Stats) = writeAtomic(statsFile, stats.serialize())

    /** Writes to a temporary file and renames it. If the rename fails, it tries again after deleting. */
    private fun writeAtomic(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        if (tmp.renameTo(file)) return
        file.delete()
        if (!tmp.renameTo(file)) throw IOException("could not rename $tmp to $file")
    }

    /** How many calls have been blocked in total. Not limited to [MAX] and not reset by [clear]. */
    fun totalBlocked(): Long = synchronized(LOCK) {
        // The log is read only for versions without a counter; otherwise the stored value is enough.
        if (prefs.contains(K_TOTAL)) prefs.getLong(K_TOTAL, 0) else counted(read()).toLong()
    }

    /** Versions up to 1.2 have no counter: then we start from the number of log entries. */
    private fun totalOr(logSize: Int): Long =
        if (prefs.contains(K_TOTAL)) prefs.getLong(K_TOTAL, 0) else logSize.toLong()

    /** The open screen subscribes here to refresh the list as soon as a new entry appears. */
    fun onLogChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_LOG_VERSION) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    /** The lists can also change outside the screen: from the "Allow this number" button in a notification. */
    fun onListsChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_WHITE || key == K_BLACK || key == K_EXPIRES || key == K_NOTES) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    fun removeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(l)

    private fun touchLog() = prefs.edit().putLong(K_LOG_VERSION, System.nanoTime()).apply()

    /** Newest first. */
    fun blocked(): List<Entry> = synchronized(LOCK) { read().asReversed() }

    /** Deletes the list but keeps the total counter and the statistics (writing them if they do not exist yet). */
    fun clear() = synchronized(LOCK) {
        val log = read()
        prefs.edit().putLong(K_TOTAL, totalOr(counted(log))).apply()
        statsStep { readStats(log) }
        logFile.delete()
        touchLog()
    }

    /**
     * An allowed call in "Recent calls" (the last [RECENT_MAX]), so the number can be blocked with one
     * tap. Like the blocked calls log: it stays only on the phone and is wiped with [clearRecent].
     */
    fun addRecent(number: String, reason: String) = synchronized(LOCK) {
        val entries = (read(recentFile) + Entry(System.currentTimeMillis(), number, reason)).takeLast(RECENT_MAX)
        writeAtomic(recentFile, entries.joinToString("") { "${it.time}\t${clean(it.number)}\t${clean(it.reason)}\n" })
        touchRecent()
    }

    /** Newest first. */
    fun recent(): List<Entry> = synchronized(LOCK) { read(recentFile).asReversed() }

    fun clearRecent() = synchronized(LOCK) {
        recentFile.delete()
        touchRecent()
    }

    /** Like [onLogChanged], but for "Recent calls": an allowed call does not reload the log and the statistics. */
    fun onRecentChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_RECENT_VERSION) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    private fun touchRecent() = prefs.edit().putLong(K_RECENT_VERSION, System.nanoTime()).apply()

    private fun read(file: File = logFile): List<Entry> {
        if (!file.exists()) return emptyList()
        return file.readLines().mapNotNull { line ->
            val p = line.split('\t')
            val time = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            if (p.size < 3) null else Entry(time, p[1], p[2], p.getOrNull(3).orEmpty())
        }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    companion object {
        const val MAX = 200
        const val RECENT_MAX = 50

        /** The day since 1970-01-01 in local time. */
        fun day(time: Long): Long = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

        private const val TAG = "CallGuard"
        private val LOCK = Any()
        private const val K_ENABLED = "enabled"
        private const val K_CONTACTS = "allow_contacts"
        private const val K_HIDDEN = "allow_hidden"
        private const val K_COUNTRY = "country"
        private const val K_SHOW_COUNTRY = "show_country"
        private const val K_ONLY_CONTACTS = "only_contacts"
        private const val K_LOG_VERSION = "log_version"
        private const val K_RECENT_VERSION = "recent_version"
        private const val K_TOTAL = "total_blocked"
        private const val K_WHITE = "whitelist"
        private const val K_BLACK = "blacklist"
        private const val K_EXPIRES = "list_expires"
        private const val K_NOTES = "list_notes"
        private const val K_NOTIFY = "notify_mode"
        private const val K_BLOCK_ACTION = "block_action"
        private const val K_PAUSED_UNTIL = "paused_until"
        private const val K_SCHEDULES = "schedules"
        private const val K_SUMMARY_TIME = "summary_minutes"
        private const val K_SUMMARY_BASE = "summary_base_total"
        private const val K_SUMMARY_SINCE = "summary_since"
        private const val K_SUMMARY_NEXT = "summary_next"
        const val DEFAULT_SUMMARY_MINUTES = 20 * 60
    }
}

enum class NotifyMode { OFF, EVERY_CALL, DAILY }

/**
 * REJECT: the call is cut off and does not ring. SILENCE: the phone shows it without ringing, the caller
 * hears a ringing tone until they give up, and it stays in the call log as a missed call.
 */
enum class BlockAction { REJECT, SILENCE }
