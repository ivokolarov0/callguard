package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListNotesTest {

    private val bg = Countries.DEFAULT

    @Test fun cleanKeepsOneShortLine() {
        assertEquals("", ListNotes.clean(null))
        assertEquals("", ListNotes.clean("   "))
        assertEquals("line one tab", ListNotes.clean("line\none\ttab\r\n  "))
        assertEquals(ListNotes.MAX, ListNotes.clean("x".repeat(100)).length)
    }

    @Test fun notesSurviveSerializationAndCannotBreakIt() {
        val lists = NumberLists(white = setOf("+359888123456"), black = setOf("+44*"))
            .withNote("+359888123456", "Зъболекар")
            .withNote("+44*", "UK\tspam\ncalls")
        val parsed = NumberLists.parseNotes(lists.serializeNotes())
        assertEquals(mapOf("+359888123456" to "Зъболекар", "+44*" to "UK spam calls"), parsed)
        // Corrupt lines and empty notes are skipped.
        assertEquals(mapOf("+43*" to "a"), NumberLists.parseNotes(setOf("+43*\ta", "\tnote", "+44*\t", "garbage")))
        assertEquals(emptyMap<String, String>(), NumberLists.parseNotes(null))
    }

    @Test fun notesOfEntriesNotInTheListsAreNotSaved() {
        val lists = NumberLists(white = setOf("+43*"), notes = mapOf("+43*" to "a", "+44*" to "gone"))
        assertEquals(setOf("+43*\ta"), lists.serializeNotes())
    }

    @Test fun addingKeepsOrReplacesTheNote() {
        var lists = NumberLists().with(white = false, pattern = "+44*", note = "UK spam")
        assertEquals("UK spam", lists.noteOf("+44*"))
        // "Always allow" from the notification: no note, but the existing one is kept when moving.
        lists = lists.with(white = true, pattern = "+44*")
        assertEquals(setOf("+44*"), lists.white)
        assertEquals("UK spam", lists.noteOf("+44*"))
        lists = lists.with(white = true, pattern = "+44*", note = " friends ")
        assertEquals("friends", lists.noteOf("+44*"))
        lists = lists.with(white = true, pattern = "+44*", note = "")
        assertNull(lists.noteOf("+44*"))
    }

    @Test fun removingOrExpiringDropsTheNote() {
        val lists = NumberLists(black = setOf("+44*"), expires = mapOf("+44*" to 1000L), notes = mapOf("+44*" to "a"))
        assertNull(lists.without(white = false, pattern = "+44*").noteOf("+44*"))
        assertNull(lists.active(now = 2000L).noteOf("+44*"))
        assertEquals("a", lists.active(now = 500L).noteOf("+44*"))
    }

    @Test fun withNoteOnlyChangesListedEntries() {
        val lists = NumberLists(black = setOf("+44*"))
        assertEquals("x", lists.withNote("+44*", "x").noteOf("+44*"))
        assertEquals(lists, lists.withNote("+99*", "x"))
        assertNull(lists.withNote("+44*", "x").withNote("+44*", " ").noteOf("+44*"))
    }

    @Test fun searchFindsByNoteOrNumberInAnyFormat() {
        fun dentist(q: String) = ListNotes.matches("+359888123456", "Зъболекар", q, bg)
        fun uk(q: String) = ListNotes.matches("+44*", "UK robocalls", q, bg)
        assertTrue(dentist(""))
        assertTrue(dentist("зъбо"))
        assertTrue(uk("ROBO"))
        assertTrue(dentist("0888 123"))
        assertTrue(dentist("+359 888"))
        assertTrue(dentist("(0888) 123-456"))
        assertTrue(uk("+44"))
        assertFalse(dentist("0899"))
        assertFalse(uk("dentist"))
        // A digit inside text does not search by number.
        assertFalse(dentist("dentist 2"))
        assertTrue(ListNotes.matches("+44*", null, "44", bg))
    }

    @Test fun matchingPatternPicksTheEntryThatDecides() {
        val black = setOf("+44*", "+4420*", "+442079460000")
        assertEquals("+442079460000", NumberRules.matchingPattern("0044 20 7946 0000", bg, black))
        assertEquals("+4420*", NumberRules.matchingPattern("+442071234567", bg, black))
        assertEquals("+44*", NumberRules.matchingPattern("+447700900123", bg, black))
        assertNull(NumberRules.matchingPattern("+359888123456", bg, black))
        assertNull(NumberRules.matchingPattern(null, bg, black))
    }

    @Test fun listNoteIsTheNoteOfTheDecidingEntry() {
        val lists = NumberLists(
            white = setOf("+359888123456"),
            black = setOf("+44*", "+442079460000", "+359*"),
            notes = mapOf("+359888123456" to "dentist", "+44*" to "UK", "+442079460000" to "bank", "+359*" to "BG"),
        )
        assertEquals("bank", NumberRules.listNote("+442079460000", Reason.BLACKLIST, bg, lists))
        assertEquals("UK", NumberRules.listNote("+447700900123", Reason.BLACKLIST, bg, lists))
        assertEquals("dentist", NumberRules.listNote("0888123456", Reason.WHITELIST, bg, lists))
        assertNull(NumberRules.listNote("+447700900123", Reason.FOREIGN, bg, lists))
        // With the saved entry: its note, and if it is no longer in the blacklist, none,
        // not the note of a broader prefix.
        assertEquals("UK", NumberRules.listNote("+442079460000", Reason.BLACKLIST, bg, lists, pattern = "+44*"))
        assertNull(NumberRules.listNote("+359888123456", Reason.BLACKLIST, bg, lists, pattern = "+359888123456"))
    }
}
