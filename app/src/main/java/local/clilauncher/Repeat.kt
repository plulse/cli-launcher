package local.clilauncher

import java.time.LocalDateTime

/** How often a task comes round: every [n] days, weeks or months, or Monday to Friday. [day] is the day of the month, so that the 31st comes back after February. */
data class Repeat(val n: Int, val unit: String, val day: Int = 0) {
    override fun toString() = when (unit) { "weekday" -> unit; "month" -> "$n month $day"; else -> "$n $unit" }

    val words get() = if (unit == "month" && n % 12 == 0) each(n / 12, "year") else each(n, unit)
    private fun each(n: Int, u: String) = if (n == 1) "every $u" else "every $n ${u}s"

    /**
     * When it is due again after being done. [slot] is when it was meant to be, if this one was moved: the rest keep to that.
     * Ones that were missed are passed over.
     */
    fun next(due: Due, slot: Due?, now: LocalDateTime): Due {
        val from = slot ?: due; val after = maxOf(from.at, due.at)
        return generateSequence(1L) { it + 1 }.map { from.copy(at = step(from.at, it)) }.first { it.at > after && !it.late(now) && (unit != "weekday" || it.at.dayOfWeek.value < 6) }
    }

    private fun step(t: LocalDateTime, k: Long) = when (unit) {
        "week" -> t.plusWeeks(k * n)
        "month" -> t.withDayOfMonth(1).plusMonths(k * n).let { it.withDayOfMonth(minOf(day, it.toLocalDate().lengthOfMonth())) }
        else -> t.plusDays(k * n)
    }

    companion object {
        private val FORM = Regex("([1-9]\\d{0,2}) (day|week)|([1-9]\\d{0,2}) (month) ([1-9]|[12]\\d|3[01])|(weekday)")
        fun read(s: String): Repeat? = FORM.matchEntire(s)?.groupValues?.let { g -> if (g[6].isNotEmpty()) Repeat(1, "weekday") else if (g[4].isNotEmpty()) Repeat(g[3].toInt(), "month", g[5].toInt()) else Repeat(g[1].toInt(), g[2]) }

        private val UNITS = Regex("(?:(\\d{1,3})(?:nd|rd|th)? |(other|second) )?(day|weekday|week|month|year)s?(?: (.+))?")
        private val DAYS = Regex("(?:(other|second|2nd) )?((?:mon|tue|wed|thu|fri|sat|sun)[a-z]*(?: .+)?)")
        private val NTH = Regex("(?:on )?(?:the )?(\\d{1,2})(?:st|nd|rd|th)(?: (.+))?")
        private val DATE = Regex("(?:\\d{1,2}(?:st|nd|rd|th)? )?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec).*")

        private fun of(n: Int, unit: String, d: Due, now: LocalDateTime): Plan? {
            val months = if (unit == "year") n * 12 else n
            val r = if (unit == "month" || unit == "year") Repeat(months, "month", d.at.dayOfMonth) else Repeat(n, unit)
            if (r.n !in 1..999 || unit == "weekday" && n != 1) return null
            return Plan("", if (unit == "weekday" && d.at.dayOfWeek.value > 5) r.next(d, null, now) else d, r)
        }

        /** The next 15th, for "every month on the 15th 9am". */
        private fun nth(day: Int, time: String, n: Int, now: LocalDateTime): Plan? {
            if (day !in 1..31) return null
            val t = Due.typed("today $time".trim(), now) ?: return null; val r = Repeat(n, "month", day)
            return Plan("", (0L..1L).map { t.copy(at = r.copy(n = 1).step(t.at, it)) }.first { !it.late(now) }, r)
        }

        /** Reads what follows "every". [front] is when it starts, if that came first, as in "fri 3pm every week". */
        fun typed(s: String, now: LocalDateTime, front: Due? = null): Plan? {
            val q = s.trim().lowercase()
            UNITS.matchEntire(q)?.destructured?.let { (count, other, unit, rest) ->
                val n = if (other.isNotEmpty()) 2 else count.toIntOrNull() ?: 1
                if (rest.isEmpty()) return of(n, unit, front ?: Due(now.toLocalDate().atStartOfDay(), false), now)
                if (front != null) return null
                if (unit == "month") NTH.matchEntire(rest)?.let { m -> nth(m.groupValues[1].toInt(), m.groupValues[2], n, now)?.let { return it } }
                return Due.typed(rest, now)?.let { of(n, unit, it, now) }
            }
            if (front != null) return null
            DAYS.matchEntire(q)?.destructured?.let { (other, rest) -> return Due.typed(rest, now)?.let { of(if (other.isEmpty()) 1 else 2, "week", it, now) } }
            if (DATE.matches(q)) return Due.typed(q, now)?.let { of(1, "year", it, now) }
            return NTH.matchEntire(q)?.let { m -> nth(m.groupValues[1].toInt(), m.groupValues[2], 1, now) }
        }
    }
}

/** What was typed for a task: its words, when it is due, and how often. */
data class Plan(val text: String, val due: Due?, val repeat: Repeat?) {
    fun words(now: LocalDateTime) = listOfNotNull(due?.words(now), repeat?.words).joinToString(", ")

    companion object {
        /** Splits "timesheet every fri 3pm". The timing has to come last, and anything unclear stays in the task. */
        fun split(s: String, now: LocalDateTime): Plan {
            val w = s.trim().split(Regex("\\s+")); val i = w.indexOfLast { it.lowercase() == "every" }
            if (i == 0 && Repeat.typed(w.drop(1).joinToString(" "), now) != null) return Plan(s, null, null)
            if (i > 0) {
                val end = w.drop(i + 1).joinToString(" "); val words = w.take(i).let { if (it.size > 1 && it.last().lowercase() == "due") it.dropLast(1) else it }.joinToString(" ")
                val (t, d) = Due.split(words, now)
                (if (d != null) Repeat.typed(end, now, d)?.copy(text = t) else null)?.let { return it }
                Repeat.typed(end, now)?.let { return it.copy(text = words) }
            }
            return Due.split(s, now).let { (t, d) -> Plan(t, d, null) }
        }

        /** Reads a timing that is all of [s]. */
        fun typed(s: String, now: LocalDateTime): Plan? = if (Regex("\\bevery\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)) split("x $s", now).takeIf { it.text == "x" && it.repeat != null } else Due.typed(s, now)?.let { Plan("", it, null) }
    }
}
