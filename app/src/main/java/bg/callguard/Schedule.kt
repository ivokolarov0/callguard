package bg.callguard

import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * Какво важи по време на график. Графикът само добавя ограничения към обичайните правила:
 * черният списък, скритите номера и правилото за държавата работят както винаги.
 */
enum class ScheduleMode {
    /** Звъни само белият списък. */
    ALLOWED_LIST,

    /** Звънят белият списък и контактите (контактът пак минава през обичайните правила). */
    LIST_AND_CONTACTS,

    /** Всяко обаждане, което иначе би звъннало, се заглушава. */
    SILENCE_ALL,
}

/**
 * Часови прозорец [start]–[end] (минути от полунощ, местно време) в дните [days]. Денят е този, в
 * който прозорецът започва: понеделник 22:00–07:00 трае до вторник 07:00. [start] == [end] е цял ден.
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

    /** Чиста логика: часът се подава отвън, за да се тества. Местното време следва смяната на часа. */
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

    /** Активните в момента. */
    fun active(schedules: List<Schedule>, now: LocalDateTime): List<Schedule> = schedules.filter { it.isActive(now) }

    fun modes(schedules: List<Schedule>, now: LocalDateTime): Set<ScheduleMode> =
        active(schedules, now).mapTo(HashSet()) { it.mode }

    /**
     * От двата режима, които ограничават кой звъни, по-строгият: "само белият списък" пред
     * "белият списък и контактите". null, ако нито един не е активен.
     */
    fun filter(modes: Set<ScheduleMode>): ScheduleMode? = when {
        ScheduleMode.ALLOWED_LIST in modes -> ScheduleMode.ALLOWED_LIST
        ScheduleMode.LIST_AND_CONTACTS in modes -> ScheduleMode.LIST_AND_CONTACTS
        else -> null
    }

    /** Графикът, който се показва на екрана, ако са активни няколко: заглушаването, после по-строгият. */
    fun shown(active: List<Schedule>): Schedule? =
        active.firstOrNull { it.mode == ScheduleMode.SILENCE_ALL }
            ?: active.firstOrNull { it.mode == ScheduleMode.ALLOWED_LIST }
            ?: active.firstOrNull()

    /**
     * До кога [mode] остава активен, по всички графици: първата минута след [now], в която нито един
     * график с този режим не важи. Така цял ден (до полунощ, а при няколко поредни дни и по-късно) и
     * графици един след друг (22:00–07:00 и 07:00–09:00) дават истинския край. null, ако не свършва
     * (цял ден всеки ден) или в момента не е активен.
     */
    fun activeUntil(schedules: List<Schedule>, mode: ScheduleMode, now: LocalDateTime): LocalDateTime? {
        val own = schedules.filter { it.mode == mode }
        fun active(t: LocalDateTime) = own.any { it.isActive(t) }
        var t = now.withSecond(0).withNano(0)
        if (!active(t)) return null
        // Най-дълго: всеки ден цял ден, т.е. седмица; минута по минута е под 11 000 проверки.
        repeat(7 * MINUTES_PER_DAY + 1) {
            t = t.plusMinutes(1)
            if (!active(t)) return t
        }
        return null
    }

    /** Ред по ред: `id начало край дни режим`; дните са битове, понеделник = 1. */
    fun serialize(schedules: List<Schedule>): String = schedules.joinToString("") { s ->
        val mask = s.days.fold(0) { m, d -> m or (1 shl (d.value - 1)) }
        "${s.id}\t${s.start}\t${s.end}\t$mask\t${s.mode.name}\n"
    }

    /** Повредените редове и графиците без дни се пропускат. */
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
