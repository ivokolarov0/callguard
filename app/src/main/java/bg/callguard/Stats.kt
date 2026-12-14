package bg.callguard

/**
 * Counters of blocked calls: by day, by reason, by country and by number. They are kept apart from
 * the log, because it holds only the last [Store.MAX] entries and is wiped by "Clear".
 * Pure logic without Android dependencies, so it can be tested with plain unit tests.
 *
 * @param since when the counters started (on first launch or after "Reset").
 * @param days blocked per day; the key is the day since 1970-01-01 in local time.
 * @param reasons the key is [Reason.name].
 * @param countries the key is the ISO code; [HIDDEN] for a hidden number, [UNKNOWN] for an unknown code.
 * @param numbers the key is the number in canonical form ([NumberRules.canonical]); hidden ones are not counted.
 */
data class Stats(
    val since: Long,
    val days: Map<Long, Int> = emptyMap(),
    val reasons: Map<String, Int> = emptyMap(),
    val countries: Map<String, Int> = emptyMap(),
    val numbers: Map<String, NumberCount> = emptyMap(),
) {
    data class NumberCount(val count: Int, val last: Long)

    val total: Int get() = reasons.values.sum()

    fun isEmpty(): Boolean = total == 0

    /** One blocked call. [number] is canonical, or "" for hidden. */
    fun add(time: Long, day: Long, number: String, reason: String, country: String): Stats {
        val n = if (number.isEmpty()) numbers else numbers + (number to NumberCount((numbers[number]?.count ?: 0) + 1, time))
        return copy(
            days = trimDays(days + (day to (days[day] ?: 0) + 1), day),
            reasons = reasons.inc(reason),
            countries = countries.inc(country),
            numbers = trimNumbers(n),
        )
    }

    /** The count for each of the last [count] days, oldest first; [today] is the last one. */
    fun lastDays(today: Long, count: Int): List<Int> = (today - count + 1..today).map { days[it] ?: 0 }

    fun topReasons(): List<Pair<String, Int>> = top(reasons, Int.MAX_VALUE)

    /** Without the hidden ones: they show under reasons. */
    fun topCountries(limit: Int): List<Pair<String, Int>> = top(countries - HIDDEN, limit)

    fun topNumbers(limit: Int): List<Pair<String, Int>> =
        numbers.entries
            .sortedWith(compareByDescending<Map.Entry<String, NumberCount>> { it.value.count }.thenByDescending { it.value.last })
            .take(limit)
            .map { it.key to it.value.count }

    /** One per line: `s since`, `d day count`, `r reason count`, `c country count`, `n number count last`. */
    fun serialize(): String = buildString {
        append("s\t").append(since).append('\n')
        for ((k, v) in days.toSortedMap()) append("d\t").append(k).append('\t').append(v).append('\n')
        for ((k, v) in reasons) append("r\t").append(clean(k)).append('\t').append(v).append('\n')
        for ((k, v) in countries) append("c\t").append(clean(k)).append('\t').append(v).append('\n')
        for ((k, v) in numbers) append("n\t").append(clean(k)).append('\t').append(v.count).append('\t').append(v.last).append('\n')
    }

    companion object {
        const val HIDDEN = "-"
        const val UNKNOWN = "?"
        /** How many days back are kept. The screen shows at most 30. */
        const val KEEP_DAYS = 366
        /** How many distinct numbers are kept. Beyond that, the least often and least recently blocked are dropped. */
        const val KEEP_NUMBERS = 300

        /** Corrupt lines are skipped. null if there is no `s` line (the file is not from this version). */
        fun parse(text: String): Stats? {
            var since: Long? = null
            val days = HashMap<Long, Int>()
            val reasons = HashMap<String, Int>()
            val countries = HashMap<String, Int>()
            val numbers = HashMap<String, NumberCount>()
            for (line in text.lineSequence()) {
                val p = line.split('\t')
                when (p[0]) {
                    "s" -> since = p.getOrNull(1)?.toLongOrNull() ?: since
                    "d" -> {
                        val day = p.getOrNull(1)?.toLongOrNull() ?: continue
                        days[day] = p.getOrNull(2)?.toIntOrNull() ?: continue
                    }
                    "r" -> reasons[p.getOrNull(1) ?: continue] = p.getOrNull(2)?.toIntOrNull() ?: continue
                    "c" -> countries[p.getOrNull(1) ?: continue] = p.getOrNull(2)?.toIntOrNull() ?: continue
                    "n" -> {
                        val number = p.getOrNull(1) ?: continue
                        val count = p.getOrNull(2)?.toIntOrNull() ?: continue
                        numbers[number] = NumberCount(count, p.getOrNull(3)?.toLongOrNull() ?: 0)
                    }
                }
            }
            return since?.let { Stats(it, days, reasons, countries, numbers) }
        }

        /** The number (canonical, "" for hidden) and the country a call is counted under. */
        fun keys(raw: String, home: Country): Pair<String, String> {
            val number = NumberRules.canonical(raw, home)
            if (number.isEmpty()) return "" to HIDDEN
            return number to (Countries.forNumber(number, home)?.iso ?: UNKNOWN)
        }

        private fun Map<String, Int>.inc(key: String) = this + (key to (this[key] ?: 0) + 1)

        private fun trimDays(days: Map<Long, Int>, today: Long): Map<Long, Int> =
            if (days.keys.all { it > today - KEEP_DAYS }) days else days.filterKeys { it > today - KEEP_DAYS }

        private fun trimNumbers(numbers: Map<String, NumberCount>): Map<String, NumberCount> {
            if (numbers.size <= KEEP_NUMBERS) return numbers
            return numbers.entries
                .sortedWith(compareByDescending<Map.Entry<String, NumberCount>> { it.value.count }.thenByDescending { it.value.last })
                .take(KEEP_NUMBERS)
                .associate { it.key to it.value }
        }

        private fun top(map: Map<String, Int>, limit: Int): List<Pair<String, Int>> =
            map.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(limit)
                .map { it.key to it.value }

        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
    }
}
