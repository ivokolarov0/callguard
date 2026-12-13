package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Временните записи в белия и черния списък. */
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
        // Точно в края записът вече не важи и номерът е пак просто чужд.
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
        // Шофьорът е пуснат за час, а цялата държава е блокирана завинаги.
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
        // Преместването в другия списък пази новия край, не стария.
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
        // Версиите преди временните записи нямат такъв ключ: всичко в списъците е завинаги.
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
        assertEquals(TimeLeft(24, TimeLeft.Unit.HOURS), TimeLeft.of(now + 24 * hour, now))
        assertEquals(TimeLeft(48, TimeLeft.Unit.HOURS), TimeLeft.of(now + 48 * hour, now))
        assertEquals(TimeLeft(3, TimeLeft.Unit.DAYS), TimeLeft.of(now + 48 * hour + 1, now))
        assertEquals(TimeLeft(7, TimeLeft.Unit.DAYS), TimeLeft.of(now + 7 * 24 * hour, now))
        assertEquals(TimeLeft(30, TimeLeft.Unit.DAYS), TimeLeft.of(now + 30 * 24 * hour, now))
    }
}
