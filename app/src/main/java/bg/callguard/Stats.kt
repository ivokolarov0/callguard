package bg.callguard

/**
 * Броячи на блокираните обаждания: по дни, по причина, по държава и по номер. Пазят се отделно от
 * лога, защото той държи само последните [Store.MAX] записа и се изтрива с "Изчисти".
 * Чиста логика без Android зависимости, за да се тества с обикновени unit тестове.
 *
 * @param since кога са започнали броячите (при първи старт или след "Нулирай").
 * @param days блокирани за деня; ключът е денят от 1970-01-01 по местно време.
 * @param reasons ключът е [Reason.name].
 * @param countries ключът е ISO кодът; [HIDDEN] за скрит номер, [UNKNOWN] за непознат код.
 * @param numbers ключът е номерът в каноничен вид ([NumberRules.canonical]); скритите не влизат.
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

    /** Едно блокирано обаждане. [number] е каноничен или "" за скрит. */
    fun add(time: Long, day: Long, number: String, reason: String, country: String): Stats {
        val n = if (number.isEmpty()) numbers else numbers + (number to NumberCount((numbers[number]?.count ?: 0) + 1, time))
        return copy(
            days = trimDays(days + (day to (days[day] ?: 0) + 1), day),
            reasons = reasons.inc(reason),
            countries = countries.inc(country),
            numbers = trimNumbers(n),
        )
    }

    /** Броят за всеки от последните [count] дни, най-старият първи; [today] е последният. */
    fun lastDays(today: Long, count: Int): List<Int> = (today - count + 1..today).map { days[it] ?: 0 }

    fun topReasons(): List<Pair<String, Int>> = top(reasons, Int.MAX_VALUE)

    /** Без скритите: те се виждат при причините. */
    fun topCountries(limit: Int): List<Pair<String, Int>> = top(countries - HIDDEN, limit)

    fun topNumbers(limit: Int): List<Pair<String, Int>> =
        numbers.entries
            .sortedWith(compareByDescending<Map.Entry<String, NumberCount>> { it.value.count }.thenByDescending { it.value.last })
            .take(limit)
            .map { it.key to it.value.count }

    /** Ред по ред: `s since`, `d ден брой`, `r причина брой`, `c държава брой`, `n номер брой последно`. */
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
        /** Дните назад, които се пазят. Екранът показва най-много 30. */
        const val KEEP_DAYS = 366
        /** Колко различни номера се пазят. Над това отпадат най-рядко и най-отдавна блокираните. */
        const val KEEP_NUMBERS = 300

        /** Повредените редове се пропускат. null, ако няма ред `s` (файлът не е от тази версия). */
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

        /** Номерът (каноничен, "" за скрит) и държавата, под които се брои едно обаждане. */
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
