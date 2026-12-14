package bg.callguard

/**
 * Where the number comes from relative to the selected country. LOCAL = national format (0888…) or a
 * short number (112, 1xx): such a number is always from the home network.
 */
enum class Origin { HOME, LOCAL, FOREIGN, HIDDEN }

data class Settings(
    /** Block numbers from outside [home]. The lists and hidden numbers do not depend on this. */
    val enabled: Boolean = true,
    val allowContacts: Boolean = true,
    val allowHidden: Boolean = true,
    /** The user's country: its numbers are not foreign, and the national format gets its code added. */
    val home: Country = Countries.DEFAULT,
    /** A notification with the country when a call from an unknown foreign number is let through. */
    val showCountry: Boolean = false,
    /**
     * Block every number that is not in the contacts. Does not depend on [enabled], like the lists and
     * hidden numbers. Short numbers (112, 1xx) always get through.
     */
    val onlyContacts: Boolean = false,
    /**
     * Protection is paused ([Protection]): every call goes through, without looking at the other rules.
     * Store reads it from [Store.pausedUntil], but does not save it with the other settings.
     */
    val paused: Boolean = false,
    /**
     * The schedule modes active right now ([Schedules.modes]). Store works them out on read from the
     * phone's clock, but does not save them with the other settings.
     */
    val schedule: Set<ScheduleMode> = emptySet(),
)

/** What the notification for an allowed call says: the country and whether the number is in the whitelist. */
data class CallerNotice(val country: Country, val allowedList: Boolean)

/**
 * Lists the user fills in themselves. Each entry is a number in canonical form ([NumberRules.canonical])
 * or a prefix ending in `*` (`+44*`, `+359700*`).
 *
 * [expires] keeps the end of temporary entries (an instant in ms): the entry applies until then, exclusive.
 * An entry without an end in [expires] is permanent. An entry is in at most one list, so one table is enough.
 *
 * [notes] keeps the user's notes on entries ("dentist") the same way: an entry without a note has no
 * row in the table. A note is a single line ([ListNotes.clean]).
 */
data class NumberLists(
    val white: Set<String> = emptySet(),
    val black: Set<String> = emptySet(),
    val expires: Map<String, Long> = emptyMap(),
    val notes: Map<String, String> = emptyMap(),
) {
    fun isExpired(pattern: String, now: Long): Boolean = expires[pattern]?.let { it <= now } == true

    /** Without the expired entries. If there are none, returns the same object. */
    fun active(now: Long): NumberLists {
        if (expires.values.none { it <= now }) return this
        return NumberLists(
            white = white.filterNotTo(HashSet()) { isExpired(it, now) },
            black = black.filterNotTo(HashSet()) { isExpired(it, now) },
            expires = expires.filterValues { it > now },
            notes = notes.filterKeys { !isExpired(it, now) },
        )
    }

    /**
     * Adds the entry to one list and removes it from the other. [until] = 0: permanent, otherwise its end.
     * Adding again changes the end, i.e. a temporary entry can become permanent and vice versa.
     * With [note] = null the note stays the same (also when moving from the other list), otherwise it is
     * replaced; an empty one removes it.
     */
    fun with(white: Boolean, pattern: String, until: Long = 0, note: String? = null): NumberLists {
        val expires = if (until == 0L) expires - pattern else expires + (pattern to until)
        val notes = if (note == null) notes else notesWith(pattern, note)
        return if (white) NumberLists(this.white + pattern, black - pattern, expires, notes)
        else NumberLists(this.white - pattern, black + pattern, expires, notes)
    }

    fun without(white: Boolean, pattern: String): NumberLists =
        if (white) copy(white = this.white - pattern, expires = expires - pattern, notes = notes - pattern)
        else copy(black = black - pattern, expires = expires - pattern, notes = notes - pattern)

    fun isListed(pattern: String): Boolean = pattern in white || pattern in black

    /** Changes the entry's note, in whichever list it is. An empty note removes it. If the entry is missing, nothing changes. */
    fun withNote(pattern: String, note: String): NumberLists =
        if (isListed(pattern)) copy(notes = notesWith(pattern, note)) else this

    /** The entry's note, or null if it has none. */
    fun noteOf(pattern: String?): String? = pattern?.let { notes[it] }?.takeIf { it.isNotEmpty() }

    private fun notesWith(pattern: String, note: String): Map<String, String> {
        val clean = ListNotes.clean(note)
        return if (clean.isEmpty()) notes - pattern else notes + (pattern to clean)
    }

    /** The earliest end of a temporary entry, or null if there are none. */
    fun nextExpiry(): Long? = expires.values.minOrNull()

    /** When some "… left" text will change ([TimeLeft.nextChange]), or null if there are no temporary entries. */
    fun nextTimeLeftChange(now: Long): Long? = expires.values.minOfOrNull { TimeLeft.nextChange(it, now) }

    /** [expires] as "end\tentry" lines for SharedPreferences. Entries not in the lists are dropped. */
    fun serializeExpires(): Set<String> =
        expires.filterKeys { it in white || it in black }.mapTo(HashSet()) { (pattern, until) -> "$until\t$pattern" }

    /** [notes] as "entry\tnote" lines for SharedPreferences. Entries not in the lists are dropped. */
    fun serializeNotes(): Set<String> =
        notes.filterKeys { isListed(it) }.mapTo(HashSet()) { (pattern, note) -> "$pattern\t${ListNotes.clean(note)}" }

    companion object {
        /** The reverse of [serializeNotes]. Corrupt and empty lines are skipped. */
        fun parseNotes(lines: Set<String>?): Map<String, String> = lines.orEmpty().mapNotNull { line ->
            val pattern = line.substringBefore('\t')
            val note = ListNotes.clean(line.substringAfter('\t', ""))
            if (pattern.isEmpty() || note.isEmpty()) null else pattern to note
        }.toMap()

        /** The reverse of [serializeExpires]. Corrupt lines are skipped: their entry becomes permanent. */
        fun parseExpires(lines: Set<String>?): Map<String, Long> = lines.orEmpty().mapNotNull { line ->
            val until = line.substringBefore('\t').toLongOrNull() ?: return@mapNotNull null
            val pattern = line.substringAfter('\t', "")
            if (pattern.isEmpty() || until <= 0) null else pattern to until
        }.toMap()
    }
}

/** How long until a temporary entry ends, rounded up, in the most suitable unit. */
data class TimeLeft(val amount: Int, val unit: Unit) {
    enum class Unit { MINUTES, HOURS, DAYS }

    companion object {
        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR

        /** Above this the remainder is in days: an entry "for 1 day" shows "1 day", not "24 hours". */
        private const val DAYS_ABOVE = 23 * HOUR

        /** Up to an hour: in minutes; up to [DAYS_ABOVE]: in hours; otherwise in days. An expired entry is "1 minute". */
        fun of(until: Long, now: Long): TimeLeft {
            val left = (until - now).coerceAtLeast(1)
            val unit = unitFor(left)
            return TimeLeft(up(left, unitMs(unit)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), unit)
        }

        /**
         * The instant the text from [of] will change (down by one unit or to a smaller unit).
         * At the latest it is [until]. The screen refreshes then, not every minute.
         */
        fun nextChange(until: Long, now: Long): Long {
            val left = until - now
            if (left <= 0) return now
            val unit = unitFor(left)
            val ms = unitMs(unit)
            var delay = left - (up(left, ms) - 1) * ms
            val below = when (unit) {
                Unit.DAYS -> DAYS_ABOVE
                Unit.HOURS -> HOUR
                Unit.MINUTES -> 0
            }
            delay = minOf(delay, left - below)
            return now + delay
        }

        private fun unitFor(left: Long) = when {
            left <= HOUR -> Unit.MINUTES
            left <= DAYS_ABOVE -> Unit.HOURS
            else -> Unit.DAYS
        }

        private fun unitMs(unit: Unit) = when (unit) {
            Unit.MINUTES -> MINUTE
            Unit.HOURS -> HOUR
            Unit.DAYS -> DAY
        }

        private fun up(left: Long, unit: Long) = (left + unit - 1) / unit
    }
}

/** Why the decision was made. The user-facing text is in the resources (Texts.reason), so it can be translated. */
enum class Reason {
    FILTER_OFF, HOME, LOCAL, HIDDEN_ALLOWED, HIDDEN, WHITELIST, BLACKLIST, FOREIGN_CONTACT, FOREIGN, NOT_CONTACT, ERROR, PAUSED,

    /** Blocked by a schedule ("whitelist only" or "whitelist and contacts"). */
    SCHEDULE,

    /** Would have rung, but the "silence all" schedule silences it, whatever is chosen for blocked calls. */
    SCHEDULE_SILENCED;

    companion object {
        /** The reason from the log. Entries up to version 1.1 store it as Bulgarian text, not as a code. */
        fun of(code: String): Reason? = entries.firstOrNull { it.name == code } ?: LEGACY[code]

        private val LEGACY = mapOf(
            "филтърът е изключен" to FILTER_OFF,
            "български номер" to HOME,
            "местен номер" to LOCAL,
            "скрит номер, разрешен" to HIDDEN_ALLOWED,
            "скрит номер" to HIDDEN,
            "в белия списък" to WHITELIST,
            "в черния списък" to BLACKLIST,
            "чужд номер от контактите" to FOREIGN_CONTACT,
            "чужд номер" to FOREIGN,
            "грешка при проверката" to ERROR,
        )
    }
}

data class Verdict(val allow: Boolean, val origin: Origin, val reason: Reason)

/** Pure logic without Android dependencies, so it can be tested with plain unit tests. */
object NumberRules {

    /** "+44…@ims.domain;user=phone" -> "+44…". Digits from the domain must not end up in the number. */
    fun stripSipParts(raw: String?): String? = raw?.substringBefore('@')?.substringBefore(';')

    /** Keeps only the digits and a leading `+`. "anonymous", "" and null become "". */
    fun normalize(raw: String?): String {
        val number = stripSipParts(raw) ?: return ""
        val sb = StringBuilder()
        for (c in number) {
            when {
                c in '0'..'9' -> sb.append(c)
                c == '+' && sb.isEmpty() -> sb.append(c)
            }
        }
        return if (sb.length == 1 && sb[0] == '+') "" else sb.toString()
    }

    /** A normalized number with an international prefix (00…, 011… in the US) -> +…; null if it is national. */
    private fun international(n: String, home: Country): String? = when {
        n.startsWith("+") -> n
        home.exit != "00" && n.startsWith(home.exit) -> "+" + n.substring(home.exit.length)
        n.startsWith("00") -> "+" + n.substring(2)
        else -> null
    }

    fun origin(raw: String?, home: Country): Origin {
        val n = normalize(raw)
        if (n.isEmpty()) return Origin.HIDDEN
        val intl = international(n, home) ?: return Origin.LOCAL
        // By the longest code: for the US +1 876… is Jamaica, and for Russia +7 7… is Kazakhstan, i.e. foreign.
        return if (Countries.forNumber(intl, home)?.code == home.code) Origin.HOME else Origin.FOREIGN
    }

    /**
     * The same number in different formats becomes identical, so it can be compared with the lists.
     * For Bulgaria 0888…, 00359888… and +359888… become +359888…; 0044… becomes +44…; 112 becomes +359112.
     */
    fun canonical(raw: String?, home: Country): String {
        val n = normalize(raw)
        if (n.isEmpty()) return n
        international(n, home)?.let { return it }
        val rest = if (home.trunk.isNotEmpty() && n.startsWith(home.trunk)) n.substring(home.trunk.length) else n
        // In NANP the full national number is 10 digits and carries the area code itself (876… for Jamaica).
        if (home.nanp && rest.length == 10) return "+1$rest"
        return "+" + home.code + rest
    }

    /** A list entry from what the user typed: a number or a prefix ending in `*`. null if there is no number. */
    fun listPattern(input: String, home: Country): String? {
        val t = input.trim()
        val prefix = t.endsWith("*")
        val c = canonical(t.trimEnd('*', ' '), home)
        if (c.none { it in '0'..'9' }) return null
        return if (prefix) "$c*" else c
    }

    /** -1 = no match; the prefix length; Int.MAX_VALUE = exact number. Higher is more specific. */
    private fun matchScore(pattern: String, number: String): Int = when {
        pattern.endsWith("*") -> pattern.dropLast(1).let { if (number.startsWith(it)) it.length else -1 }
        pattern == number -> Int.MAX_VALUE
        else -> -1
    }

    private fun bestMatch(list: Set<String>, number: String): Int = list.maxOfOrNull { matchScore(it, number) } ?: -1

    /** The most digits a short number has (112, 1xx, 116 000). */
    private const val SHORT_MAX = 6

    /** In countries with such short numbers ([SMALL_NUMBERING]) only a number up to this many digits is short (112, 999). */
    private const val EMERGENCY_MAX = 3

    /**
     * Countries where even ordinary numbers have up to [SHORT_MAX] digits (Falklands 5, Niue 4,
     * Andorra 6…). There the length does not tell a service number from a subscriber.
     */
    private val SMALL_NUMBERING = setOf(
        "AD", "CK", "FK", "FO", "GL", "KI", "NC", "NF", "NU", "PM",
        "SB", "SH", "SR", "TK", "TO", "TV", "VU", "WF", "WS",
    )

    /**
     * A short number: no country code and up to [SHORT_MAX] digits (112, 150, 1888), and in the
     * [SMALL_NUMBERING] countries up to [EMERGENCY_MAX] digits.
     */
    fun isShort(raw: String?, home: Country): Boolean {
        val n = normalize(raw)
        val max = if (home.iso in SMALL_NUMBERING) EMERGENCY_MAX else SHORT_MAX
        return n.isNotEmpty() && international(n, home) == null && n.length <= max
    }

    /**
     * Contacts need checking before responding only if the decision depends on them: with
     * "Only contacts" (or a "whitelist and contacts" schedule) for every number that is not hidden,
     * short or decided by the lists, and otherwise only for foreign numbers. With a "whitelist only"
     * schedule contacts do not help: every such number is blocked.
     */
    fun needsContactCheck(
        raw: String?,
        settings: Settings,
        lists: NumberLists = NumberLists(),
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        if (settings.paused) return false
        val origin = origin(raw, settings.home)
        if (origin == Origin.HIDDEN || listVerdict(raw, origin, settings, lists.active(now)) != null) return false
        if (isShort(raw, settings.home)) return false
        val filter = Schedules.filter(settings.schedule)
        if (filter == ScheduleMode.ALLOWED_LIST) return false
        if (settings.onlyContacts || filter == ScheduleMode.LIST_AND_CONTACTS) return true
        return settings.enabled && settings.allowContacts && origin == Origin.FOREIGN
    }

    /**
     * The decision from the whitelist and blacklist, or null if the number is in neither. If it matches both,
     * the more specific entry wins (exact number over prefix, longer prefix over shorter); on a tie
     * the whitelist wins.
     */
    private fun listVerdict(raw: String?, origin: Origin, settings: Settings, lists: NumberLists): Verdict? {
        val number = canonical(raw, settings.home)
        val white = bestMatch(lists.white, number)
        val black = bestMatch(lists.black, number)
        if (white >= 0 && white >= black) return Verdict(true, origin, Reason.WHITELIST)
        if (black >= 0) return Verdict(false, origin, Reason.BLACKLIST)
        return null
    }

    /**
     * The entry from [list] that matches the number: the most specific one, as in the decision. null if none.
     * It determines the note shown next to a blocked call and next to the "Check a number" result.
     */
    fun matchingPattern(raw: String?, home: Country, list: Set<String>): String? {
        val number = canonical(raw, home)
        if (number.isEmpty()) return null
        return list.map { it to matchScore(it, number) }.filter { it.second >= 0 }.maxByOrNull { it.second }?.first
    }

    /**
     * The note of the entry that made the decision ([Reason.WHITELIST] or [Reason.BLACKLIST]),
     * or null. [pattern] is the entry saved when blocking ([Store.Entry.pattern]): the note is its
     * note while it stays in the same list. Without it (entries from before notes, "Check a number") the
     * entry that matches now is looked up.
     */
    fun listNote(raw: String?, reason: Reason, home: Country, lists: NumberLists, pattern: String = ""): String? {
        val list = when (reason) {
            Reason.WHITELIST -> lists.white
            Reason.BLACKLIST -> lists.black
            else -> return null
        }
        val entry = if (pattern.isNotEmpty()) pattern.takeIf { it in list } else matchingPattern(raw, home, list)
        return lists.noteOf(entry)
    }

    /** The number is in the whitelist or blacklist, as an exact number or by prefix. */
    fun isListed(raw: String?, home: Country, lists: NumberLists, now: Long = System.currentTimeMillis()): Boolean {
        val number = canonical(raw, home)
        val active = lists.active(now)
        return number.isNotEmpty() && (bestMatch(active.white, number) >= 0 || bestMatch(active.black, number) >= 0)
    }

    /**
     * An allowed call goes into "Recent calls" if it was decided by the country rule, as a contact
     * or by the pause: from there the number can be blocked with one tap. Numbers from the lists are already
     * decided, a hidden number cannot be blocked, and short ones (112) must not be. During a pause a number
     * from the blacklist also gets through, but is not added: otherwise it would push unknown numbers out of the file.
     */
    fun isRecentCall(
        raw: String?,
        verdict: Verdict,
        home: Country,
        lists: NumberLists = NumberLists(),
        now: Long = System.currentTimeMillis(),
    ): Boolean =
        verdict.allow &&
            verdict.reason in RECENT_REASONS &&
            verdict.origin != Origin.HIDDEN &&
            !isShort(raw, home) &&
            !(verdict.reason == Reason.PAUSED && isListed(raw, home, lists, now))

    private val RECENT_REASONS = setOf(Reason.HOME, Reason.LOCAL, Reason.FOREIGN_CONTACT, Reason.FILTER_OFF, Reason.PAUSED)

    /**
     * A "Call from Austria" notification for an allowed call from a foreign number not in the contacts.
     * None for numbers from the home country or for contacts: there the phone shows enough itself.
     * With `isContact = false` it tells whether a contacts lookup for the notification makes sense at all.
     */
    fun callerNotice(raw: String?, isContact: Boolean, verdict: Verdict, settings: Settings): CallerNotice? {
        if (!settings.showCountry || !verdict.allow || verdict.origin != Origin.FOREIGN || isContact) return null
        val country = Countries.forNumber(canonical(raw, settings.home), settings.home) ?: return null
        return CallerNotice(country, allowedList = verdict.reason == Reason.WHITELIST)
    }

    /**
     * Order of checks: pause -> hidden number -> whitelist/blacklist -> schedule -> only contacts ->
     * country -> foreign contacts -> "silence all" schedule.
     * The pause lets everything through, the blacklist and hidden numbers too; a whitelisted number is still WHITELIST.
     * [Settings.enabled] turns off only the blocking of foreign numbers: the lists, the hidden number rule
     * and "Only contacts" always work, so the app can also be used without the country filter.
     * [contactsReadable] = false (no contacts access) disables "Only contacts" and the "whitelist and
     * contacts" schedule: better to let a stranger ring than to block every contact.
     * Schedules ([Settings.schedule]) only add restrictions, and short numbers (112) ring even then.
     * Temporary list entries that have expired by [now] do not count.
     */
    fun decide(
        raw: String?,
        isContact: Boolean,
        settings: Settings,
        lists: NumberLists = NumberLists(),
        contactsReadable: Boolean = true,
        now: Long = System.currentTimeMillis(),
    ): Verdict {
        @Suppress("NAME_SHADOWING")
        val lists = lists.active(now)
        val origin = origin(raw, settings.home)
        if (settings.paused) {
            // The whitelist lets it through even without a pause: the reason stays so the notification says "in the list".
            return listVerdict(raw, origin, settings, lists)?.takeIf { it.allow } ?: Verdict(true, origin, Reason.PAUSED)
        }
        val verdict = rules(raw, origin, isContact, settings, lists, contactsReadable)
        // "Silence all" does not block more: it silences what would otherwise ring.
        val silenceAll = ScheduleMode.SILENCE_ALL in settings.schedule
        return if (verdict.allow && silenceAll && !isShort(raw, settings.home)) {
            Verdict(false, origin, Reason.SCHEDULE_SILENCED)
        } else {
            verdict
        }
    }

    private fun rules(
        raw: String?,
        origin: Origin,
        isContact: Boolean,
        settings: Settings,
        lists: NumberLists,
        contactsReadable: Boolean,
    ): Verdict {
        val filter = Schedules.filter(settings.schedule)
        if (origin == Origin.HIDDEN) {
            return when {
                !settings.allowHidden -> Verdict(false, origin, Reason.HIDDEN)
                // A hidden number is neither in the whitelist nor in the contacts. Without contacts access
                // the "whitelist and contacts" schedule blocks nobody, hidden numbers included.
                filter == ScheduleMode.ALLOWED_LIST ||
                    (filter == ScheduleMode.LIST_AND_CONTACTS && contactsReadable) -> Verdict(false, origin, Reason.SCHEDULE)
                else -> Verdict(true, origin, Reason.HIDDEN_ALLOWED)
            }
        }
        listVerdict(raw, origin, settings, lists)?.let { return it }
        val short = isShort(raw, settings.home)
        if (!short) {
            val scheduleBlocks = when (filter) {
                ScheduleMode.ALLOWED_LIST -> true
                ScheduleMode.LIST_AND_CONTACTS -> contactsReadable && !isContact
                else -> false
            }
            if (scheduleBlocks) return Verdict(false, origin, Reason.SCHEDULE)
        }
        if (settings.onlyContacts && contactsReadable && !isContact && !short) {
            return Verdict(false, origin, Reason.NOT_CONTACT)
        }
        return when (origin) {
            Origin.HOME -> Verdict(true, origin, Reason.HOME)
            Origin.LOCAL -> Verdict(true, origin, Reason.LOCAL)
            Origin.FOREIGN -> when {
                !settings.enabled -> Verdict(true, origin, Reason.FILTER_OFF)
                settings.allowContacts && isContact -> Verdict(true, origin, Reason.FOREIGN_CONTACT)
                else -> Verdict(false, origin, Reason.FOREIGN)
            }
            Origin.HIDDEN -> error("handled above")
        }
    }
}
