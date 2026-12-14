package bg.callguard

import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * What applies during a schedule. A schedule only adds restrictions to the usual rules:
 * the blacklist, hidden numbers and the country rule work as always.
 */
enum class ScheduleMode {
    /** Only the whitelist rings. */
    ALLOWED_LIST,

    /** The whitelist and contacts ring (a contact still goes through the usual rules). */
    LIST_AND_CONTACTS,

    /** Every call that would otherwise ring is silenced. */
    SILENCE_ALL,
}

/**
 * A time window [start]–[end] (minutes since midnight, local time) on the days [days]. The day is the one
 * the window starts on: Monday 22:00–07:00 lasts until Tuesday 07:00. [start] == [end] is a whole day.
 */
data class Schedule(
    val id: Long,
    val start: Int,
    val end: Int,
    val days: Set<DayOfWeek>,
    val mode: ScheduleMode,
) {
    val allDay: Boolean get() = start == end

    val overMidnight: Boolean get() = end < start

    /** Pure logic: the time is passed in so it can be tested. Local time follows daylight saving changes. */
    fun isActive(now: LocalDateTime): Boolean {
        val today = now.dayOfWeek
        val minute = now.hour * 60 + now.minute
        return when {
            allDay -> today in days
            overMidnight -> (today in days && minute >= start) || (today.minus(1) in days && minute < end)
            else -> today in days && minute >= start && minute < end
        }
    }
}

object Schedules {

    const val MINUTES_PER_DAY = 24 * 60

    /** The ones active right now. */
    fun active(schedules: List<Schedule>, now: LocalDateTime): List<Schedule> = schedules.filter { it.isActive(now) }

    fun modes(schedules: List<Schedule>, now: LocalDateTime): Set<ScheduleMode> =
        active(schedules, now).mapTo(HashSet()) { it.mode }

    /**
     * Of the two modes that limit who rings, the stricter one: "whitelist only" over
     * "whitelist and contacts". null if neither is active.
     */
    fun filter(modes: Set<ScheduleMode>): ScheduleMode? = when {
        ScheduleMode.ALLOWED_LIST in modes -> ScheduleMode.ALLOWED_LIST
        ScheduleMode.LIST_AND_CONTACTS in modes -> ScheduleMode.LIST_AND_CONTACTS
        else -> null
    }

    /** The schedule shown on screen when several are active: silencing first, then the stricter one. */
    fun shown(active: List<Schedule>): Schedule? =
        active.firstOrNull { it.mode == ScheduleMode.SILENCE_ALL }
            ?: active.firstOrNull { it.mode == ScheduleMode.ALLOWED_LIST }
            ?: active.firstOrNull()

    /**
     * Until when [mode] stays active across all schedules: the first minute after [now] in which no
     * schedule with this mode applies. This way a whole day (until midnight, or later for several days
     * in a row) and back-to-back schedules (22:00–07:00 and 07:00–09:00) give the real end. null if it
     * never ends (all day every day) or is not active right now.
     */
    fun activeUntil(schedules: List<Schedule>, mode: ScheduleMode, now: LocalDateTime): LocalDateTime? {
        val own = schedules.filter { it.mode == mode }
        fun active(t: LocalDateTime) = own.any { it.isActive(t) }
        var t = now.withSecond(0).withNano(0)
        if (!active(t)) return null
        // At most: all day every day, i.e. a week; minute by minute that is under 11,000 checks.
        repeat(7 * MINUTES_PER_DAY + 1) {
            t = t.plusMinutes(1)
            if (!active(t)) return t
        }
        return null
    }

    /** One per line: `id start end days mode`; days are bits, Monday = 1. */
    fun serialize(schedules: List<Schedule>): String = schedules.joinToString("") { s ->
        val mask = s.days.fold(0) { m, d -> m or (1 shl (d.value - 1)) }
        "${s.id}\t${s.start}\t${s.end}\t$mask\t${s.mode.name}\n"
    }

    /** Corrupt lines and schedules without days are skipped. */
    fun parse(text: String?): List<Schedule> {
        if (text.isNullOrEmpty()) return emptyList()
        return text.lineSequence().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 5) return@mapNotNull null
            val id = p[0].toLongOrNull() ?: return@mapNotNull null
            val start = p[1].toIntOrNull()?.takeIf { it in 0 until MINUTES_PER_DAY } ?: return@mapNotNull null
            val end = p[2].toIntOrNull()?.takeIf { it in 0 until MINUTES_PER_DAY } ?: return@mapNotNull null
            val mask = p[3].toIntOrNull() ?: return@mapNotNull null
            val days = DayOfWeek.entries.filterTo(HashSet()) { mask and (1 shl (it.value - 1)) != 0 }
            val mode = ScheduleMode.entries.firstOrNull { it.name == p[4] } ?: return@mapNotNull null
            if (days.isEmpty()) null else Schedule(id, start, end, days, mode)
        }.toList()
    }
}
