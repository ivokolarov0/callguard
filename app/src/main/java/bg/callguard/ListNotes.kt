package bg.callguard

import java.util.Locale

/** Бележките към записите в списъците ([NumberLists.notes]) и търсенето в списъците, без Android зависимости. */
object ListNotes {

    /** Колко знака най-много има бележката: колкото да се събере на един ред под номера. */
    const val MAX = 60

    /** Освен цифрите, знаците, с които се пише телефонен номер. */
    private const val NUMBER_CHARS = "+* -()./"

    /**
     * Един ред без табулации и нови редове, без празни места в краищата, до [MAX] знака. Така
     * бележката не може да счупи реда "запис\tбележка" в настройките.
     */
    fun clean(raw: String?): String = raw.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX).trim()

    /**
     * Търсене в списъците по бележка (без значение от главни и малки букви) или по номер, в какъвто и
     * формат да е въведен: "0888", "+359 888" и "(0888) 123-456" намират +359888123456. По номер се
     * търси само ако търсеното прилича на номер: в "зъболекар 2" цифрата не е номер.
     */
    fun matches(pattern: String, note: String?, query: String, home: Country, locale: Locale = Locale.ROOT): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (note.orEmpty().lowercase(locale).contains(q.lowercase(locale))) return true
        if (!q.all { it in '0'..'9' || it in NUMBER_CHARS }) return false
        val digits = q.filter { it in '0'..'9' }
        if (digits.isEmpty()) return false
        val number = pattern.filter { it in '0'..'9' }
        // С кода на държавата: "0888" става "359888", както при добавяне.
        val canonical = NumberRules.canonical(q.trimEnd('*'), home).filter { it in '0'..'9' }
        return number.contains(digits) || (canonical.isNotEmpty() && number.contains(canonical))
    }
}
