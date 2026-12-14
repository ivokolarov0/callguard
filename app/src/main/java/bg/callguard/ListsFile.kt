package bg.callguard

import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * The file the lists are exported to and imported from ("Export lists" / "Import lists"). Plain
 * text, one entry per line, so it can also be read and written by hand:
 *
 * ```
 * callguard-lists 1
 * allow +359888123456 note=Mum
 * block +44* until=2027-01-01T10:00:00Z
 * ```
 *
 * The first line (ignoring blank lines and comments) is the format version. Everything after `#` is a
 * comment, and blank lines are not entries. The number may contain spaces or dashes (`allow 0888 123 456`);
 * the national format gets the selected country's code added, as when typing it in by hand
 * ([NumberRules.listPattern]).
 *
 * The number may be followed by `key=value` fields:
 * - `until=` is the end of a temporary entry ([NumberLists.expires]), as an instant in UTC (ISO 8601).
 *   An expired entry is not imported.
 * - `note=` is the note ([NumberLists.notes]). It always comes last and is everything up to the end of
 *   the line, spaces and `#` included.
 * Unknown fields are skipped, so this version can also read newer files.
 *
 * Pure logic without Android dependencies, so it can be tested with plain unit tests.
 */
object ListsFile {

    const val VERSION = 1
    const val HEADER = "callguard-lists"
    private const val ALLOW = "allow"
    private const val BLOCK = "block"
    private const val UNTIL = "until="

    /** What was read from the file: the entries and how many lines could not be imported. */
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
     * The entries from the file. A line that is not an entry (unknown word, number without digits, corrupt
     * end) or whose end is before [now] is counted in [Parsed.skipped]. If a number is in both lists,
     * the last line wins, as when adding by hand.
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
     * The line without its comment and its note. The note runs from "note=" to the end; a "#" before it
     * starts a comment that contains the note too.
     */
    private fun splitNote(raw: String): Pair<String, String?> {
        val noteAt = NOTE_FIELD.find(raw)?.range
        val hashAt = raw.indexOf('#')
        if (noteAt == null || (hashAt in 0 until noteAt.first)) return raw.substringBefore('#').trim() to null
        return raw.substring(0, noteAt.first).trim() to raw.substring(noteAt.last + 1)
    }

    /** "callguard-lists 1" (or a newer version: the fields it adds after its number are skipped). */
    private fun isHeader(line: String): Boolean {
        val parts = line.split(WS)
        return parts.size >= 2 && parts[0].equals(HEADER, ignoreCase = true) && parts[1].toIntOrNull() != null
    }

    /** "allow +359888123456 until=…" -> an entry; null if the line is not an entry. */
    private fun parseLine(head: String, note: String?, home: Country): Line? {
        val tokens = head.split(WS)
        val white = when (tokens[0].lowercase()) {
            ALLOW -> true
            BLOCK -> false
            else -> return null
        }
        // The number is everything up to the first "key=value" field.
        val rest = tokens.drop(1)
        val numberEnd = rest.indexOfFirst { it.contains('=') }.let { if (it < 0) rest.size else it }
        val number = rest.take(numberEnd).joinToString("")
        if (number.isEmpty() || number.any { it !in NUMBER_CHARS }) return null
        // "*" is allowed only at the end: "+44*7" is not a prefix but an error.
        if (number.dropLastWhile { it == '*' }.contains('*') || number.count { it == '*' } > 1) return null
        val pattern = NumberRules.listPattern(number, home) ?: return null
        // A corrupt end does not make the entry permanent: better not to import it than to keep it forever.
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
     * The imported entries added to the current ones. If a number is in the other list, it moves, as when
     * adding by hand. The entry's end comes from the file (without `until=` the entry becomes permanent),
     * and the note from the file replaces the current one; without `note=` the current one stays.
     */
    fun merge(current: NumberLists, imported: NumberLists): NumberLists {
        var result = current
        for (p in imported.white) result = result.with(true, p, imported.expires[p] ?: 0, imported.noteOf(p))
        for (p in imported.black) result = result.with(false, p, imported.expires[p] ?: 0, imported.noteOf(p))
        return result
    }

    /** How many entries of [imported] are not in the same list in [current], i.e. will be added or moved. */
    fun added(current: NumberLists, imported: NumberLists): Int =
        (imported.white - current.white).size + (imported.black - current.black).size

    /** How many entries of [before] are in neither list in [after]. Moved ones are not counted. */
    fun removed(before: NumberLists, after: NumberLists): Int =
        ((before.white + before.black) - (after.white + after.black)).size

    /**
     * At most this many entries are imported at once. Every entry is a row on screen, and a list a person
     * writes by hand has dozens of numbers; thousands of numbers from someone else's list would stall the app.
     */
    const val MAX_ENTRIES = 1000

    /** Some editors (Notepad) put a BOM at the start of the file. */
    private val BOM = Char(0xFEFF).toString()
    private val WS = Regex("\\s+")
    private val NOTE_FIELD = Regex("(?i)(?<=\\s)note=")
    private val NUMBER_CHARS = "0123456789+*-().".toSet()
}
