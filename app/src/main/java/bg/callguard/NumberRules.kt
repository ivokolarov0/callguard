package bg.callguard

/**
 * Откъде идва номерът спрямо избраната държава. LOCAL = национален формат (0888…) или къс номер
 * (112, 1xx): такъв номер винаги е от своята мрежа.
 */
enum class Origin { HOME, LOCAL, FOREIGN, HIDDEN }

data class Settings(
    /** Блокирай номерата извън [home]. Списъците и скритите номера не зависят от това. */
    val enabled: Boolean = true,
    val allowContacts: Boolean = true,
    val allowHidden: Boolean = true,
    /** Държавата на потребителя: нейните номера не са чужди, а националният формат се допълва с кода ѝ. */
    val home: Country = Countries.DEFAULT,
    /** Известие с държавата при пуснато обаждане от чужд непознат номер. */
    val showCountry: Boolean = false,
    /**
     * Блокирай всеки номер, който не е в контактите. Не зависи от [enabled], както списъците и
     * скритите номера. Късите номера (112, 1xx) винаги минават.
     */
    val onlyContacts: Boolean = false,
    /**
     * Защитата е на пауза ([Protection]): всяко обаждане минава, без да се гледат другите правила.
     * Store го чете от [Store.pausedUntil], но не го записва с останалите настройки.
     */
    val paused: Boolean = false,
    /**
     * Режимите на графиците, активни в момента ([Schedules.modes]). Store ги смята при четене по
     * часовника на телефона, но не ги записва с останалите настройки.
     */
    val schedule: Set<ScheduleMode> = emptySet(),
)

/** Какво да пише в известието за пуснато обаждане: държавата и дали номерът е в белия списък. */
data class CallerNotice(val country: Country, val allowedList: Boolean)

/**
 * Списъци, които потребителят попълва сам. Всеки запис е номер в каноничен вид ([NumberRules.canonical])
 * или префикс със `*` накрая (`+44*`, `+359700*`).
 *
 * [expires] пази края на временните записи (миг във времето, в ms): записът важи до него, без него.
 * Запис без край в [expires] е постоянен. Един запис е най-много в единия списък, затова стига една таблица.
 *
 * [notes] пази бележките на потребителя към записите ("зъболекар"), по същия начин: запис без
 * бележка няма ред в таблицата. Бележката е един ред ([ListNotes.clean]).
 */
data class NumberLists(
    val white: Set<String> = emptySet(),
    val black: Set<String> = emptySet(),
    val expires: Map<String, Long> = emptyMap(),
    val notes: Map<String, String> = emptyMap(),
) {
    fun isExpired(pattern: String, now: Long): Boolean = expires[pattern]?.let { it <= now } == true

    /** Без изтеклите записи. Ако няма такива, връща същия обект. */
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
     * Добавя записа в единия списък и го маха от другия. [until] = 0: постоянен, иначе краят му.
     * Повторното добавяне сменя края, т.е. временен запис може да стане постоянен и обратно.
     * С [note] = null бележката остава същата (и при преместване от другия списък), иначе се сменя;
     * празна я маха.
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

    /** Сменя бележката на записа, в който от двата списъка да е. Празна я маха. Ако записа го няма, нищо не се сменя. */
    fun withNote(pattern: String, note: String): NumberLists =
        if (isListed(pattern)) copy(notes = notesWith(pattern, note)) else this

    /** Бележката на записа или null, ако няма. */
    fun noteOf(pattern: String?): String? = pattern?.let { notes[it] }?.takeIf { it.isNotEmpty() }

    private fun notesWith(pattern: String, note: String): Map<String, String> {
        val clean = ListNotes.clean(note)
        return if (clean.isEmpty()) notes - pattern else notes + (pattern to clean)
    }

    /** Най-ранният край на временен запис или null, ако няма временни. */
    fun nextExpiry(): Long? = expires.values.minOrNull()

    /** Кога ще се смени някой текст "Остават…" ([TimeLeft.nextChange]) или null, ако няма временни записи. */
    fun nextTimeLeftChange(now: Long): Long? = expires.values.minOfOrNull { TimeLeft.nextChange(it, now) }

    /** [expires] като редове "край\tзапис" за SharedPreferences. Записи, които не са в списъците, отпадат. */
    fun serializeExpires(): Set<String> =
        expires.filterKeys { it in white || it in black }.mapTo(HashSet()) { (pattern, until) -> "$until\t$pattern" }

    /** [notes] като редове "запис\tбележка" за SharedPreferences. Записи, които не са в списъците, отпадат. */
    fun serializeNotes(): Set<String> =
        notes.filterKeys { isListed(it) }.mapTo(HashSet()) { (pattern, note) -> "$pattern\t${ListNotes.clean(note)}" }

    companion object {
        /** Обратното на [serializeNotes]. Повредените и празните редове се пропускат. */
        fun parseNotes(lines: Set<String>?): Map<String, String> = lines.orEmpty().mapNotNull { line ->
            val pattern = line.substringBefore('\t')
            val note = ListNotes.clean(line.substringAfter('\t', ""))
            if (pattern.isEmpty() || note.isEmpty()) null else pattern to note
        }.toMap()

        /** Обратното на [serializeExpires]. Повредените редове се пропускат: записът им става постоянен. */
        fun parseExpires(lines: Set<String>?): Map<String, Long> = lines.orEmpty().mapNotNull { line ->
            val until = line.substringBefore('\t').toLongOrNull() ?: return@mapNotNull null
            val pattern = line.substringAfter('\t', "")
            if (pattern.isEmpty() || until <= 0) null else pattern to until
        }.toMap()
    }
}

/** Колко остава до края на временен запис, закръглено нагоре, в най-подходящата единица. */
data class TimeLeft(val amount: Int, val unit: Unit) {
    enum class Unit { MINUTES, HOURS, DAYS }

    companion object {
        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR

        /** Над толкова остатъкът е в дни: запис "за 1 ден" показва "1 ден", а не "24 часа". */
        private const val DAYS_ABOVE = 23 * HOUR

        /** До час: в минути; до [DAYS_ABOVE]: в часове; иначе в дни. Изтеклият запис е "1 минута". */
        fun of(until: Long, now: Long): TimeLeft {
            val left = (until - now).coerceAtLeast(1)
            val unit = unitFor(left)
            return TimeLeft(up(left, unitMs(unit)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), unit)
        }

        /**
         * Мигът, в който текстът от [of] ще се смени (с една единица надолу или към по-малка единица).
         * Най-късно е [until]. Екранът се опреснява тогава, а не през минута.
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

/** Защо е взето решението. Текстът за потребителя е в ресурсите (Texts.reason), за да се превежда. */
enum class Reason {
    FILTER_OFF, HOME, LOCAL, HIDDEN_ALLOWED, HIDDEN, WHITELIST, BLACKLIST, FOREIGN_CONTACT, FOREIGN, NOT_CONTACT, ERROR, PAUSED,

    /** Блокиран от график ("само белият списък" или "белият списък и контактите"). */
    SCHEDULE,

    /** Би звъннал, но графикът "заглуши всички" го заглушава, каквото и да е избрано за блокираните. */
    SCHEDULE_SILENCED;

    companion object {
        /** Причината от лога. Записите до версия 1.1 я пазят като български текст, а не като код. */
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

/** Чиста логика без Android зависимости, за да се тества с обикновени unit тестове. */
object NumberRules {

    /** "+44…@ims.domain;user=phone" -> "+44…". Цифрите от домейна не бива да влизат в номера. */
    fun stripSipParts(raw: String?): String? = raw?.substringBefore('@')?.substringBefore(';')

    /** Оставя само цифрите и водещия `+`. "anonymous", "" и null стават "". */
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

    /** Нормализиран номер с международен префикс (00…, 011… в САЩ) -> +…; null, ако е национален. */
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
        // По най-дългия код: за САЩ +1 876… е Ямайка, а за Русия +7 7… е Казахстан, т.е. чужди.
        return if (Countries.forNumber(intl, home)?.code == home.code) Origin.HOME else Origin.FOREIGN
    }

    /**
     * Един и същ номер в различни формати става еднакъв, за да се сравнява със списъците.
     * За България 0888…, 00359888… и +359888… стават +359888…; 0044… става +44…; 112 става +359112.
     */
    fun canonical(raw: String?, home: Country): String {
        val n = normalize(raw)
        if (n.isEmpty()) return n
        international(n, home)?.let { return it }
        val rest = if (home.trunk.isNotEmpty() && n.startsWith(home.trunk)) n.substring(home.trunk.length) else n
        // В NANP пълният национален номер е 10 цифри и сам носи областния код (876… за Ямайка).
        if (home.nanp && rest.length == 10) return "+1$rest"
        return "+" + home.code + rest
    }

    /** Запис за списък от това, което е въвел потребителят: номер или префикс със `*` накрая. null, ако няма номер. */
    fun listPattern(input: String, home: Country): String? {
        val t = input.trim()
        val prefix = t.endsWith("*")
        val c = canonical(t.trimEnd('*', ' '), home)
        if (c.none { it in '0'..'9' }) return null
        return if (prefix) "$c*" else c
    }

    /** -1 = не съвпада; дължина на префикса; Int.MAX_VALUE = точен номер. По-високото е по-конкретно. */
    private fun matchScore(pattern: String, number: String): Int = when {
        pattern.endsWith("*") -> pattern.dropLast(1).let { if (number.startsWith(it)) it.length else -1 }
        pattern == number -> Int.MAX_VALUE
        else -> -1
    }

    private fun bestMatch(list: Set<String>, number: String): Int = list.maxOfOrNull { matchScore(it, number) } ?: -1

    /** Най-много толкова цифри има къс номер (112, 1xx, 116 000). */
    private const val SHORT_MAX = 6

    /** В държави с такива кратки номера ([SMALL_NUMBERING]) къс е само номер до толкова цифри (112, 999). */
    private const val EMERGENCY_MAX = 3

    /**
     * Държави, в които и обикновените номера са до [SHORT_MAX] цифри (Фолкланди 5, Ниуе 4,
     * Андора 6…). Там дължината не отличава служебен номер от абонат.
     */
    private val SMALL_NUMBERING = setOf(
        "AD", "CK", "FK", "FO", "GL", "KI", "NC", "NF", "NU", "PM",
        "SB", "SH", "SR", "TK", "TO", "TV", "VU", "WF", "WS",
    )

    /**
     * Къс номер: без код на държава и до [SHORT_MAX] цифри (112, 150, 1888), а в държавите от
     * [SMALL_NUMBERING] до [EMERGENCY_MAX] цифри.
     */
    fun isShort(raw: String?, home: Country): Boolean {
        val n = normalize(raw)
        val max = if (home.iso in SMALL_NUMBERING) EMERGENCY_MAX else SHORT_MAX
        return n.isNotEmpty() && international(n, home) == null && n.length <= max
    }

    /**
     * Контактите трябва да се проверят преди отговора само ако от тях зависи решението: при
     * "Само контакти" (или график "белият списък и контактите") за всеки номер, който не е скрит,
     * къс или решен от списъците, а иначе само за чужди номера. При график "само белият списък"
     * контактите не помагат: всеки такъв номер се блокира.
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
     * Решението по белия и черния списък или null, ако номерът не е в тях. Ако съвпада и с двата,
     * печели по-конкретният запис (точен номер пред префикс, по-дълъг префикс пред по-къс); при
     * равенство печели белият.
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
     * Записът от [list], който съвпада с номера: най-конкретният, както при решението. null, ако няма.
     * По него се показва бележката до блокираното обаждане и до резултата от "Провери номер".
     */
    fun matchingPattern(raw: String?, home: Country, list: Set<String>): String? {
        val number = canonical(raw, home)
        if (number.isEmpty()) return null
        return list.map { it to matchScore(it, number) }.filter { it.second >= 0 }.maxByOrNull { it.second }?.first
    }

    /**
     * Бележката на записа, заради който е взето решението ([Reason.WHITELIST] или [Reason.BLACKLIST]),
     * или null. [pattern] е записът, запазен при блокирането ([Store.Entry.pattern]): бележката е
     * негова, докато е в същия списък. Без него (записи отпреди бележките, "Провери номер") се търси
     * записът, който съвпада сега.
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

    /** Номерът е в белия или черния списък, като точен номер или по префикс. */
    fun isListed(raw: String?, home: Country, lists: NumberLists, now: Long = System.currentTimeMillis()): Boolean {
        val number = canonical(raw, home)
        val active = lists.active(now)
        return number.isNotEmpty() && (bestMatch(active.white, number) >= 0 || bestMatch(active.black, number) >= 0)
    }

    /**
     * Пуснатото обаждане влиза в "Последни обаждания", ако е решено от правилото за държавата, като
     * контакт или от паузата: оттам номерът се блокира с едно натискане. Номерата от списъците вече са решени,
     * скритият номер не може да се блокира, а късите (112) не бива. По време на пауза номер от черния
     * списък също минава, но не влиза: иначе би изместил непознатите номера от файла.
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
     * Известие "Обаждане от Австрия" за пуснато обаждане от чужд номер, който не е в контактите.
     * За номера от своята държава и за контакти няма: там телефонът показва достатъчно сам.
     * С `isContact = false` казва дали изобщо има смисъл да се търси в контактите заради известието.
     */
    fun callerNotice(raw: String?, isContact: Boolean, verdict: Verdict, settings: Settings): CallerNotice? {
        if (!settings.showCountry || !verdict.allow || verdict.origin != Origin.FOREIGN || isContact) return null
        val country = Countries.forNumber(canonical(raw, settings.home), settings.home) ?: return null
        return CallerNotice(country, allowedList = verdict.reason == Reason.WHITELIST)
    }

    /**
     * Ред на проверките: пауза -> скрит номер -> бял/черен списък -> график -> само контакти ->
     * държава -> чужди контакти -> график "заглуши всички".
     * Паузата пуска всичко, и черния списък, и скритите номера; номер от белия списък пак е WHITELIST.
     * [Settings.enabled] изключва само блокирането на чужди номера: списъците, правилото за скрити
     * номера и "Само контакти" работят винаги, за да може приложението да се ползва и без филтъра по държава.
     * [contactsReadable] = false (няма достъп до контактите) спира "Само контакти" и графика "белият
     * списък и контактите": по-добре да звънне непознат, отколкото да се блокира всеки контакт.
     * Графиците ([Settings.schedule]) само добавят ограничения, а късите номера (112) звънят и тогава.
     * Временните записи в списъците, изтекли към [now], не се броят.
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
            // Белият списък пуска и без пауза: причината остава, за да пише "в списъка" в известието.
            return listVerdict(raw, origin, settings, lists)?.takeIf { it.allow } ?: Verdict(true, origin, Reason.PAUSED)
        }
        val verdict = rules(raw, origin, isContact, settings, lists, contactsReadable)
        // "Заглуши всички" не блокира повече: заглушава това, което иначе би звъннало.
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
                // Скритият номер не е нито в белия списък, нито в контактите. Без достъп до контактите
                // графикът "белият списък и контактите" не блокира никого, и скритите номера също.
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
