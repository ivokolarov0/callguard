package bg.callguard

import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * Файлът, с който списъците се изнасят и внасят ("Изнеси списъците" / "Внеси списъци"). Обикновен
 * текст, по един запис на ред, за да може да се чете и пише и на ръка:
 *
 * ```
 * callguard-lists 1
 * allow +359888123456 note=Mum
 * block +44* until=2027-01-01T10:00:00Z
 * ```
 *
 * Първият ред (без празните и коментарите) е версията на формата. Всичко след `#` е коментар, а
 * празните редове не са записи. Номерът може да е с интервали или тирета (`allow 0888 123 456`);
 * националният формат се допълва с кода на избраната държава, както при въвеждане на ръка
 * ([NumberRules.listPattern]).
 *
 * След номера може да има полета `ключ=стойност`:
 * - `until=` е краят на временен запис ([NumberLists.expires]), като миг в UTC (ISO 8601). Изтекъл
 *   запис не се внася.
 * - `note=` е бележката ([NumberLists.notes]). Тя е винаги последна и е всичко до края на реда, с
 *   интервалите и `#`.
 * Непознатите полета се пропускат, за да може тази версия да чете и по-нови файлове.
 *
 * Чиста логика без Android зависимости, за да се тества с обикновени unit тестове.
 */
object ListsFile {

    const val VERSION = 1
    const val HEADER = "callguard-lists"
    private const val ALLOW = "allow"
    private const val BLOCK = "block"
    private const val UNTIL = "until="

    /** Какво е прочетено от файла: записите и колко реда не могат да се внесат. */
    data class Parsed(val lists: NumberLists, val skipped: Int) {
        val size: Int get() = lists.white.size + lists.black.size
    }

    private data class Line(val white: Boolean, val pattern: String, val until: Long, val note: String?)

    fun serialize(lists: NumberLists): String = buildString {
        append("$HEADER $VERSION\n")
        fun entry(word: String, p: String) {
            append(word).append(' ').append(p)
            lists.expires[p]?.let { append(' ').append(UNTIL).append(Instant.ofEpochMilli(it).truncatedTo(ChronoUnit.SECONDS)) }
            lists.noteOf(p)?.let { append(" note=").append(ListNotes.clean(it)) }
            append('\n')
        }
        for (p in lists.white.sorted()) entry(ALLOW, p)
        for (p in lists.black.sorted()) entry(BLOCK, p)
    }

    /**
     * Записите от файла. Ред, който не е запис (непозната дума, номер без цифри, повреден край) или
     * чийто край е минал преди [now], се брои в [Parsed.skipped]. Ако един номер е и в двата
     * списъка, печели последният ред, както при добавяне на ръка.
     */
    fun parse(text: String, home: Country, now: Long): Parsed {
        var lists = NumberLists()
        var skipped = 0
        var first = true
        for (raw in text.removePrefix(BOM).lines()) {
            val (head, note) = splitNote(raw)
            if (head.isEmpty() && note == null) continue
            val header = first && isHeader(head)
            first = false
            if (header) continue
            val line = parseLine(head, note, home)
            if (line == null || (line.until != 0L && line.until <= now)) {
                skipped++
            } else {
                lists = lists.with(line.white, line.pattern, line.until, line.note)
            }
        }
        return Parsed(lists, skipped)
    }

    /**
     * Редът без коментара и бележката му. Бележката е от "note=" до края; "#" преди нея започва
     * коментар, в който е и тя.
     */
    private fun splitNote(raw: String): Pair<String, String?> {
        val noteAt = NOTE_FIELD.find(raw)?.range
        val hashAt = raw.indexOf('#')
        if (noteAt == null || (hashAt in 0 until noteAt.first)) return raw.substringBefore('#').trim() to null
        return raw.substring(0, noteAt.first).trim() to raw.substring(noteAt.last + 1)
    }

    /** "callguard-lists 1" (и по-нова версия: полетата, които тя добавя след номера ѝ, се пропускат). */
    private fun isHeader(line: String): Boolean {
        val parts = line.split(WS)
        return parts.size >= 2 && parts[0].equals(HEADER, ignoreCase = true) && parts[1].toIntOrNull() != null
    }

    /** "allow +359888123456 until=…" -> запис; null, ако редът не е запис. */
    private fun parseLine(head: String, note: String?, home: Country): Line? {
        val tokens = head.split(WS)
        val white = when (tokens[0].lowercase()) {
            ALLOW -> true
            BLOCK -> false
            else -> return null
        }
        // Номерът е всичко до първото поле "ключ=стойност".
        val rest = tokens.drop(1)
        val numberEnd = rest.indexOfFirst { it.contains('=') }.let { if (it < 0) rest.size else it }
        val number = rest.take(numberEnd).joinToString("")
        if (number.isEmpty() || number.any { it !in NUMBER_CHARS }) return null
        // "*" е позволена само накрая: "+44*7" не е префикс, а грешка.
        if (number.dropLastWhile { it == '*' }.contains('*') || number.count { it == '*' } > 1) return null
        val pattern = NumberRules.listPattern(number, home) ?: return null
        // Повреден край не прави записа постоянен: по-добре да не се внесе, отколкото да остане завинаги.
        val untilText = rest.drop(numberEnd).lastOrNull { it.startsWith(UNTIL, ignoreCase = true) }?.substring(UNTIL.length)
        val until = if (untilText == null) 0L else parseInstant(untilText) ?: return null
        return Line(white, pattern, until, note?.let { ListNotes.clean(it) }?.takeIf { it.isNotEmpty() })
    }

    private fun parseInstant(text: String): Long? = try {
        Instant.parse(text).toEpochMilli().takeIf { it > 0 }
    } catch (e: DateTimeParseException) {
        null
    }

    /**
     * Внесените записи, добавени към сегашните. Ако номер е в другия списък, се мести, както при
     * добавяне на ръка. Краят на записа идва от файла (без `until=` записът става постоянен), а
     * бележката от файла заменя сегашната; без `note=` сегашната остава.
     */
    fun merge(current: NumberLists, imported: NumberLists): NumberLists {
        var result = current
        for (p in imported.white) result = result.with(true, p, imported.expires[p] ?: 0, imported.noteOf(p))
        for (p in imported.black) result = result.with(false, p, imported.expires[p] ?: 0, imported.noteOf(p))
        return result
    }

    /** Колко записа от [imported] ги няма в същия списък в [current], т.е. ще се добавят или преместят. */
    fun added(current: NumberLists, imported: NumberLists): Int =
        (imported.white - current.white).size + (imported.black - current.black).size

    /** Колко записа от [before] ги няма в нито един от списъците в [after]. Преместените не се броят. */
    fun removed(before: NumberLists, after: NumberLists): Int =
        ((before.white + before.black) - (after.white + after.black)).size

    /**
     * Най-много толкова записа се внасят наведнъж. Всеки запис е ред на екрана, а списъкът, който
     * човек пише сам, е от десетки номера; хиляди номера от чужд списък биха спрели приложението.
     */
    const val MAX_ENTRIES = 1000

    /** Някои редактори (Notepad) слагат BOM в началото на файла. */
    private val BOM = Char(0xFEFF).toString()
    private val WS = Regex("\\s+")
    private val NOTE_FIELD = Regex("(?i)(?<=\\s)note=")
    private val NUMBER_CHARS = "0123456789+*-().".toSet()
}
