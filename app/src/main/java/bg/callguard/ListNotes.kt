package bg.callguard

import java.util.Locale

/** Notes on list entries ([NumberLists.notes]) and searching the lists, without Android dependencies. */
object ListNotes {

    /** The most characters a note can have: as many as fit on one line under the number. */
    const val MAX = 60

    /** Besides digits, the characters a phone number is written with. */
    private const val NUMBER_CHARS = "+* -()./"

    /**
     * One line with no tabs or newlines, trimmed, up to [MAX] characters. This way a note
     * cannot break the "entry\tnote" line in the settings.
     */
    fun clean(raw: String?): String = raw.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX).trim()

    /**
     * Searches the lists by note (case-insensitive) or by number, in whatever format it was typed:
     * "0888", "+359 888" and "(0888) 123-456" all find +359888123456. Numbers are searched only
     * when the query looks like a number: in "dentist 2" the digit is not a number.
     */
    fun matches(pattern: String, note: String?, query: String, home: Country, locale: Locale = Locale.ROOT): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (note.orEmpty().lowercase(locale).contains(q.lowercase(locale))) return true
        if (!q.all { it in '0'..'9' || it in NUMBER_CHARS }) return false
        val digits = q.filter { it in '0'..'9' }
        if (digits.isEmpty()) return false
        val number = pattern.filter { it in '0'..'9' }
        // With the country code: "0888" becomes "359888", as when adding.
        val canonical = NumberRules.canonical(q.trimEnd('*'), home).filter { it in '0'..'9' }
        return number.contains(digits) || (canonical.isNotEmpty() && number.contains(canonical))
    }
}
