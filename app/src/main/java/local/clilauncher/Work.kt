package local.clilauncher

import java.math.BigDecimal
import java.math.RoundingMode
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
        return tidy((n.toDouble() * from.size + from.zero - to.zero) / to.size) + " " + (same[b] ?: b)
    }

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
}
