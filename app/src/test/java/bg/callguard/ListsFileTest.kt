package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Test

class ListsFileTest {

    private val bg = Countries.DEFAULT
    private val gb = Countries.byIso("GB")!!

    @Test fun exportedListsReadBackTheSame() {
        val lists = NumberLists(white = setOf("+359888123456", "+44*"), black = setOf("+359700*", "+12025550123"))
        val text = ListsFile.serialize(lists)
        assertEquals(
            "callguard-lists 1\nallow +359888123456\nallow +44*\nblock +12025550123\nblock +359700*\n",
            text,
        )
        // Записите са в международен вид, затова не зависят от държавата на другия телефон.
        assertEquals(ListsFile.Parsed(lists, skipped = 0), ListsFile.parse(text, gb))
    }

    @Test fun emptyListsExportOnlyTheHeader() {
        val text = ListsFile.serialize(NumberLists())
        assertEquals("callguard-lists 1\n", text)
        assertEquals(ListsFile.Parsed(NumberLists(), skipped = 0), ListsFile.parse(text, bg))
    }

    @Test fun handWrittenNumbersAreNormalized() {
        val text = """
            ALLOW 0888 123 456
            block 0044-20-7946-0000
            block (0700) *
            allow +1 202 555 0123
        """.trimIndent()
        val parsed = ListsFile.parse(text, bg)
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
        val parsed = ListsFile.parse(text, bg)
        assertEquals(setOf("+359888123456"), parsed.lists.white)
        assertEquals(emptySet<String>(), parsed.lists.black)
        assertEquals(7, parsed.skipped)
    }

    @Test fun headerOnlyCountsOnTheFirstLine() {
        val parsed = ListsFile.parse("allow +44*\ncallguard-lists 1\n", bg)
        assertEquals(setOf("+44*"), parsed.lists.white)
        assertEquals(1, parsed.skipped)
    }

    @Test fun headerMayComeAfterBlankLinesAndComments() {
        val parsed = ListsFile.parse("\n# my numbers\n\ncallguard-lists 1\nblock +44*\n", bg)
        assertEquals(ListsFile.Parsed(NumberLists(black = setOf("+44*")), skipped = 0), parsed)
    }

    @Test fun newerHeaderWithExtraFieldsIsStillTheHeader() {
        val parsed = ListsFile.parse("callguard-lists 2 created=2027-01-01\nblock +44*\n", bg)
        assertEquals(ListsFile.Parsed(NumberLists(black = setOf("+44*")), skipped = 0), parsed)
    }

    @Test fun commentRightAfterTheNumberIsCut() {
        val parsed = ListsFile.parse("block +359888123456#spam\nallow #only a comment\n", bg)
        assertEquals(setOf("+359888123456"), parsed.lists.black)
        // "allow" без номер не е запис.
        assertEquals(1, parsed.skipped)
    }

    @Test fun byteOrderMarkAndWindowsLineEndingsAreIgnored() {
        val parsed = ListsFile.parse("${Char(0xFEFF)}callguard-lists 1\r\nblock +44*\r\n", bg)
        assertEquals(ListsFile.Parsed(NumberLists(black = setOf("+44*")), skipped = 0), parsed)
    }

    @Test fun newerVersionFieldsAndCommentsAfterTheNumberAreIgnored() {
        val text = """
            callguard-lists 2
            block +44* until=2027-01-01 note=spam
            allow 0888 123 456 # mum
        """.trimIndent()
        val parsed = ListsFile.parse(text, bg)
        assertEquals(setOf("+359888123456"), parsed.lists.white)
        assertEquals(setOf("+44*"), parsed.lists.black)
        assertEquals(0, parsed.skipped)
    }

    @Test fun lastLineWinsWhenANumberIsInBothLists() {
        val parsed = ListsFile.parse("allow +44*\nblock +44*\nblock +359888123456\nallow 0888123456\n", bg)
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
        // +359888000000 вече е разрешен; другите три са нови или преместени.
        assertEquals(3, ListsFile.added(current, imported))
        // При добавяне нищо не се маха: преместените записи пак са в списъците.
        assertEquals(0, ListsFile.removed(current, merged))
    }

    @Test fun replaceCountsEntriesMissingFromTheFileAsRemoved() {
        val current = NumberLists(white = setOf("+44*", "+359888000000"), black = setOf("+359700*"))
        val imported = NumberLists(black = setOf("+44*", "+1*"))
        // +44* е преместен, а не махнат; +359888000000 и +359700* ги няма във файла.
        assertEquals(2, ListsFile.removed(current, imported))
        // +44* (преместен) и +1* (нов).
        assertEquals(2, ListsFile.added(current, imported))
    }

    @Test fun mergeKeepsEntriesThatAreNotInTheFile() {
        val current = NumberLists(white = setOf("+44*"), black = setOf("+359700*"))
        val merged = ListsFile.merge(current, NumberLists())
        assertEquals(current, merged)
        assertEquals(0, ListsFile.added(current, NumberLists()))
    }
}
