package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsTest {

    private val bg = Countries.DEFAULT

    private fun Stats.block(raw: String, reason: Reason, day: Long, time: Long = day * 1000): Stats {
        val (number, country) = Stats.keys(raw, bg)
        return add(time, day, number, reason.name, country)
    }

    @Test fun countsPerDayReasonCountryAndNumber() {
        val s = Stats(since = 0)
            .block("+44 7700 900123", Reason.FOREIGN, day = 100)
            .block("00447700900123", Reason.FOREIGN, day = 100)
            .block("", Reason.HIDDEN, day = 101)
            .block("0888123456", Reason.BLACKLIST, day = 103)

        assertEquals(4, s.total)
        assertEquals(listOf(2, 1, 0, 1), s.lastDays(today = 103, count = 4))
        assertEquals(listOf("FOREIGN" to 2, "BLACKLIST" to 1, "HIDDEN" to 1), s.topReasons())
        // Hidden numbers are not a country; the national format belongs to the selected country.
        assertEquals(listOf("GB" to 2, "BG" to 1), s.topCountries(5))
        // The same number in different formats is counted together; the hidden one is not in the list.
        assertEquals(listOf("+447700900123" to 2, "+359888123456" to 1), s.topNumbers(5))
    }

    @Test fun lastDaysCoversDaysWithoutCalls() {
        val s = Stats(since = 0).block("+44 7700 900123", Reason.FOREIGN, day = 10)
        assertEquals(listOf(0, 0, 0, 0, 0, 0, 0), s.lastDays(today = 30, count = 7))
        assertEquals(1, s.lastDays(today = 30, count = 30).sum())
        assertEquals(listOf(1, 0, 0), s.lastDays(today = 12, count = 3))
    }

    @Test fun unknownCountryCodeIsCountedAsUnknown() {
        assertEquals("+999123" to Stats.UNKNOWN, Stats.keys("+999123", bg))
        assertEquals("" to Stats.HIDDEN, Stats.keys("anonymous", bg))
    }

    @Test fun oldDaysAreDropped() {
        val s = Stats(since = 0)
            .block("+447700900123", Reason.FOREIGN, day = 1)
            .block("+447700900123", Reason.FOREIGN, day = 1L + Stats.KEEP_DAYS)
        assertEquals(setOf(1L + Stats.KEEP_DAYS), s.days.keys)
        // The total counters are not lost along with the days.
        assertEquals(2, s.total)
    }

    @Test fun rareAndOldNumbersAreDroppedFirst() {
        var s = Stats(since = 0).block("+447700900000", Reason.FOREIGN, day = 1).block("+447700900000", Reason.FOREIGN, day = 1)
        for (i in 1..Stats.KEEP_NUMBERS) s = s.block("+4477009${i.toString().padStart(5, '0')}", Reason.FOREIGN, day = 2, time = 2000L + i)
        assertEquals(Stats.KEEP_NUMBERS, s.numbers.size)
        assertTrue("+447700900000" in s.numbers)
        // The oldest of the one-off numbers was dropped, the newest stayed.
        assertTrue("+447700900001" !in s.numbers)
        assertTrue("+4477009${Stats.KEEP_NUMBERS.toString().padStart(5, '0')}" in s.numbers)
    }

    @Test fun serializeAndParseRoundTrip() {
        val s = Stats(since = 1234)
            .block("+44 7700 900123", Reason.FOREIGN, day = 100)
            .block("", Reason.HIDDEN, day = 101)
            .block("+999123", Reason.BLACKLIST, day = 101)
        assertEquals(s, Stats.parse(s.serialize()))
        assertEquals(Stats(since = 5), Stats.parse(Stats(since = 5).serialize()))
    }

    @Test fun parseSkipsBrokenLinesAndNeedsSince() {
        assertNull(Stats.parse(""))
        assertNull(Stats.parse("d\t1\t2\n"))
        val s = Stats.parse("s\t7\nd\tx\t1\nd\t5\t2\nr\tFOREIGN\nr\tHIDDEN\t3\nzzz\n")!!
        assertEquals(7L, s.since)
        assertEquals(mapOf(5L to 2), s.days)
        assertEquals(mapOf("HIDDEN" to 3), s.reasons)
    }

    @Test fun legacyReasonTextsAreMappedToCodes() {
        assertEquals(Reason.FOREIGN, Reason.of("чужд номер"))
        assertEquals(Reason.HIDDEN, Reason.of("скрит номер"))
        assertEquals(Reason.BLACKLIST, Reason.of("BLACKLIST"))
        assertNull(Reason.of("something else"))
    }
}
