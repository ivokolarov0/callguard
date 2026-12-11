package bg.callguard

/** Откъде идва номерът. LOCAL = национален формат (0888…) или къс номер (112, 1xx). */
enum class Origin { BULGARIA, LOCAL, FOREIGN, HIDDEN }

data class Settings(
    val enabled: Boolean = true,
    val allowContacts: Boolean = true,
    val allowHidden: Boolean = true,
)

/**
 * Списъци, които потребителят попълва сам. Всеки запис е номер в каноничен вид ([NumberRules.canonical])
 * или префикс със `*` накрая (`+44*`, `+359700*`).
 */
data class NumberLists(
    val white: Set<String> = emptySet(),
    val black: Set<String> = emptySet(),
)

/** Защо е взето решението. Текстът за потребителя е в ресурсите (MainActivity.reasonRes), за да се превежда. */
enum class Reason {
    FILTER_OFF, BULGARIAN, LOCAL, HIDDEN_ALLOWED, HIDDEN, WHITELIST, BLACKLIST, FOREIGN_CONTACT, FOREIGN, ERROR,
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

    fun origin(raw: String?): Origin {
        val n = normalize(raw)
        return when {
            n.isEmpty() -> Origin.HIDDEN
            n.startsWith("+359") || n.startsWith("00359") -> Origin.BULGARIA
            n.startsWith("+") || n.startsWith("00") -> Origin.FOREIGN
            else -> Origin.LOCAL
        }
    }

    /**
     * Един и същ номер в различни формати става еднакъв, за да се сравнява със списъците:
     * 0888…, 00359888… и +359888… стават +359888…; 0044… става +44…; късите номера остават същите.
     */
    fun canonical(raw: String?): String {
        val n = normalize(raw)
        return when {
            n.startsWith("+") -> n
            n.startsWith("00") -> "+" + n.substring(2)
            n.startsWith("0") -> "+359" + n.substring(1)
            else -> n
        }
    }

    /** Запис за списък от това, което е въвел потребителят: номер или префикс със `*` накрая. null, ако няма номер. */
    fun listPattern(input: String): String? {
        val t = input.trim()
        val prefix = t.endsWith("*")
        val c = canonical(t.trimEnd('*', ' '))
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

    /** Контактите трябва да се проверят само ако от тях зависи решението. */
    fun needsContactCheck(raw: String?, settings: Settings): Boolean =
        settings.enabled && settings.allowContacts && origin(raw) == Origin.FOREIGN

    /**
     * Ред на проверките: скрит номер -> бял/черен списък -> държава -> контакти.
     * [Settings.enabled] изключва само блокирането на чужди номера: списъците и правилото за скрити
     * номера работят винаги, за да може приложението да се ползва и само със собствени списъци.
     * Ако номерът съвпада и с двата списъка, печели по-конкретният запис (точен номер пред префикс,
     * по-дълъг префикс пред по-къс); при равенство печели белият.
     */
    fun decide(raw: String?, isContact: Boolean, settings: Settings, lists: NumberLists = NumberLists()): Verdict {
        val origin = origin(raw)
        if (origin == Origin.HIDDEN) {
            return if (settings.allowHidden) Verdict(true, origin, Reason.HIDDEN_ALLOWED)
            else Verdict(false, origin, Reason.HIDDEN)
        }
        val number = canonical(raw)
        val white = bestMatch(lists.white, number)
        val black = bestMatch(lists.black, number)
        if (white >= 0 && white >= black) return Verdict(true, origin, Reason.WHITELIST)
        if (black >= 0) return Verdict(false, origin, Reason.BLACKLIST)
        return when (origin) {
            Origin.BULGARIA -> Verdict(true, origin, Reason.BULGARIAN)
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
