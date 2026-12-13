package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListEntriesTest {

    private val bg = Countries.DEFAULT

    @Test fun serializeAndParseKeepEntriesAndNotes() {
        val entries = listOf(
            ListEntry("+359888123456", white = true, note = "Зъболекар"),
            ListEntry("+44*", white = false),
            ListEntry("+359700*", white = false, note = "energy company robocall"),
        )
        assertEquals(entries, ListEntries.parse(ListEntries.serialize(entries)))
    }

    @Test fun notesCannotBreakTheFormat() {
        val entries = listOf(ListEntry("+359888123456", white = false, note = "line\none\ttab\r\n  "))
        val parsed = ListEntries.parse(ListEntries.serialize(entries))
        assertEquals(listOf(ListEntry("+359888123456", white = false, note = "line one tab")), parsed)
    }

    @Test fun cleanNoteTrimsAndLimitsLength() {
        assertEquals("", ListEntries.cleanNote(null))
        assertEquals("", ListEntries.cleanNote("   "))
        assertEquals("a b", ListEntries.cleanNote("  a \t\n b "))
        assertEquals(ListEntries.NOTE_MAX, ListEntries.cleanNote("x".repeat(100)).length)
    }

    @Test fun parseSkipsBrokenLines() {
        val text = "W\t+359888123456\tдентист\nX\t+44*\t\nB\t\tnote\n\ngarbage\nB\t+43*\n"
        assertEquals(
            listOf(ListEntry("+359888123456", true, "дентист"), ListEntry("+43*", false)),
            ListEntries.parse(text),
        )
        assertEquals(emptyList<ListEntry>(), ListEntries.parse(null))
    }

    @Test fun migrationFromTheOldSetsKeepsEveryNumber() {
        val entries = ListEntries.fromSets(white = setOf("+359888123456", "+43*"), black = setOf("+44*"))
        assertEquals(NumberLists(white = setOf("+359888123456", "+43*"), black = setOf("+44*")), ListEntries.toLists(entries))
        assertTrue(entries.all { it.note.isEmpty() })
    }

    @Test fun putMovesBetweenListsAndKeepsTheNote() {
        var entries = ListEntries.put(emptyList(), white = false, pattern = "+44*", note = "UK spam")
        assertEquals(listOf(ListEntry("+44*", false, "UK spam")), entries)
        // "Пускай винаги" от известието: без бележка, но досегашната остава.
        entries = ListEntries.put(entries, white = true, pattern = "+44*")
        assertEquals(listOf(ListEntry("+44*", true, "UK spam")), entries)
        // Нова бележка я сменя.
        entries = ListEntries.put(entries, white = true, pattern = "+44*", note = " friends ")
        assertEquals(listOf(ListEntry("+44*", true, "friends")), entries)
    }

    @Test fun removeAndSetNoteOnlyTouchTheirList() {
        val entries = listOf(ListEntry("+44*", true, "a"), ListEntry("+43*", false, "b"))
        assertEquals(listOf(ListEntry("+43*", false, "b")), ListEntries.remove(entries, white = true, pattern = "+44*"))
        assertEquals(entries, ListEntries.remove(entries, white = false, pattern = "+44*"))
        val edited = ListEntries.setNote(entries, pattern = "+43*", note = "")
        assertEquals(listOf(ListEntry("+44*", true, "a"), ListEntry("+43*", false, "")), edited)
        // Записът е намерен по номера, в който от двата списъка да е.
        assertEquals(entries, ListEntries.setNote(entries, pattern = "+99*", note = "x"))
        assertNull(ListEntries.noteOf(edited, white = false, pattern = "+43*"))
        assertEquals("a", ListEntries.noteOf(edited, white = true, pattern = "+44*"))
        assertNull(ListEntries.noteOf(edited, white = false, pattern = null))
    }

    @Test fun searchFindsByNoteOrNumberInAnyFormat() {
        val dentist = ListEntry("+359888123456", true, "Зъболекар")
        val uk = ListEntry("+44*", false, "UK robocalls")
        assertTrue(ListEntries.matches(dentist, "", bg))
        assertTrue(ListEntries.matches(dentist, "зъбо", bg))
        assertTrue(ListEntries.matches(uk, "ROBO", bg))
        assertTrue(ListEntries.matches(dentist, "0888 123", bg))
        assertTrue(ListEntries.matches(dentist, "+359 888", bg))
        assertTrue(ListEntries.matches(dentist, "123456", bg))
        assertTrue(ListEntries.matches(uk, "+44", bg))
        assertFalse(ListEntries.matches(dentist, "0899", bg))
        assertFalse(ListEntries.matches(uk, "dentist", bg))
        // Цифра в текст не търси по номер.
        assertFalse(ListEntries.matches(dentist, "dentist 2", bg))
        assertTrue(ListEntries.matches(dentist, "(0888) 123-456", bg))
    }

    @Test fun matchingPatternPicksTheEntryThatDecides() {
        val black = setOf("+44*", "+4420*", "+442079460000")
        assertEquals("+442079460000", NumberRules.matchingPattern("0044 20 7946 0000", bg, black))
        assertEquals("+4420*", NumberRules.matchingPattern("+442071234567", bg, black))
        assertEquals("+44*", NumberRules.matchingPattern("+447700900123", bg, black))
        assertNull(NumberRules.matchingPattern("+359888123456", bg, black))
        assertNull(NumberRules.matchingPattern(null, bg, black))
    }
}
