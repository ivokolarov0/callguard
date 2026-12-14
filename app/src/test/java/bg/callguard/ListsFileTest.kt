package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Test

class ListsFileTest {

    private val bg = Countries.DEFAULT
    private val gb = Countries.byIso("GB")!!

    @Test fun notesAndExpiryAreExportedAndReadBack() {
        val until = java.time.Instant.parse("2027-01-01T10:00:00Z").toEpochMilli()
        val lists = NumberLists(
            white = setOf("+359888123456"),
            black = setOf("+44*"),
            expires = mapOf("+44*" to until),
            notes = mapOf("+359888123456" to "Mum # home", "+44*" to "UK spam"),
        )
        val text = ListsFile.serialize(lists)
        assertEquals(
            "callguard-lists 1\n" +
                "allow +359888123456 note=Mum # home\n" +
                "block +44* until=2027-01-01T10:00:00Z note=UK spam\n",
            text,
        )
        // The note is everything after "note=", "#" included.
        assertEquals(ListsFile.Parsed(lists, skipped = 0), ListsFile.parse(text, bg, NOW))
    }

    @Test fun expiredOrBrokenExpirySkipsTheLine() {
        val text = """
            block +44* until=2020-01-01T00:00:00Z
            block +43* until=tomorrow
            block +49* until=2027-01-01T00:00:00Z
        """.trimIndent()
        val parsed = ListsFile.parse(text, bg, NOW)
        assertEquals(setOf("+49*"), parsed.lists.black)
        assertEquals(2, parsed.skipped)
    }

    @Test fun noteInsideACommentIsIgnored() {
        val parsed = ListsFile.parse("allow +44* # old note=x\n", bg, NOW)
        assertEquals(ListsFile.Parsed(NumberLists(white = setOf("+44*")), skipped = 0), parsed)
    }

    @Test fun mergeTakesExpiryFromTheFileAndKeepsNotesItHasNone() {
        val current = NumberLists(
            white = setOf("+44*"),
            black = setOf("+359700*"),
            expires = mapOf("+44*" to NOW + 1000),
            notes = mapOf("+44*" to "work", "+359700*" to "ads"),
        )
        val imported = NumberLists(white = setOf("+44*"), black = setOf("+359700*"), notes = mapOf("+359700*" to "spam"))
        val merged = ListsFile.merge(current, imported)
        // +44* without until= in the file becomes permanent; its note stays, while +359700*'s changes.
        assertEquals(emptyMap<String, Long>(), merged.expires)
        assertEquals(mapOf("+44*" to "work", "+359700*" to "spam"), merged.notes)
    }

    @Test fun exportedListsReadBackTheSame() {
        val lists = NumberLists(white = setOf("+359888123456", "+44*"), black = setOf("+359700*", "+12025550123"))
        val text = ListsFile.serialize(lists)
        assertEquals(
            "callguard-lists 1\nallow +359888123456\nallow +44*\nblock +12025550123\nblock +359700*\n",
            text,
        )
        // Entries are in international form, so they do not depend on the other phone's country.
        assertEquals(ListsFile.Parsed(lists, skipped = 0), ListsFile.parse(text, gb, NOW))
    }

    @Test fun emptyListsExportOnlyTheHeader() {
        val text = ListsFile.serialize(NumberLists())
        assertEquals("callguard-lists 1\n", text)
        assertEquals(ListsFile.Parsed(NumberLists(), skipped = 0), ListsFile.parse(text, bg, NOW))
    }

    @Test fun handWrittenNumbersAreNormalized() {
        val text = """
            ALLOW 0888 123 456
            block 0044-20-7946-0000
            block (0700) *
            allow +1 202 555 0123
        """.trimIndent()
        val parsed = ListsFile.parse(text, bg, NOW)
        assertEquals(setOf("+359888123456", "+12025550123"), parsed.lists.white)
        assertEquals(setOf("+442079460000", "+359700*"), parsed.lists.black)
        assertEquals(0, parsed.skipped)
    }

    @Test fun badLinesAreSkippedAndCounted() {
        val text = """
            callguard-lists 1
            allow +359888123456
            allow
            block abc
            block +44*7
            block +44**
            maybe +359888000000
            +359888111111
            block +

            # a comment
        """.trimIndent()
        val parsed = ListsFile.parse(text, bg, NOW)
        assertEquals(setOf("+359888123456"), parsed.lists.white)
        assertEquals(emptySet<String>(), parsed.lists.black)
        assertEquals(7, parsed.skipped)
    }

    @Test fun headerOnlyCountsOnTheFirstLine() {
        val parsed = ListsFile.parse("allow +44*\ncallguard-lists 1\n", bg, NOW)
        assertEquals(setOf("+44*"), parsed.lists.white)
        assertEquals(1, parsed.skipped)
    }

    @Test fun headerMayComeAfterBlankLinesAndComments() {
        val parsed = ListsFile.parse("\n# my numbers\n\ncallguard-lists 1\nblock +44*\n", bg, NOW)
        assertEquals(ListsFile.Parsed(NumberLists(black = setOf("+44*")), skipped = 0), parsed)
    }

    @Test fun newerHeaderWithExtraFieldsIsStillTheHeader() {
        val parsed = ListsFile.parse("callguard-lists 2 created=2027-01-01\nblock +44*\n", bg, NOW)
        assertEquals(ListsFile.Parsed(NumberLists(black = setOf("+44*")), skipped = 0), parsed)
    }

    @Test fun commentRightAfterTheNumberIsCut() {
        val parsed = ListsFile.parse("block +359888123456#spam\nallow #only a comment\n", bg, NOW)
        assertEquals(setOf("+359888123456"), parsed.lists.black)
        // "allow" without a number is not an entry.
        assertEquals(1, parsed.skipped)
    }

    @Test fun byteOrderMarkAndWindowsLineEndingsAreIgnored() {
        val parsed = ListsFile.parse("${Char(0xFEFF)}callguard-lists 1\r\nblock +44*\r\n", bg, NOW)
        assertEquals(ListsFile.Parsed(NumberLists(black = setOf("+44*")), skipped = 0), parsed)
    }

    @Test fun newerVersionFieldsAndCommentsAfterTheNumberAreIgnored() {
        val text = """
            callguard-lists 2
            block +44* source=shared until=2027-01-01T00:00:00Z note=spam
            allow 0888 123 456 # mum
        """.trimIndent()
        val parsed = ListsFile.parse(text, bg, NOW)
        assertEquals(setOf("+359888123456"), parsed.lists.white)
        assertEquals(setOf("+44*"), parsed.lists.black)
        assertEquals("spam", parsed.lists.noteOf("+44*"))
        assertEquals(0, parsed.skipped)
    }

    @Test fun lastLineWinsWhenANumberIsInBothLists() {
        val parsed = ListsFile.parse("allow +44*\nblock +44*\nblock +359888123456\nallow 0888123456\n", bg, NOW)
        assertEquals(setOf("+359888123456"), parsed.lists.white)
        assertEquals(setOf("+44*"), parsed.lists.black)
        assertEquals(2, parsed.size)
    }

    @Test fun mergeAddsAndMovesEntries() {
        val current = NumberLists(white = setOf("+44*", "+359888000000"), black = setOf("+359700*"))
        val imported = NumberLists(white = setOf("+359700*", "+359888000000"), black = setOf("+44*", "+1*"))
        val merged = ListsFile.merge(current, imported)
        assertEquals(setOf("+359888000000", "+359700*"), merged.white)
        assertEquals(setOf("+44*", "+1*"), merged.black)
        // +359888000000 is already allowed; the other three are new or moved.
        assertEquals(3, ListsFile.added(current, imported))
        // Adding removes nothing: moved entries are still in the lists.
        assertEquals(0, ListsFile.removed(current, merged))
    }

    @Test fun replaceCountsEntriesMissingFromTheFileAsRemoved() {
        val current = NumberLists(white = setOf("+44*", "+359888000000"), black = setOf("+359700*"))
        val imported = NumberLists(black = setOf("+44*", "+1*"))
        // +44* was moved, not removed; +359888000000 and +359700* are not in the file.
        assertEquals(2, ListsFile.removed(current, imported))
        // +44* (moved) and +1* (new).
        assertEquals(2, ListsFile.added(current, imported))
    }

    @Test fun mergeKeepsEntriesThatAreNotInTheFile() {
        val current = NumberLists(white = setOf("+44*"), black = setOf("+359700*"))
        val merged = ListsFile.merge(current, NumberLists())
        assertEquals(current, merged)
        assertEquals(0, ListsFile.added(current, NumberLists()))
    }

    private companion object {
        /** 2026-12-14 00:00 UTC: before the ends in the tests (2027) and after the expired ones (2020). */
        val NOW = java.time.Instant.parse("2026-12-14T00:00:00Z").toEpochMilli()
    }
}
