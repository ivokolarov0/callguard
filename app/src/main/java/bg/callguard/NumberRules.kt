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
)

/** Какво да пише в известието за пуснато обаждане: държавата и дали номерът е в белия списък. */
data class CallerNotice(val country: Country, val allowedList: Boolean)

/**
 * Списъци, които потребителят попълва сам. Всеки запис е номер в каноничен вид ([NumberRules.canonical])
 * или префикс със `*` накрая (`+44*`, `+359700*`).
 */
data class NumberLists(
    val white: Set<String> = emptySet(),
    val black: Set<String> = emptySet(),
)

/** Защо е взето решението. Текстът за потребителя е в ресурсите (MainActivity.reasonText), за да се превежда. */
enum class Reason {
    FILTER_OFF, HOME, LOCAL, HIDDEN_ALLOWED, HIDDEN, WHITELIST, BLACKLIST, FOREIGN_CONTACT, FOREIGN, ERROR;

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

    /** Контактите трябва да се проверят преди отговора само ако от тях зависи решението. */
    fun needsContactCheck(raw: String?, settings: Settings): Boolean =
        settings.enabled && settings.allowContacts && origin(raw, settings.home) == Origin.FOREIGN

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
     * Ред на проверките: скрит номер -> бял/черен списък -> държава -> контакти.
     * [Settings.enabled] изключва само блокирането на чужди номера: списъците и правилото за скрити
     * номера работят винаги, за да може приложението да се ползва и само със собствени списъци.
     * Ако номерът съвпада и с двата списъка, печели по-конкретният запис (точен номер пред префикс,
     * по-дълъг префикс пред по-къс); при равенство печели белият.
     */
    fun decide(raw: String?, isContact: Boolean, settings: Settings, lists: NumberLists = NumberLists()): Verdict {
        val origin = origin(raw, settings.home)
        if (origin == Origin.HIDDEN) {
            return if (settings.allowHidden) Verdict(true, origin, Reason.HIDDEN_ALLOWED)
            else Verdict(false, origin, Reason.HIDDEN)
        }
        val number = canonical(raw, settings.home)
        val white = bestMatch(lists.white, number)
        val black = bestMatch(lists.black, number)
        if (white >= 0 && white >= black) return Verdict(true, origin, Reason.WHITELIST)
        if (black >= 0) return Verdict(false, origin, Reason.BLACKLIST)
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
