package bg.callguard

import java.util.Locale

/** Запис в белия ([white]) или черния списък с бележка на потребителя ("зъболекар"), може и празна. */
data class ListEntry(val pattern: String, val white: Boolean, val note: String = "")

/**
 * Списъците и бележките към тях, без Android зависимости. В настройките се пазят като текст: по един
 * ред на запис, "W" или "B", номерът и бележката, разделени с табулация. Бележката се чисти от
 * табулации и нови редове ([cleanNote]), затова не може да счупи формата.
 */
object ListEntries {

    /** Колко знака най-много има бележката: колкото да се събере на един ред под номера. */
    const val NOTE_MAX = 60

    /** Освен цифрите, знаците, с които се пише телефонен номер. */
    private const val NUMBER_CHARS = "+* -()./"

    /** Един ред без табулации и нови редове, без празни места в краищата, до [NOTE_MAX] знака. */
    fun cleanNote(raw: String?): String =
        raw.orEmpty().replace(Regex("\\s+"), " ").trim().take(NOTE_MAX).trim()

    fun serialize(entries: List<ListEntry>): String =
        entries.joinToString("") { "${if (it.white) "W" else "B"}\t${it.pattern}\t${cleanNote(it.note)}\n" }

    /** Непознатите или повредени редове се пропускат. */
    fun parse(text: String?): List<ListEntry> = text.orEmpty().lines().mapNotNull { line ->
        val p = line.split('\t')
        val white = when (p[0]) {
            "W" -> true
            "B" -> false
            else -> return@mapNotNull null
        }
        val pattern = p.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        ListEntry(pattern, white, cleanNote(p.getOrNull(2)))
    }

    /** Записите от версиите без бележки, които пазят двата списъка като отделни набори. */
    fun fromSets(white: Set<String>, black: Set<String>): List<ListEntry> =
        white.sorted().map { ListEntry(it, true) } + black.sorted().map { ListEntry(it, false) }

    fun toLists(entries: List<ListEntry>): NumberLists = NumberLists(
        white = entries.filter { it.white }.mapTo(HashSet()) { it.pattern },
        black = entries.filter { !it.white }.mapTo(HashSet()) { it.pattern },
    )

    /**
     * Слага записа в единия списък и го маха от другия, ако е бил там. С `note = null` бележката
     * остава същата (и при преместване от другия списък): например от бутона "Пускай винаги" в известие.
     */
    fun put(entries: List<ListEntry>, white: Boolean, pattern: String, note: String? = null): List<ListEntry> {
        val kept = note?.let { cleanNote(it) }
            ?: entries.firstOrNull { it.pattern == pattern && it.white == white }?.note
            ?: entries.firstOrNull { it.pattern == pattern }?.note
            ?: ""
        return entries.filter { it.pattern != pattern } + ListEntry(pattern, white, kept)
    }

    fun remove(entries: List<ListEntry>, white: Boolean, pattern: String): List<ListEntry> =
        entries.filter { !(it.pattern == pattern && it.white == white) }

    /** Сменя бележката на записа, в който от двата списъка да е. Празна бележка я маха. */
    fun setNote(entries: List<ListEntry>, pattern: String, note: String): List<ListEntry> =
        entries.map { if (it.pattern == pattern) it.copy(note = cleanNote(note)) else it }

    /** Бележката на записа, ако има такъв в този списък и бележката не е празна. */
    fun noteOf(entries: List<ListEntry>, white: Boolean, pattern: String?): String? =
        entries.firstOrNull { it.pattern == pattern && it.white == white }?.note?.takeIf { it.isNotEmpty() }

    /**
     * Търсене в списъците по бележка (без значение от главни и малки букви) или по номер, в какъвто и
     * формат да е въведен: "0888", "+359 888" и "359888" намират +359888123456.
     */
    fun matches(entry: ListEntry, query: String, home: Country, locale: Locale = Locale.ROOT): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (entry.note.lowercase(locale).contains(q.lowercase(locale))) return true
        // По номер само ако търсеното прилича на номер: в "зъболекар 2" цифрата не е номер.
        if (!q.all { it in '0'..'9' || it in NUMBER_CHARS }) return false
        val digits = q.filter { it in '0'..'9' }
        if (digits.isEmpty()) return false
        val number = entry.pattern.filter { it in '0'..'9' }
        // Без цифрите на кода по подразбиране: "0888" става "359888", както при добавяне.
        val canonical = NumberRules.canonical(q.trimEnd('*'), home).filter { it in '0'..'9' }
        return number.contains(digits) || (canonical.isNotEmpty() && number.contains(canonical))
    }
}
