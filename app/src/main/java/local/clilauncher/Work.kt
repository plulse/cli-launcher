package local.clilauncher

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Unit conversion, such as "25.4mm in" or "80 kg to lb". No Android in this file. */
object Units {
    private class U(val kind: String, val size: Double, val zero: Double = 0.0)
    private val all = mapOf(
        "mm" to U("length", .001), "cm" to U("length", .01), "m" to U("length", 1.0), "km" to U("length", 1000.0),
        "in" to U("length", .0254), "ft" to U("length", .3048), "yd" to U("length", .9144), "mi" to U("length", 1609.344),
        "g" to U("mass", .001), "kg" to U("mass", 1.0), "t" to U("mass", 1000.0), "lb" to U("mass", .45359237), "oz" to U("mass", .028349523125),
        "kpa" to U("pressure", 1e3), "mpa" to U("pressure", 1e6), "bar" to U("pressure", 1e5), "psi" to U("pressure", 6894.757293168),
        "n" to U("force", 1.0), "kn" to U("force", 1000.0), "lbf" to U("force", 4.4482216152605), "nm" to U("torque", 1.0), "ftlb" to U("torque", 1.3558179483314),
        "ml" to U("volume", .001), "l" to U("volume", 1.0), "gal" to U("volume", 3.785411784), "kmh" to U("speed", 1 / 3.6), "mph" to U("speed", .44704), "ms" to U("speed", 1.0),
        "c" to U("temperature", 1.0, 273.15), "f" to U("temperature", 5 / 9.0, 459.67 * 5 / 9),
    )
    private val same = mapOf("inch" to "in", "inches" to "in", "\"" to "in", "feet" to "ft", "foot" to "ft", "lbs" to "lb", "tonne" to "t", "tonnes" to "t", "litres" to "l", "kph" to "kmh", "km/h" to "kmh", "m/s" to "ms", "metres" to "m")
    private val shape = Regex("(-?\\d+(?:\\.\\d+)?|-?\\.\\d+)\\s*([a-z/\"]+)\\s+(?:(?:to|in)\\s+)?([a-z/\"]+)")

    /** The answer, or null if this is not a conversion. */
    fun convert(q: String): String? {
        val m = shape.matchEntire(q.trim().lowercase()) ?: return null
        val (n, a, b) = m.destructured
        val from = all[same[a] ?: a] ?: return null
        val to = all[same[b] ?: b] ?: return null
        if (from.kind != to.kind) return "$a and $b don't measure the same thing"
        val v = (n.toDouble() * from.size + from.zero - to.zero) / to.size
        // A number of several hundred digits is too long to work with.
        return if (v.isFinite()) tidy(v) + " " + (same[b] ?: b) else null
    }

    private val partner = mapOf("mm" to "in", "cm" to "in", "m" to "ft", "km" to "mi", "in" to "mm", "ft" to "m", "yd" to "m", "mi" to "km", "g" to "oz", "kg" to "lb", "t" to "lb", "lb" to "kg", "oz" to "g",
        "kpa" to "psi", "mpa" to "psi", "bar" to "psi", "psi" to "kpa", "n" to "lbf", "kn" to "lbf", "lbf" to "n", "nm" to "ftlb", "ftlb" to "nm", "ml" to "l", "l" to "gal", "gal" to "l", "kmh" to "mph", "mph" to "kmh", "ms" to "kmh", "c" to "f", "f" to "c")
    private val measure = Regex("(?<![\\d./])(-?\\d+(?:\\.\\d+)?)\\s*°?([a-z]+(?:/[a-z]+)?|\")(?![a-z\\d])")

    /** Every size in some text, with what it is in the other system: "25.4 mm = 1 in". */
    fun common(text: String): List<String> = measure.findAll(text.lowercase().replace(Regex("(?<=\\d),(?=\\d{3}(?!\\d))"), "")).mapNotNull { m ->
        val (n, u) = m.destructured; val from = same[u] ?: u
        partner[from]?.let { convert("$n $from $it") }?.let { "$n $from = $it" }
    }.distinct().take(5).toList()

    /** Five significant figures, but never fewer than the whole number. */
    fun tidy(v: Double): String {
        val d = BigDecimal(v)
        val whole = d.precision() - d.scale()
        return d.setScale((5 - whole).coerceIn(0, 8), RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }
}

object Plate {
    private val metals = mapOf("steel" to 7850, "stainless" to 8000, "alu" to 2700, "aluminium" to 2700)
    private val shape = Regex("(\\d+(?:\\.\\d+)?)\\s*[x*]\\s*(\\d+(?:\\.\\d+)?)\\s*[x*]\\s*(\\d+(?:\\.\\d+)?)((?:\\s+\\S+)*)")

    /** "2400x1200x6", in millimetres, then a metal or a quantity if wanted. Null if it can't be read. */
    fun weigh(q: String): String? {
        val m = shape.matchEntire(q.trim().lowercase()) ?: return null
        var metal = "steel"; var count = 1
        for (w in m.groupValues[4].split(' ').filter { it.isNotEmpty() })
            if (w in metals) metal = w else count = w.removePrefix("x").toIntOrNull()?.takeIf { it > 0 } ?: return null
        val each = m.groupValues.subList(1, 4).fold(1.0) { a, s -> a * s.toDouble() } * 1e-9 * metals.getValue(metal)
        if (!(each * count).isFinite()) return null
        val one = "${Units.tidy(each)} kg" + if (count > 1) " each, ${Units.tidy(each * count)} kg for $count" else ""
        return "$one ($metal, ${metals[metal]} kg/m3)"
    }
}

/** Reads times such as "3pm", "6:30", "tomorrow 9am" and "20m" (from now). */
object When {
    private val span = Regex("(?:in )?(\\d{1,4}) ?(m|min|mins|minutes|h|hr|hrs|hour|hours)(?: (.*))?")
    private val clock = Regex("(?:at )?(\\d{1,2})(?:[:.](\\d{2}))? ?(am|pm)?(?: (.*))?", RegexOption.IGNORE_CASE)

    /** The time, and whatever follows it. Null if there is no clear time: a bare "6" could mean morning or evening. */
    fun read(q: String, now: LocalDateTime): Pair<LocalDateTime, String>? {
        val s = q.trim().replace(Regex("\\s+"), " ")
        span.matchEntire(s)?.let { m ->
            val n = m.groupValues[1].toLong().takeIf { it > 0 } ?: return null
            return (if (m.groupValues[2][0] == 'h') now.plusHours(n) else now.plusMinutes(n)) to m.groupValues[3]
        }
        val later = s.startsWith("tomorrow ", ignoreCase = true)
        val m = clock.matchEntire(if (later) s.substring(9) else s) ?: return null
        val (h, min, half, rest) = m.destructured
        if (min.isEmpty() && half.isEmpty()) return null
        var hour = h.toInt()
        if (half.isNotEmpty()) { if (hour !in 1..12) return null; hour = hour % 12 + if (half.lowercase() == "pm") 12 else 0 }
        if (hour > 23 || (min.toIntOrNull() ?: 0) > 59) return null
        val t = now.toLocalDate().atTime(LocalTime.of(hour, min.toIntOrNull() ?: 0))
        return (if (later || !t.isAfter(now)) t.plusDays(1) else t) to rest
    }

    /** A time of day alone, such as 7am or 6:30, in minutes from midnight. */
    fun minute(q: String): Int? = if (!q[0].isDigit() || span.matches(q.trim())) null else read(q, LocalDate.now().atStartOfDay())?.takeIf { it.second.isEmpty() }?.first?.let { it.hour * 60 + it.minute }
}

/** Reads an appointment such as "fri 2pm site meeting" or "12 jan 9am-11am audit". Days come before months, as in Australia. */
object Booking {
    /** [end] is null for the whole day. */
    class Slot(val start: LocalDateTime, val end: LocalDateTime?, val what: String)

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private const val YEAR = "(?: (20\\d{2}))?"
    private fun head(s: String) = Regex("(?:on )?$s(?: (.*))?", RegexOption.IGNORE_CASE)
    private val word = head("(today|tomorrow)")
    private val week = head("(mon(?:day)?|tue(?:s(?:day)?)?|wed(?:nesday)?|thu(?:r(?:s(?:day)?)?)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?)")
    private val dayMonth = head("(\\d{1,2})(?:st|nd|rd|th)? $MONTH$YEAR")
    private val monthDay = head("$MONTH (\\d{1,2})(?:st|nd|rd|th)?$YEAR")
    private val slashes = head("(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?")
    private const val CLOCK = "(\\d{1,2})(?:[:.](\\d{2}))? ?(am|pm)?"
    private val times = Regex("(?:at )?$CLOCK(?: ?(?:-|to|until) ?$CLOCK)?(?: (.*))?", RegexOption.IGNORE_CASE)

    private fun time(h: String, m: String, half: String): LocalTime? {
        var hour = h.toInt(); val min = m.toIntOrNull() ?: 0
        if (half.isNotEmpty()) { if (hour !in 1..12) return null; hour = hour % 12 + if (half.lowercase() == "pm") 12 else 0 }
        return if (hour > 23 || min > 59) null else LocalTime.of(hour, min)
    }

    /** The first day or time anywhere in some text, or null. The words around it are left to the caller. */
    fun within(text: String, now: LocalDateTime): Slot? {
        val w = text.split(' ')
        return w.indices.firstNotNullOfOrNull { i -> read(w.subList(i, minOf(i + 8, w.size)).joinToString(" ") { it.trim(',', '.', ';', '(', ')', '?', '!') } + " x", now) }
    }

    /** Null if the day or time can't be read for certain, or nothing says what it is. */
    fun read(q: String, now: LocalDateTime): Slot? = try {
        val s = q.trim().replace(Regex("\\s+"), " "); val today = now.toLocalDate()
        var day: LocalDate? = null; var rest = s; var weekday = false
        fun on(d: String, m: Int, y: String): LocalDate {
            if (y.isNotEmpty()) return LocalDate.of(if (y.length == 2) 2000 + y.toInt() else y.toInt(), m, d.toInt())
            // Without a year it is the next time that date comes round, which for 29 February can be a few years off.
            return (0..8).firstNotNullOf { n -> runCatching { LocalDate.of(today.year + n, m, d.toInt()) }.getOrNull()?.takeIf { !it.isBefore(today) } }
        }
        fun month(w: String) = months.indexOf(w.take(3).lowercase()) + 1
        word.matchEntire(s)?.let { m -> day = if (m.groupValues[1].lowercase() == "today") today else today.plusDays(1); rest = m.groupValues[2] }
            ?: week.matchEntire(s)?.let { m ->
                val d = DayOfWeek.entries.first { it.name.startsWith(m.groupValues[1].take(3).uppercase()) }
                day = today.plusDays(((d.value - today.dayOfWeek.value + 7) % 7).toLong()); weekday = true; rest = m.groupValues[2]
            }
            ?: dayMonth.matchEntire(s)?.let { m -> day = on(m.groupValues[1], month(m.groupValues[2]), m.groupValues[3]); rest = m.groupValues[4] }
            ?: monthDay.matchEntire(s)?.let { m -> day = on(m.groupValues[2], month(m.groupValues[1]), m.groupValues[3]); rest = m.groupValues[4] }
            ?: slashes.matchEntire(s)?.let { m -> day = on(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3]); rest = m.groupValues[4] }
        // A number is only a time if it says so: "fri 3 beams to site" is about three beams.
        val t = times.matchEntire(rest)?.takeIf { m -> m.groupValues[2].isNotEmpty() || m.groupValues[3].isNotEmpty() || m.groupValues[6].isNotEmpty() }
        if (t == null) {
            if (day == null || rest.isBlank() || Regex("\\d{1,2}[:.]\\d{2}.*").matches(rest)) null
            else Slot((if (weekday && day == today) day.plusDays(7) else day).atStartOfDay(), null, rest)
        } else {
            val (h1, m1, a1, h2, m2, a2, what) = t.destructured
            val b = if (h2.isEmpty()) null else time(h2, m2, a2)
            // In "2-4pm" the start takes the pm from the end, unless that would put it after, as in "11-1pm".
            val a = if (a1.isEmpty() && a2.isNotEmpty()) time(h1, m1, a2)?.takeIf { b != null && it.isBefore(b) } ?: time(h1, m1, "am") else time(h1, m1, a1)
            if (a == null || h2.isNotEmpty() && b == null || what.isBlank()) null else {
                var start = (day ?: today).atTime(a)
                if (!start.isAfter(now)) { if (day == null) start = start.plusDays(1) else if (weekday) start = start.plusDays(7) }
                var end = if (b == null) start.plusHours(1) else start.toLocalDate().atTime(b)
                if (!end.isAfter(start)) end = end.plusDays(1)
                Slot(start, end, what)
            }
        }
    } catch (e: DateTimeException) { null } catch (e: NoSuchElementException) { null }
}
