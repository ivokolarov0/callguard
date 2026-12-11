package bg.callguard

/** Откъде идва номерът. LOCAL = национален формат (0888…) или къс номер (112, 1xx). */
enum class Origin { BULGARIA, LOCAL, FOREIGN, HIDDEN }

data class Settings(
    val enabled: Boolean = true,
    val allowContacts: Boolean = true,
    val allowHidden: Boolean = true,
)

data class Verdict(val allow: Boolean, val origin: Origin, val reason: String)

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

    /** Контактите трябва да се проверят само ако от тях зависи решението. */
    fun needsContactCheck(raw: String?, settings: Settings): Boolean =
        settings.enabled && settings.allowContacts && origin(raw) == Origin.FOREIGN

    fun decide(raw: String?, isContact: Boolean, settings: Settings): Verdict {
        val origin = origin(raw)
        if (!settings.enabled) return Verdict(true, origin, "филтърът е изключен")
        return when (origin) {
            Origin.BULGARIA -> Verdict(true, origin, "български номер")
            Origin.LOCAL -> Verdict(true, origin, "местен номер")
            Origin.HIDDEN ->
                if (settings.allowHidden) Verdict(true, origin, "скрит номер, разрешен")
                else Verdict(false, origin, "скрит номер")
            Origin.FOREIGN ->
                if (settings.allowContacts && isContact) Verdict(true, origin, "чужд номер от контактите")
                else Verdict(false, origin, "чужд номер")
        }
    }
}
