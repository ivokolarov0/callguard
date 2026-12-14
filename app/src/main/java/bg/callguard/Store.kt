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
 * Настройки в SharedPreferences, лог на последните [MAX] блокирани обаждания във файл и
 * статистика ([Stats]) в отделен файл, която не се трие заедно с лога. Пуснатите обаждания, които
 * могат да се блокират оттам, са в трети файл ([recent]).
 */
class Store(context: Context) {

    /**
     * [pattern]: записът от черния списък, заради който е блокирано обаждането, за да се покаже
     * бележката точно на него. Празен при другите причини и в записите отпреди бележките.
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
            // Без запис: включено само ако достъпът до контактите вече е даден (стари версии го
            // искаха при старт), иначе изключено. Нова инсталация не пита за контактите сама.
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
     * Избраната държава. Първия път се определя и записва: при обновяване от версия без избор на
     * държава остава България (така работеше дотогава), а при нова инсталация се взима от SIM картата.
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

    /** SIM картата, после мрежата, после регионът на телефона. За тях не трябва разрешение. */
    private fun detectCountry(): Country {
        val tm = app.getSystemService(TelephonyManager::class.java)
        val candidates = listOf(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
        return candidates.firstNotNullOfOrNull { Countries.byIso(it) } ?: Countries.DEFAULT
    }

    /** Известия за блокираните обаждания. По подразбиране няма: тихото блокиране е идеята на приложението. */
    var notifyMode: NotifyMode
        get() = NotifyMode.entries.firstOrNull { it.name == prefs.getString(K_NOTIFY, null) } ?: NotifyMode.OFF
        set(value) = synchronized(LOCK) {
            val edit = prefs.edit().putString(K_NOTIFY, value.name)
            // Първото обобщение брои само обажданията след включването, не всички досега.
            if (value == NotifyMode.DAILY && notifyMode != NotifyMode.DAILY) {
                edit.putLong(K_SUMMARY_BASE, totalBlocked())
                    .putLong(K_SUMMARY_SINCE, System.currentTimeMillis())
                    .remove(K_SUMMARY_NEXT)
            }
            edit.apply()
        }

    /** Какво става с блокираното обаждане. По подразбиране се отхвърля, както преди тази настройка. */
    var blockAction: BlockAction
        get() = BlockAction.entries.firstOrNull { it.name == prefs.getString(K_BLOCK_ACTION, null) } ?: BlockAction.REJECT
        set(value) = prefs.edit().putString(K_BLOCK_ACTION, value.name).apply()

    /**
     * До кога е на пауза защитата ([Protection]): 0 = не е, [Protection.FOREVER] = докато не се
     * включи наново. Изтеклата пауза се чете като 0, затова за края ѝ не трябва аларма.
     *
     * Краят е по часовника на телефона. Ако часовникът се върне назад, паузата би се удължила, затова
     * се скъсява до [Protection.MAX_TIMED_PAUSE_MS] от сега: по-дълга пауза с край не се задава.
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
     * Графиците с по-строги правила. Не трябва аларма: активните се смятат при всяко обаждане по
     * местния час ([LocalDateTime.now]), затова смяната на часа или часовата зона не ги обърква.
     */
    var schedules: List<Schedule>
        get() = Schedules.parse(prefs.getString(K_SCHEDULES, null))
        set(value) = prefs.edit().putString(K_SCHEDULES, Schedules.serialize(value)).apply()

    /** Отвореният екран следи паузата: плочката в бързите настройки я сменя и над него. */
    fun onPauseChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_PAUSED_UNTIL) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    /** Блокираните днес, по статистиката: нулира се с нея ([resetStats]), но не и с [clear]. */
    fun blockedToday(): Int = stats().days[day(System.currentTimeMillis())] ?: 0

    /** Часът на дневното обобщение, в минути от полунощ (местно време). */
    var summaryMinutes: Int
        get() = prefs.getInt(K_SUMMARY_TIME, DEFAULT_SUMMARY_MINUTES).coerceIn(0, 24 * 60 - 1)
        set(value) = prefs.edit().putInt(K_SUMMARY_TIME, value).remove(K_SUMMARY_NEXT).apply()

    /** Кога е насрочена следващата аларма за обобщението (0 = не е). Пази се, за да не се отлага без нужда. */
    var summaryNext: Long
        get() = prefs.getLong(K_SUMMARY_NEXT, 0)
        set(value) = prefs.edit().putLong(K_SUMMARY_NEXT, value).apply()

    data class Summary(val count: Long, val since: Long)

    /**
     * Колко обаждания са блокирани от последното обобщение (или от включването му) насам и от кога;
     * после броенето започва отначало. Брои се по общия брояч, затова не зависи от изчистването на лога.
     * С commit(): вика се от фонова нишка, а процесът може да бъде спрян веднага след това.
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
     * Списъците без изтеклите временни записи. Изтеклите се трият тук, при първото четене след края им,
     * затова за края не трябва аларма. Решението ([NumberRules.decide]) пак ги пропуска само.
     */
    fun lists(now: Long = System.currentTimeMillis()): NumberLists = synchronized(LOCK) {
        val all = readLists()
        val active = all.active(now)
        if (active !== all) writeLists(active)
        active
    }

    /**
     * Добавя записа в единия списък и го маха от другия, ако е бил там. [until] = 0: постоянен запис,
     * иначе мигът, в който изтича. С [note] = null бележката остава досегашната, ако записът вече е
     * бил в някой списък.
     */
    fun addToList(white: Boolean, pattern: String, until: Long = 0, note: String? = null) = synchronized(LOCK) {
        writeLists(lists().with(white, pattern, until, note))
    }

    fun removeFromList(white: Boolean, pattern: String) = synchronized(LOCK) {
        writeLists(lists().without(white, pattern))
    }

    /**
     * Бележката на записа, в който от двата списъка да е сега (може да е преместен, докато диалогът е
     * бил отворен). Празна бележка я маха. false, ако записът вече не е в списъците.
     */
    fun setNote(pattern: String, note: String): Boolean = synchronized(LOCK) {
        val lists = lists()
        if (!lists.isListed(pattern)) return false
        writeLists(lists.withNote(pattern, note))
        true
    }

    data class ImportResult(val added: Int, val removed: Int, val total: Int)

    /**
     * Внася записите от файл ([ListsFile]): добавя ги към сегашните или ги заменя с тях. Четенето и
     * записът са под един и същ [LOCK], за да не се загуби номер, добавен междувременно (напр. от
     * известие). null, ако след внасянето записите биха станали повече от [ListsFile.MAX_ENTRIES]:
     * тогава нищо не се пипа.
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
     * Белият и черният списък са два StringSet-а, както преди временните записи, а краят на временните
     * и бележките са в отделни ([K_EXPIRES], [K_NOTES]). Затова списъците от по-старите версии се
     * четат без преобразуване, а по-стара версия чете списъците от тази (без края и бележките).
     */
    private fun readLists() = NumberLists(
        white = prefs.getStringSet(K_WHITE, null)?.toSet() ?: emptySet(),
        black = prefs.getStringSet(K_BLACK, null)?.toSet() ?: emptySet(),
        expires = NumberLists.parseExpires(prefs.getStringSet(K_EXPIRES, null)),
        notes = NumberLists.parseNotes(prefs.getStringSet(K_NOTES, null)),
    )

    /** Всички наведнъж, за да не се види бял списък без края на временните му записи или без бележките. */
    private fun writeLists(lists: NumberLists) {
        // Наборите от getStringSet не бива да се променят, затова се записват копия.
        prefs.edit()
            .putStringSet(K_WHITE, HashSet(lists.white))
            .putStringSet(K_BLACK, HashSet(lists.black))
            .putStringSet(K_EXPIRES, lists.serializeExpires())
            .putStringSet(K_NOTES, lists.serializeNotes())
            .apply()
    }

    /**
     * Записва обаждането в лога. С [count] = false (заглушено от график, [Reason.SCHEDULE_SILENCED])
     * то не влиза в статистиката и общия брояч, а от тях и в уиджета и дневното обобщение.
     * [pattern]: записът от черния списък, заради който е блокирано ([Entry.pattern]).
     */
    fun addBlocked(number: String, reason: String, count: Boolean = true, pattern: String = "") = synchronized(LOCK) {
        val before = read()
        val total = totalOr(counted(before)) + if (count) 1 else 0
        // Статистиката се зарежда преди записа в лога: ако файлът ѝ още липсва, тя се попълва от
        // лога, без новото обаждане, което се добавя веднага след това. Грешка в нея не бива да
        // спре лога, общия брояч и опресняването на екрана.
        val stats = statsStep { readStats(before) }
        val entry = Entry(System.currentTimeMillis(), number, reason, pattern)
        val entries = (before + entry).takeLast(MAX)
        // Четвъртата колона (записът от списъка) старите версии не четат, затова не им пречи.
        writeAtomic(logFile, entries.joinToString("") { e ->
            val extra = if (e.pattern.isEmpty()) "" else "\t${clean(e.pattern)}"
            "${e.time}\t${clean(e.number)}\t${clean(e.reason)}$extra\n"
        })
        if (stats != null && count) statsStep { writeStats(stats.withEntry(entry, home())) }
        prefs.edit().putLong(K_TOTAL, total).apply()
        touchLog()
    }

    /** Записите в лога, които се броят: без заглушените от график. */
    private fun counted(log: List<Entry>): Int = log.count { it.reason != Reason.SCHEDULE_SILENCED.name }

    private fun <T> statsStep(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "could not update the statistics", e)
        null
    }

    /** Броячите за екрана "Статистика". Не се нулират от [clear], а само от [resetStats]. */
    fun stats(): Stats = synchronized(LOCK) { readStats(null) }

    /** Нулира статистиката. Логът и общият брояч остават. */
    fun resetStats() = synchronized(LOCK) {
        writeStats(Stats(System.currentTimeMillis()))
        touchLog()
    }

    /**
     * Първия път (след обновяване от версия без статистика) броячите се попълват от записите в лога,
     * за да не започва екранът празен. После файлът винаги съществува, дори след [resetStats].
     * Повреден файл не се презаписва направо: остава копие в stats.txt.bad.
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

    /** Записва във временен файл и го преименува. Ако преименуването не успее, опитва пак след изтриване. */
    private fun writeAtomic(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        if (tmp.renameTo(file)) return
        file.delete()
        if (!tmp.renameTo(file)) throw IOException("could not rename $tmp to $file")
    }

    /** Колко обаждания са блокирани общо. Не се ограничава до [MAX] и не се нулира от [clear]. */
    fun totalBlocked(): Long = synchronized(LOCK) {
        // Лога четем само при версии без брояч, иначе стига стойността в настройките.
        if (prefs.contains(K_TOTAL)) prefs.getLong(K_TOTAL, 0) else counted(read()).toLong()
    }

    /** Версиите до 1.2 нямат брояч: тогава започваме от броя записи в лога. */
    private fun totalOr(logSize: Int): Long =
        if (prefs.contains(K_TOTAL)) prefs.getLong(K_TOTAL, 0) else logSize.toLong()

    /** Отворения екран се абонира тук, за да опресни списъка, щом се появи нов запис. */
    fun onLogChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_LOG_VERSION) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    /** Списъците може да се сменят и извън екрана: от бутона "Пускай този номер" в известие. */
    fun onListsChanged(listener: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == K_WHITE || key == K_BLACK || key == K_EXPIRES || key == K_NOTES) listener() }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    fun removeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(l)

    private fun touchLog() = prefs.edit().putLong(K_LOG_VERSION, System.nanoTime()).apply()

    /** Най-новите първи. */
    fun blocked(): List<Entry> = synchronized(LOCK) { read().asReversed() }

    /** Изтрива списъка, но пази общия брояч и статистиката (записва ги, ако още ги няма). */
    fun clear() = synchronized(LOCK) {
        val log = read()
        prefs.edit().putLong(K_TOTAL, totalOr(counted(log))).apply()
        statsStep { readStats(log) }
        logFile.delete()
        touchLog()
    }

    /**
     * Пуснатото обаждане в "Последни обаждания" (последните [RECENT_MAX]), за да се блокира номерът
     * с едно натискане. Като лога на блокираните: остава само на телефона и се трие с [clearRecent].
     */
    fun addRecent(number: String, reason: String) = synchronized(LOCK) {
        val entries = (read(recentFile) + Entry(System.currentTimeMillis(), number, reason)).takeLast(RECENT_MAX)
        writeAtomic(recentFile, entries.joinToString("") { "${it.time}\t${clean(it.number)}\t${clean(it.reason)}\n" })
        touchRecent()
    }

    /** Най-новите първи. */
    fun recent(): List<Entry> = synchronized(LOCK) { read(recentFile).asReversed() }

    fun clearRecent() = synchronized(LOCK) {
        recentFile.delete()
        touchRecent()
    }

    /** Като [onLogChanged], но за "Последни обаждания": пуснатото обаждане не презарежда лога и статистиката. */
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

        /** Денят от 1970-01-01 по местно време. */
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
 * REJECT: обаждането се прекъсва и не звъни. SILENCE: телефонът го показва, без да звъни, обаждащият
 * се чува сигнал, докато не се откаже, а в списъка с обаждания то остава като пропуснато.
 */
enum class BlockAction { REJECT, SILENCE }
