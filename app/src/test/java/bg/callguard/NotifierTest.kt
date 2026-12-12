package bg.callguard

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NotifierTest {

    private lateinit var savedZone: TimeZone

    @Before
    fun setUp() {
        savedZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Sofia"))
    }

    @After
    fun tearDown() = TimeZone.setDefault(savedZone)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis

    @Test
    fun laterTodayIsToday() {
        assertEquals(at(2026, 12, 12, 20, 0), Notifier.nextTime(20 * 60, at(2026, 12, 12, 9, 30)))
    }

    @Test
    fun pastTimeMovesToTomorrow() {
        assertEquals(at(2026, 12, 13, 8, 15), Notifier.nextTime(8 * 60 + 15, at(2026, 12, 12, 9, 30)))
    }

    @Test
    fun exactlyNowMovesToTomorrow() {
        assertEquals(at(2026, 12, 13, 20, 0), Notifier.nextTime(20 * 60, at(2026, 12, 12, 20, 0)))
    }

    @Test
    fun pendingAlarmIsKeptInsideItsWindow() {
        // Приложението е отворено в 20:05, а алармата за 20:00 още не е звъннала: не я отлагаме за утре.
        val planned = at(2026, 12, 12, 20, 0)
        assertEquals(planned, Notifier.plan(planned, 20 * 60, at(2026, 12, 12, 20, 5)))
    }

    @Test
    fun pendingFutureAlarmStays() {
        val planned = at(2026, 12, 12, 20, 0)
        assertEquals(planned, Notifier.plan(planned, 20 * 60, at(2026, 12, 12, 9, 0)))
    }

    @Test
    fun missedAlarmFiresNow() {
        // Телефонът е бил изключен по време на обобщението: показваме го веднага след включването.
        val now = at(2026, 12, 14, 8, 0)
        assertEquals(now, Notifier.plan(at(2026, 12, 12, 20, 0), 20 * 60, now))
    }

    @Test
    fun changedTimeIsPlannedAgain() {
        val now = at(2026, 12, 12, 9, 0)
        assertEquals(at(2026, 12, 12, 18, 30), Notifier.plan(at(2026, 12, 12, 20, 0), 18 * 60 + 30, now))
        assertEquals(at(2026, 12, 12, 18, 30), Notifier.plan(0, 18 * 60 + 30, now))
    }

    @Test
    fun crossesMonthAndDaylightSaving() {
        // В нощта на 25 срещу 26 октомври 2026 часовникът в София се връща с час назад.
        assertEquals(at(2026, 10, 26, 20, 0), Notifier.nextTime(20 * 60, at(2026, 10, 25, 21, 0)))
        assertEquals(at(2027, 1, 1, 7, 0), Notifier.nextTime(7 * 60, at(2026, 12, 31, 23, 0)))
    }
}
