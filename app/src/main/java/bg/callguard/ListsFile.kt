package bg.callguard

/**
 * Файлът, с който списъците се изнасят и внасят ("Изнеси списъците" / "Внеси списъци"). Обикновен
 * текст, по един запис на ред, за да може да се чете и пише и на ръка:
 *
 * ```
 * callguard-lists 1
 * allow +359888123456
 * block +44*
 * ```
 *
 * Първият ред (без празните и коментарите) е версията на формата. Всичко след `#` е коментар, а
 * празните редове не са записи.
 * След номера може да има полета `ключ=стойност` (за бележки и срок на записа в бъдещи версии):
 * непознатите се пропускат, за да може тази версия да чете и по-нови файлове. Номерът може да е с
 * интервали или тирета (`allow 0888 123 456`); националният формат се допълва с кода на избраната
 * държава, както при въвеждане на ръка ([NumberRules.listPattern]).
 *
 * Чиста логика без Android зависимости, за да се тества с обикновени unit тестове.
 */
object ListsFile {

    const val VERSION = 1
    const val HEADER = "callguard-lists"
    private const val ALLOW = "allow"
    private const val BLOCK = "block"

    /** Какво е прочетено от файла: записите и колко реда не са разпознати. */
    data class Parsed(val lists: NumberLists, val skipped: Int) {
        val size: Int get() = lists.white.size + lists.black.size
    }

    fun serialize(lists: NumberLists): String = buildString {
        append("$HEADER $VERSION\n")
        for (p in lists.white.sorted()) append("$ALLOW $p\n")
        for (p in lists.black.sorted()) append("$BLOCK $p\n")
    }

    /**
     * Записите от файла. Ред, който не е запис (непозната дума, номер без цифри), се брои в
     * [Parsed.skipped]. Ако един номер е и в двата списъка, печели последният ред, както при
     * добавяне на ръка.
     */
    fun parse(text: String, home: Country): Parsed {
        val entries = LinkedHashMap<String, Boolean>()
        var skipped = 0
        var first = true
        for (raw in text.removePrefix(BOM).lines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val header = first && isHeader(line)
            first = false
            if (header) continue
            val entry = parseLine(line, home)
            if (entry == null) {
                skipped++
            } else {
                // Премахваме преди добавянето, за да отиде последният ред и най-отзад в реда.
                entries.remove(entry.second)
                entries[entry.second] = entry.first
            }
        }
        return Parsed(
            NumberLists(
                white = entries.filterValues { it }.keys,
                black = entries.filterValues { !it }.keys,
            ),
            skipped,
        )
    }

    /** "callguard-lists 1" (и по-нова версия: полетата, които тя добавя след номера ѝ, се пропускат). */
    private fun isHeader(line: String): Boolean {
        val parts = line.split(WS)
        return parts.size >= 2 && parts[0].equals(HEADER, ignoreCase = true) && parts[1].toIntOrNull() != null
    }

    /** "allow +359888123456" -> (true, "+359888123456"); null, ако редът не е запис. */
    private fun parseLine(line: String, home: Country): Pair<Boolean, String>? {
        val tokens = line.split(WS)
        val white = when (tokens[0].lowercase()) {
            ALLOW -> true
            BLOCK -> false
            else -> return null
        }
        // Номерът е всичко до първото поле "ключ=стойност" (коментарът "#…" вече е отрязан).
        val rest = tokens.drop(1)
        val numberEnd = rest.indexOfFirst { it.contains('=') }.let { if (it < 0) rest.size else it }
        val number = rest.take(numberEnd).joinToString("")
        if (number.isEmpty() || number.any { it !in NUMBER_CHARS }) return null
        // "*" е позволена само накрая: "+44*7" не е префикс, а грешка.
        if (number.dropLastWhile { it == '*' }.contains('*') || number.count { it == '*' } > 1) return null
        val pattern = NumberRules.listPattern(number, home) ?: return null
        return white to pattern
    }

    /**
     * Внесените записи, добавени към сегашните. Ако номер е в другия списък, се мести, както при
     * добавяне на ръка.
     */
    fun merge(current: NumberLists, imported: NumberLists): NumberLists = NumberLists(
        white = (current.white - imported.black) + imported.white,
        black = (current.black - imported.white) + imported.black,
    )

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
    private val NUMBER_CHARS = "0123456789+*-().".toSet()
}
