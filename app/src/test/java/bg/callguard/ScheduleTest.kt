package bg.callguard

import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.TUESDAY
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleTest {

    private val everyDay = DayOfWeek.entries.toSet()

    private fun schedule(start: String, end: String, days: Set<DayOfWeek> = everyDay, mode: ScheduleMode = ScheduleMode.ALLOWED_LIST) =
        Schedule(1, minutes(start), minutes(end), days, mode)

    private fun minutes(hhmm: String): Int = hhmm.substringBefore(':').toInt() * 60 + hhmm.substringAfter(':').toInt()

    /** 2026-12-14 is a Monday. */
    private fun at(day: DayOfWeek, hhmm: String): LocalDateTime =
        LocalDateTime.of(2026, 12, 14 + (day.value - 1), minutes(hhmm) / 60, minutes(hhmm) % 60)

    @Test fun windowWithinADay() {
        val s = schedule("09:00", "17:30")
        assertFalse(s.isActive(at(MONDAY, "08:59")))
        assertTrue(s.isActive(at(MONDAY, "09:00")))
        assertTrue(s.isActive(at(MONDAY, "17:29")))
        // The end is not part of the window.
        assertFalse(s.isActive(at(MONDAY, "17:30")))
    }

    @Test fun windowOverMidnightBelongsToTheDayItStarts() {
        val s = schedule("22:00", "07:00", days = setOf(FRIDAY))
        assertFalse(s.isActive(at(FRIDAY, "21:59")))
        assertTrue(s.isActive(at(FRIDAY, "22:00")))
        assertTrue(s.isActive(at(FRIDAY, "23:59")))
        // Friday night continues into Saturday morning, even though Saturday is not selected.
        assertTrue(s.isActive(at(SATURDAY, "00:00")))
        assertTrue(s.isActive(at(SATURDAY, "06:59")))
        assertFalse(s.isActive(at(SATURDAY, "07:00")))
        assertFalse(s.isActive(at(SATURDAY, "22:30")))
        // Friday morning is the end of Thursday night, and Thursday is not selected.
        assertFalse(s.isActive(at(FRIDAY, "03:00")))
    }

    @Test fun windowOverMidnightWrapsFromSundayToMonday() {
        val s = schedule("23:00", "06:00", days = setOf(SUNDAY))
        assertTrue(s.isActive(at(SUNDAY, "23:30")))
        assertTrue(s.isActive(at(MONDAY, "05:00")))
        assertFalse(s.isActive(at(TUESDAY, "05:00")))
    }

    @Test fun sameStartAndEndIsTheWholeDay() {
        val s = schedule("00:00", "00:00", days = setOf(SATURDAY, SUNDAY))
        assertTrue(s.allDay)
        assertTrue(s.isActive(at(SATURDAY, "00:00")))
        assertTrue(s.isActive(at(SUNDAY, "23:59")))
        assertFalse(s.isActive(at(MONDAY, "00:00")))
        assertFalse(s.isActive(at(FRIDAY, "23:59")))
    }

    @Test fun daylightSavingSwitchKeepsTheWallClock() {
        val s = schedule("22:00", "07:00")
        val sofia = ZoneId.of("Europe/Sofia")
        // 29 March 2026: 03:00 becomes 04:00. 05:30 local time is still in the window, 07:30 no longer.
        val spring = ZonedDateTime.of(2026, 3, 29, 1, 30, 0, 0, sofia)
        assertTrue(s.isActive(spring.plusHours(3).toLocalDateTime()))
        assertFalse(s.isActive(spring.plusHours(5).toLocalDateTime()))
        // 25 October 2026: 04:00 becomes 03:00. The repeated hour is in the window both times.
        val autumn = ZonedDateTime.of(2026, 10, 25, 2, 30, 0, 0, sofia)
        assertEquals(3, autumn.plusHours(1).hour)
        assertEquals(3, autumn.plusHours(2).hour)
        assertTrue(s.isActive(autumn.plusHours(1).toLocalDateTime()))
        assertTrue(s.isActive(autumn.plusHours(2).toLocalDateTime()))
    }

    @Test fun modesCombineAndTheStricterFilterWins() {
        val night = schedule("22:00", "07:00", mode = ScheduleMode.LIST_AND_CONTACTS)
        val late = schedule("01:00", "05:00", mode = ScheduleMode.ALLOWED_LIST)
        val list = listOf(night, late.copy(id = 2))
        assertEquals(setOf(ScheduleMode.LIST_AND_CONTACTS), Schedules.modes(list, at(MONDAY, "23:00")))
        val both = Schedules.modes(list, at(MONDAY, "02:00"))
        assertEquals(setOf(ScheduleMode.LIST_AND_CONTACTS, ScheduleMode.ALLOWED_LIST), both)
        assertEquals(ScheduleMode.ALLOWED_LIST, Schedules.filter(both))
        assertNull(Schedules.filter(setOf(ScheduleMode.SILENCE_ALL)))
        assertTrue(Schedules.modes(list, at(MONDAY, "12:00")).isEmpty())
    }

    @Test fun silenceIsShownBeforeTheOthers() {
        val a = schedule("22:00", "07:00", mode = ScheduleMode.LIST_AND_CONTACTS)
        val b = schedule("22:00", "07:00", mode = ScheduleMode.SILENCE_ALL).copy(id = 2)
        assertEquals(b, Schedules.shown(listOf(a, b)))
        assertNull(Schedules.shown(emptyList()))
    }

    @Test fun activeUntilIsTheRealEnd() {
        val mode = ScheduleMode.ALLOWED_LIST
        // An ordinary window across midnight.
        assertEquals(at(TUESDAY, "07:00"), Schedules.activeUntil(listOf(schedule("22:00", "07:00")), mode, at(MONDAY, "23:15")))
        // All day on Saturday and Sunday: until Monday 00:00, not until the start time.
        val weekend = schedule("22:00", "22:00", days = setOf(SATURDAY, SUNDAY))
        assertEquals(at(SUNDAY, "00:00").plusDays(1), Schedules.activeUntil(listOf(weekend), mode, at(SATURDAY, "10:00")))
        // Back-to-back schedules merge.
        val chained = listOf(schedule("22:00", "07:00"), schedule("07:00", "09:00").copy(id = 2))
        assertEquals(at(TUESDAY, "09:00"), Schedules.activeUntil(chained, mode, at(MONDAY, "23:00")))
        // A different mode does not extend this one.
        val other = listOf(schedule("22:00", "07:00"), schedule("07:00", "09:00", mode = ScheduleMode.SILENCE_ALL).copy(id = 2))
        assertEquals(at(TUESDAY, "07:00"), Schedules.activeUntil(other, mode, at(MONDAY, "23:00")))
        // Never ends, or is not active at all.
        assertNull(Schedules.activeUntil(listOf(schedule("00:00", "00:00")), mode, at(MONDAY, "12:00")))
        assertNull(Schedules.activeUntil(listOf(schedule("22:00", "07:00")), mode, at(MONDAY, "12:00")))
    }

    @Test fun serializeAndParseRoundTrip() {
        val list = listOf(
            Schedule(1, 22 * 60, 7 * 60, everyDay, ScheduleMode.LIST_AND_CONTACTS),
            Schedule(2, 0, 0, setOf(SATURDAY, SUNDAY), ScheduleMode.SILENCE_ALL),
            Schedule(3, 9 * 60 + 15, 17 * 60, setOf(MONDAY, FRIDAY), ScheduleMode.ALLOWED_LIST),
        )
        assertEquals(list, Schedules.parse(Schedules.serialize(list)))
    }

    @Test fun brokenLinesAreSkipped() {
        val text = "1\t60\t120\t1\tALLOWED_LIST\n" +
            "garbage\n" +
            "2\t60\t9999\t1\tALLOWED_LIST\n" +
            "3\t60\t120\t0\tALLOWED_LIST\n" +
            "4\t60\t120\t1\tUNKNOWN_MODE\n"
        assertEquals(listOf(Schedule(1, 60, 120, setOf(MONDAY), ScheduleMode.ALLOWED_LIST)), Schedules.parse(text))
        assertTrue(Schedules.parse(null).isEmpty())
        assertTrue(Schedules.parse("").isEmpty())
    }
}
