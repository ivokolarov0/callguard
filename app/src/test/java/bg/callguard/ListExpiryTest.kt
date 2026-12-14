package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Temporary entries in the whitelist and blacklist. */
class ListExpiryTest {

    private val bg = Countries.DEFAULT
    private val defaults = Settings()
    private val now = 1_700_000_000_000L
    private val hour = 60 * 60 * 1000L

    private fun decide(number: String, lists: NumberLists, at: Long, s: Settings = defaults, contact: Boolean = false) =
        NumberRules.decide(number, contact, s, lists, now = at)

    @Test fun temporaryAllowWorksUntilItEnds() {
        val lists = NumberLists().with(white = true, pattern = "+447700900123", until = now + hour)
        assertEquals(Reason.WHITELIST, decide("+447700900123", lists, now).reason)
        assertEquals(Reason.WHITELIST, decide("+447700900123", lists, now + hour - 1).reason)
        // Exactly at the end the entry no longer applies and the number is just foreign again.
        assertEquals(Reason.FOREIGN, decide("+447700900123", lists, now + hour).reason)
        assertEquals(Reason.FOREIGN, decide("+447700900123", lists, now + 2 * hour).reason)
    }

    @Test fun temporaryBlockStopsMatchingWhenItEnds() {
        val lists = NumberLists().with(white = false, pattern = "+359888123456", until = now + hour)
        assertFalse(decide("+359888123456", lists, now).allow)
        val after = decide("+359888123456", lists, now + hour)
        assertTrue(after.allow)
        assertEquals(Reason.HOME, after.reason)
    }

    @Test fun permanentEntriesNeverExpire() {
        val lists = NumberLists(black = setOf("+44*"))
        assertEquals(Reason.BLACKLIST, decide("+447700900123", lists, Long.MAX_VALUE).reason)
    }

    @Test fun expiredMoreSpecificEntryLetsTheBroaderOneDecide() {
        // The driver is allowed for an hour, while the whole country is blocked forever.
        val lists = NumberLists(black = setOf("+44*")).with(white = true, pattern = "+447700900123", until = now + hour)
        assertTrue(decide("+447700900123", lists, now).allow)
        assertEquals(Reason.BLACKLIST, decide("+447700900123", lists, now + hour).reason)
    }

    @Test fun expiredEntriesNeedTheContactCheckAgain() {
        val lists = NumberLists().with(white = true, pattern = "+44*", until = now + hour)
        assertFalse(NumberRules.needsContactCheck("+447700900123", defaults, lists, now))
        assertTrue(NumberRules.needsContactCheck("+447700900123", defaults, lists, now + hour))
    }

    @Test fun expiredEntriesAreNotListed() {
        val lists = NumberLists().with(white = false, pattern = "+359888123456", until = now + hour)
        assertTrue(NumberRules.isListed("0888123456", bg, lists, now))
        assertFalse(NumberRules.isListed("0888123456", bg, lists, now + hour))
    }

    @Test fun pauseIgnoresAnExpiredAllowedEntry() {
        val paused = defaults.copy(paused = true)
        val lists = NumberLists().with(white = true, pattern = "+447700900123", until = now + hour)
        assertEquals(Reason.WHITELIST, decide("+447700900123", lists, now, paused).reason)
        assertEquals(Reason.PAUSED, decide("+447700900123", lists, now + hour, paused).reason)
        val pausedVerdict = decide("+447700900123", lists, now + hour, paused)
        assertTrue(NumberRules.isRecentCall("+447700900123", pausedVerdict, bg, lists, now + hour))
    }

    @Test fun activeDropsOnlyExpiredEntries() {
        val lists = NumberLists(white = setOf("+359888123456"), black = setOf("+44*"))
            .with(white = true, pattern = "+4930123456", until = now + hour)
            .with(white = false, pattern = "+43*", until = now + 2 * hour)
        assertSame(lists, lists.active(now))
        val later = lists.active(now + hour)
        assertEquals(setOf("+359888123456"), later.white)
        assertEquals(setOf("+44*", "+43*"), later.black)
        assertEquals(mapOf("+43*" to now + 2 * hour), later.expires)
        assertEquals(now + 2 * hour, later.nextExpiry())
        assertNull(lists.active(now + 2 * hour).nextExpiry())
    }

    @Test fun addingAgainChangesTheEnd() {
        val temporary = NumberLists().with(white = true, pattern = "+44*", until = now + hour)
        val permanent = temporary.with(white = true, pattern = "+44*")
        assertTrue(permanent.expires.isEmpty())
        assertEquals(setOf("+44*"), permanent.active(Long.MAX_VALUE).white)
        // Moving to the other list keeps the new end, not the old one.
        val moved = permanent.with(white = false, pattern = "+44*", until = now + 3 * hour)
        assertTrue(moved.white.isEmpty())
        assertEquals(setOf("+44*"), moved.black)
        assertEquals(now + 3 * hour, moved.expires["+44*"])
    }

    @Test fun removingAnEntryForgetsItsEnd() {
        val lists = NumberLists().with(white = false, pattern = "+44*", until = now + hour).without(white = false, pattern = "+44*")
        assertTrue(lists.black.isEmpty())
        assertTrue(lists.expires.isEmpty())
    }

    @Test fun expiresSurviveSerialization() {
        val lists = NumberLists(white = setOf("+359888123456"))
            .with(white = true, pattern = "+447700900123", until = now + hour)
            .with(white = false, pattern = "+43*", until = now + 2 * hour)
        val stored = lists.serializeExpires()
        assertEquals(setOf("${now + hour}\t+447700900123", "${now + 2 * hour}\t+43*"), stored)
        assertEquals(lists.expires, NumberLists.parseExpires(stored))
    }

    @Test fun serializationDropsEndsOfEntriesThatAreGone() {
        val lists = NumberLists(white = setOf("+44*"), expires = mapOf("+44*" to now, "+43*" to now))
        assertEquals(setOf("$now\t+44*"), lists.serializeExpires())
    }

    @Test fun oldListsWithoutEndsStayPermanent() {
        // Versions before temporary entries have no such key: everything in the lists is forever.
        assertTrue(NumberLists.parseExpires(null).isEmpty())
        val lists = NumberLists(white = setOf("+359888123456"), black = setOf("+44*"), expires = NumberLists.parseExpires(null))
        assertSame(lists, lists.active(Long.MAX_VALUE))
    }

    @Test fun brokenStoredEndsAreSkipped() {
        val parsed = NumberLists.parseExpires(setOf("abc\t+44*", "123", "-5\t+43*", "0\t+49*", "${now}\t+359*", "${now}\t"))
        assertEquals(mapOf("+359*" to now), parsed)
    }

    @Test fun timeLeftRoundsUpInTheBestUnit() {
        val minute = 60_000L
        assertEquals(TimeLeft(60, TimeLeft.Unit.MINUTES), TimeLeft.of(now + hour, now))
        assertEquals(TimeLeft(1, TimeLeft.Unit.MINUTES), TimeLeft.of(now + 1, now))
        assertEquals(TimeLeft(1, TimeLeft.Unit.MINUTES), TimeLeft.of(now - minute, now))
        assertEquals(TimeLeft(2, TimeLeft.Unit.MINUTES), TimeLeft.of(now + minute + 1, now))
        assertEquals(TimeLeft(2, TimeLeft.Unit.HOURS), TimeLeft.of(now + hour + 1, now))
        assertEquals(TimeLeft(23, TimeLeft.Unit.HOURS), TimeLeft.of(now + 23 * hour, now))
        // An entry "for 1 day" shows "1 day", not "24 hours".
        assertEquals(TimeLeft(1, TimeLeft.Unit.DAYS), TimeLeft.of(now + 23 * hour + 1, now))
        assertEquals(TimeLeft(1, TimeLeft.Unit.DAYS), TimeLeft.of(now + 24 * hour, now))
        assertEquals(TimeLeft(2, TimeLeft.Unit.DAYS), TimeLeft.of(now + 48 * hour, now))
        assertEquals(TimeLeft(3, TimeLeft.Unit.DAYS), TimeLeft.of(now + 48 * hour + 1, now))
        assertEquals(TimeLeft(7, TimeLeft.Unit.DAYS), TimeLeft.of(now + 7 * 24 * hour, now))
        assertEquals(TimeLeft(30, TimeLeft.Unit.DAYS), TimeLeft.of(now + 30 * 24 * hour, now))
    }

    @Test fun nextChangeIsWhenTheShownTextChanges() {
        val minute = 60_000L
        val day = 24 * hour
        fun check(until: Long, at: Long) {
            val next = TimeLeft.nextChange(until, at)
            assertTrue(next > at && next <= until)
            // Up to the instant of the change the text is the same, and at it the text differs (or the entry has expired).
            assertEquals(TimeLeft.of(until, at), TimeLeft.of(until, next - 1))
            if (next < until) assertTrue(TimeLeft.of(until, at) != TimeLeft.of(until, next))
        }
        for (left in listOf(1L, minute, minute + 1, 59 * minute + 30_000, hour, hour + 1, 5 * hour + 7, 23 * hour,
            23 * hour + 1, day, day + 1, 7 * day, 30 * day)) check(now + left, now)
        // 30 days: the next change is a day away, not a minute.
        assertEquals(now + day, TimeLeft.nextChange(now + 30 * day, now))
        // 1 day: "1 day" stays until 23 hours are left, then "23 hours".
        assertEquals(now + hour, TimeLeft.nextChange(now + day, now))
        assertEquals(now + minute, TimeLeft.nextChange(now + hour, now))
        assertEquals(now, TimeLeft.nextChange(now - 1, now))
    }

    @Test fun nextTimeLeftChangeIsTheEarliestOverAllEntries() {
        val lists = NumberLists()
            .with(white = true, pattern = "+44*", until = now + 30 * 24 * hour)
            .with(white = false, pattern = "+43*", until = now + 90_000)
        assertEquals(now + 30_000, lists.nextTimeLeftChange(now))
        assertNull(NumberLists(white = setOf("+44*")).nextTimeLeftChange(now))
    }
}
