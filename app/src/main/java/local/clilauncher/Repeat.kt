package local.clilauncher

import java.time.LocalDate
import java.time.LocalDateTime

/** How often a task comes round: every [n] days, weeks or months, Monday to Friday, or on the days that [unit] names, such as "mon wed fri". [day] is the day of the month, so that the 31st comes back after February.
 * With a [target] it is done that many times in each week or month, on any days. */
data class Repeat(val n: Int, val unit: String, val day: Int = 0, val target: Int = 0) {
    override fun toString() = if (on != null) unit else if (unit == "month") "$n month $day" else "$n $unit"
    /** The days of the week it keeps to, where 0 is Monday, or null for any. */
    private val on: List<Int>? get() = if (unit == "weekday") listOf(0, 1, 2, 3, 4) else unit.split(' ').map { WEEK.indexOf(it) }.takeIf { -1 !in it }
    private fun fits(t: LocalDateTime) = on?.contains(t.dayOfWeek.value - 1) != false

    val words get() = if (target > 0) (if (target == 1) "once" else "$target times") + " a $unit" else if (unit == "month" && n % 12 == 0) each(n / 12, "year") else each(n, unit)
    private fun each(n: Int, u: String) = if (n == 1) "every $u" else "every $n ${u}s"

    /** The first and last day of the week or month that a target's [d] is in. */
    fun first(d: LocalDate): LocalDate = if (unit == "month") d.withDayOfMonth(1) else d.minusDays(d.dayOfWeek.value - 1L)
    fun end(d: LocalDate): LocalDate = if (unit == "month") d.withDayOfMonth(d.lengthOfMonth()) else first(d).plusDays(6)

    /**
     * When it is due again after being done. [slot] is when it was meant to be, if this one was moved: the rest keep to that.
     * Ones that were missed are passed over.
     */
    fun next(due: Due, slot: Due?, now: LocalDateTime): Due {
        if (target > 0) return Due(end(end(now.toLocalDate()).plusDays(1)).atStartOfDay(), false)
        val from = slot ?: due; val after = maxOf(from.at, due.at)
        return generateSequence(1L) { it + 1 }.map { from.copy(at = step(from.at, it)) }.first { it.at > after && !it.late(now) && fits(it.at) }
    }

    /** When it is due again after being done on [day], however long ago that was. Unlike [next], never on that same day. */
    fun after(due: Due, slot: Due?, day: LocalDate) = if (target > 0) next(due, slot, day.atStartOfDay()) else next(due, slot, day.plusDays(1).atStartOfDay())

    /** The days it falls on, counted from [day]: the last one up to [from], and every one after that until the second after [to]. */
    fun around(day: LocalDate, from: LocalDate, to: LocalDate): List<LocalDate> {
        val start = day.atStartOfDay(); fun all(by: Int) = generateSequence(if (by > 0) 0L else -1L) { it + by }.map { step(start, it) }.filter { fits(it) }.map { it.toLocalDate() }
        val before = ArrayList<LocalDate>(); for (d in all(-1)) { before += d; if (d <= from) break }
        val l = before.reversed().toMutableList(); for (d in all(1)) { l += d; if (l.size > 1 && l[l.size - 2] > to) break }
        return l.drop(l.indexOfLast { it <= from })
    }

    private fun step(t: LocalDateTime, k: Long) = when (unit) {
        "week" -> t.plusWeeks(k * n)
        "month" -> t.withDayOfMonth(1).plusMonths(k * n).let { it.withDayOfMonth(minOf(day, it.toLocalDate().lengthOfMonth())) }
        else -> t.plusDays(k * n)
    }

    companion object {
        private val WEEK = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        private val FORM = Regex("([1-9]\\d{0,2}) (day|week)|([1-9]\\d{0,2}) (month) ([1-9]|[12]\\d|3[01])|(weekday)")
        /** Two to six days of the week, in order. */
        private fun named(s: String): Repeat? { val l = s.split(' ').map { WEEK.indexOf(it) }; return Repeat(1, s).takeIf { l.size in 2..6 && l.first() >= 0 && l.zipWithNext().all { (a, b) -> a < b } } }
        fun read(s: String): Repeat? = FORM.matchEntire(s)?.groupValues?.let { g -> if (g[6].isNotEmpty()) Repeat(1, "weekday") else if (g[4].isNotEmpty()) Repeat(g[3].toInt(), "month", g[5].toInt()) else Repeat(g[1].toInt(), g[2]) } ?: named(s)

        /** So many times in each week or month, or null if that can't be. */
        fun target(times: Int, unit: String): Repeat? = when (unit) { "week" -> Repeat(1, unit, 0, times).takeIf { times in 1..7 }; "month" -> Repeat(1, unit, 31, times).takeIf { times in 1..31 }; else -> null }
        private val TIMES = listOf("", "once", "twice", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
        private val TARGET = Regex("(.+?),? (?:(?:with )?(?:a )?target (?:of )?)?(?:(once|twice)|(\\d{1,2}|${TIMES.drop(3).joinToString("|")}) ?(?:times?|days?|x))(?: in)?(?: an? | per | each | every | ?/ ?)(week|month)", RegexOption.IGNORE_CASE)
        /** Splits "gym, 5 times a week". Null without a target at the end. */
        fun targeted(s: String, now: LocalDateTime): Plan? = TARGET.matchEntire(s.trim().replace(Regex("\\s+"), " "))?.destructured?.let { (what, some, count, unit) ->
            val w = (some + count).lowercase(); val r = target(w.toIntOrNull() ?: TIMES.indexOf(w), unit.lowercase()) ?: return null
            Plan(what, Due(r.end(now.toLocalDate()).atStartOfDay(), false), r)
        }

        private val UNITS = Regex("(?:(\\d{1,3})(?:nd|rd|th)? |(other|second) )?(day|weekday|week|month|year)s?(?: (.+))?")
        private const val NAME = "(?:mon|tues?|wed(?:nes)?|thu(?:rs?)?|fri|sat(?:ur)?|sun)(?:days?)?"
        private val SOME = Regex("($NAME(?:(?: ?, ?and | ?, ?| ?& ?| and | to | ?- ?| )$NAME)+)(?: (.+))?")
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

        /** Several days, for "every mon, wed and fri 2pm" or "every tue to thu". */
        private fun some(names: String, time: String, now: LocalDateTime): Plan? {
            val l = ArrayList<Int>(); var range = false
            for (w in Regex("$NAME|to|-").findAll(names).map { it.value }) {
                if (w == "to" || w == "-") { range = true; continue }
                val d = WEEK.indexOf(w.take(3)); if (range) { var k = l.last(); while (k != d) { k = (k + 1) % 7; l += k } } else l += d
                range = false
            }
            val t = Due.typed("today $time".trim(), now) ?: return null; val days = l.distinct().sorted()
            val r = when (days) { listOf(0, 1, 2, 3, 4) -> Repeat(1, "weekday"); (0..6).toList() -> Repeat(1, "day"); listOf(days[0]) -> Repeat(1, "week"); else -> named(days.joinToString(" ") { WEEK[it] }) } ?: return null
            return Plan("", (0L..7L).map { t.copy(at = t.at.plusDays(it)) }.first { !it.late(now) && it.at.dayOfWeek.value - 1 in days }, r)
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
            SOME.matchEntire(q)?.destructured?.let { (names, time) -> return some(names, time, now) }
            DAYS.matchEntire(q)?.destructured?.let { (other, rest) -> return Due.typed(rest, now)?.let { of(if (other.isEmpty()) 1 else 2, "week", it, now) } }
            if (DATE.matches(q)) return Due.typed(q, now)?.let { of(1, "year", it, now) }
            return NTH.matchEntire(q)?.let { m -> nth(m.groupValues[1].toInt(), m.groupValues[2], 1, now) }
        }
    }
}

/** What was typed for a task: its words, when it is due, and how often. */
data class Plan(val text: String, val due: Due?, val repeat: Repeat?) {
    fun words(now: LocalDateTime) = if (repeat != null && repeat.target > 0) repeat.words else listOfNotNull(repeat?.words, due?.words(now)).joinToString(", ")

    companion object {
        /** Splits "timesheet every fri 3pm". The timing has to come last, and anything unclear stays in the task. */
        fun split(s: String, now: LocalDateTime): Plan = Repeat.targeted(s, now) ?: timing(s, now)

        private fun timing(s: String, now: LocalDateTime): Plan {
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

        /** Might as well be a scale, such as 1:50, or a price. */
        private val DOUBT = Regex("\\d{1,2}[:.]\\d{2}|at \\d{1,2}\\.\\d{2}", RegexOption.IGNORE_CASE)
        private val DAY = Regex("(?:on )?(?:today|tomorrow|(?:mon|tues|wednes|thurs|fri|satur|sun)day|\\d{1,2}(?:st|nd|rd|th)? ${Booking.MONTH}.*|${Booking.MONTH} \\d.*)", RegexOption.IGNORE_CASE)

        /**
         * The same for text from another app, where the time can be anywhere. If it isn't at the end, all the words stay.
         * Nobody looks it over before it is saved, so anything in doubt is left out, and so is a time that has passed.
         */
        fun shared(s: String, now: LocalDateTime): Plan {
            val w = s.trim().split(Regex("\\s+")).map { it.trim(',', '.', ';', '(', ')', '?', '!') }
            val p = timing(s, now)
            if (p.due != null && !p.due.late(now) && !DOUBT.matches(w.drop(p.text.split(' ').size).joinToString(" "))) return p
            val found = ArrayList<Due>(); var i = 0
            while (i < w.size) {
                val t = w.drop(i).take(8).joinToString(" ") + " x"; val b = Booking.read(t, now); if (b == null) { i++; continue }
                val said = t.dropLast(b.what.length).trim(); val d = Due(b.start, b.end != null)
                // A date without a year that comes round so much later was more likely this year's.
                if (!d.late(now) && (Regex("20\\d\\d").containsMatchIn(said) || d.at < now.plusMonths(6)) && if (d.timed) !DOUBT.matches(said) else DAY.matches(said)) found += d
                // Its words are used up, so the 9am of a day that has passed isn't read again as the next 9am.
                i += maxOf(1, said.split(' ').size)
            }
            return Plan(s, found.firstOrNull { it.timed } ?: found.firstOrNull(), null)
        }

        /** Reads a timing that is all of [s]. */
        fun typed(s: String, now: LocalDateTime): Plan? = Repeat.targeted("x $s", now)?.takeIf { it.text == "x" }?.copy(text = "") ?: if (Regex("\\bevery\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)) split("x $s", now).takeIf { it.text == "x" && it.repeat != null } else Due.typed(s, now)?.let { Plan("", it, null) }
    }
}

/** Reads which day before today was meant, for marking off what was forgotten. */
object Past {
    private val WEEK = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private val DAY = Regex("(?:(.*?\\S) )?(?:(?:on|last) )?(today|yesterday|(\\d{1,2}) days? ago|(mon|tues?|wed(?:nes)?|thu(?:rs?)?|fri|sat(?:ur)?|sun)(?:day)?)", RegexOption.IGNORE_CASE)
    /** Splits "gym fri" into its words and the last Friday before [today]. Without a day at the end that is null. */
    fun split(s: String, today: LocalDate): Pair<String, LocalDate?> {
        val t = s.trim().replace(Regex("\\s+"), " "); val g = DAY.matchEntire(t)?.groupValues ?: return t to null; val w = g[2].lowercase()
        val back = if (w == "today") 0 else if (w == "yesterday") 1 else if (g[3].isNotEmpty()) g[3].toInt() else Math.floorMod(today.dayOfWeek.value - 2 - WEEK.indexOf(w.take(3)), 7) + 1
        return g[1].removeSuffix(",") to today.minusDays(back.toLong())
    }
    fun words(d: LocalDate, today: LocalDate) = when (d) { today -> "today"; today.minusDays(1) -> "yesterday"; else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")).lowercase() }
}
