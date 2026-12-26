package local.clilauncher

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

// The tables and wording are in answers/, which every app is tested against. No Android in this file.

/** What steel sections weigh, such as "310ub40.4 6m", "100x50x3 rhs 6m x4" or "75x75x6 ea". */
object Sections {
    /** The name says what a metre weighs. */
    private val beams = mapOf(
        "ub" to "610 125 113 101, 530 92.4 82.0, 460 82.1 74.6 67.1, 410 59.7 53.7, 360 56.7 50.7 44.7, 310 46.2 40.4 32.0, 250 37.3 31.4 25.7, 200 29.8 25.4 22.3 18.2, 180 22.2 18.1 16.1, 150 18.0 14.0",
        "uc" to "310 158 137 118 96.8, 250 89.5 72.9, 200 59.5 52.2 46.2, 150 37.2 30.0 23.4, 100 14.8",
    ).mapValues { (_, s) -> s.split(", ").map { it.split(' ') }.associate { it[0] to it.drop(1) } }
    private val channels = "380 55.2, 300 40.1, 250 35.5, 230 25.1, 200 22.9, 180 20.9, 150 17.7, 125 11.9, 100 8.33, 75 5.92".split(", ").associate { it.substringBefore(' ') to it.substringAfter(' ') }
    /** Many are rolled thinner than their name says, so their sizes alone would give too much. */
    private val angles = ("200x200x26 76.8, 200x200x20 60.1, 200x200x18 54.4, 200x200x16 48.7, 200x200x13 40.0, 150x150x19 42.1, 150x150x16 35.4, 150x150x12 27.3, 150x150x10 21.9, " +
        "125x125x16 29.1, 125x125x12 22.5, 125x125x10 18.0, 125x125x8 14.9, 100x100x12 17.7, 100x100x10 14.2, 100x100x8 11.8, 100x100x6 9.16, 90x90x10 12.7, 90x90x8 10.6, 90x90x6 8.22, " +
        "75x75x10 10.5, 75x75x8 8.73, 75x75x6 6.81, 75x75x5 5.27, 65x65x10 9.02, 65x65x8 7.51, 65x65x6 5.87, 65x65x5 4.56, 55x55x6 4.93, 55x55x5 3.84, 50x50x8 5.68, 50x50x6 4.46, 50x50x5 3.48, 50x50x3 2.31, " +
        "40x40x6 3.50, 40x40x5 2.73, 40x40x3 1.83, 30x30x6 2.56, 30x30x5 2.01, 30x30x3 1.35, 25x25x6 2.08, 25x25x5 1.65, 25x25x3 1.12, " +
        "150x100x12 22.5, 150x100x10 18.0, 150x90x16 27.9, 150x90x12 21.6, 150x90x10 17.3, 150x90x8 14.3, 125x75x12 17.7, 125x75x10 14.2, 125x75x8 11.8, 125x75x6 9.16, " +
        "100x75x10 12.4, 100x75x8 10.3, 100x75x6 7.98, 75x50x8 7.23, 75x50x6 5.66, 75x50x5 4.40, 65x50x8 6.59, 65x50x6 5.16, 65x50x5 4.02").split(", ").associate { it.substringBefore(' ') to it.substringAfter(' ') }

    private const val N = "\\d+(?:\\.\\d+)?"
    private const val KIND = "shs|rhs|chs|pipe|flat|angle|ea|ua"
    private val named = Regex("(\\d+) ?(ub|uc|pfc)(?: ?($N))?((?: .+)?)")
    private val sized = Regex("(?:($KIND) )?($N(?: ?[x*] ?$N){1,2})(?: ?($KIND))?((?: .+)?)")
    private val long = Regex("($N) (mm|m)\\b")

    /** Null if this is not about a section, or if a number in it is too long to work with. */
    fun weigh(q: String): String? = try { read(q) } catch (e: NumberFormatException) { null }

    private fun read(q: String): String? {
        val s = q.trim().lowercase().replace(Regex("\\s+"), " ").replace(long, "$1$2")
        named.matchEntire(s)?.destructured?.let { (size, kind, mass, rest) -> return named(size, kind, mass, rest) }
        val (before, sizes, after, rest) = sized.matchEntire(s)?.destructured ?: return null
        if (before.isEmpty() == after.isEmpty()) return null
        val (name, metre, note) = made(before + after, sizes.split('x', '*').map { it.trim().toDouble() }) ?: return null
        return total(name, metre, note, rest)
    }

    private fun named(size: String, kind: String, mass: String, rest: String): String? {
        if (kind == "pfc") return if (mass.isNotEmpty()) null else channels[size]?.let { total("${size}PFC", it.toDouble(), "", rest) } ?: "There is no ${size}PFC. They are ${channels.keys.joinToString(", ")}"
        val all = beams.getValue(kind); val k = kind.uppercase()
        val l = all[size] ?: return "There is no $size$k. They are ${all.keys.joinToString(", ")}"
        // 310UB40 is a common way to say 310UB40.4.
        val m = l.firstOrNull { it.toDouble() == mass.toDoubleOrNull() } ?: l.singleOrNull { BigDecimal(it).setScale(0, RoundingMode.HALF_UP).toPlainString() == mass }
        return if (m != null) total("$size$k$m", m.toDouble(), "", rest) else (if (mass.isEmpty()) "" else "There is no $size$k$mass. ") + "$size$k comes in ${l.joinToString(", ")} kg/m"
    }

    /** Its name, what a metre weighs, and anything to say about that. */
    private fun made(kind: String, d: List<Double>): Triple<String, Double, String>? {
        fun name(l: List<Double>, k: String) = l.joinToString("x") { BigDecimal(it).round(MathContext(8)).stripTrailingZeros().toPlainString() } + " $k"
        val t = d.last(); if (t <= 0 || d.size != if (kind in listOf("chs", "pipe", "flat")) 2 else 3) return null
        return when (kind) {
            "flat" -> Triple(name(d, "flat"), d[0] * t * STEEL, "")
            "chs", "pipe" -> if (t * 2 >= d[0]) null else Triple(name(d, "CHS"), three(Math.PI * (d[0] - t) * t * STEEL), "")
            "shs", "rhs" -> {
                val (b, h) = d.take(2).sortedDescending(); if (kind == "shs" && b != h) return null
                // The corners are round: twice the thickness outside, or 2.5 times over 3 mm.
                val out = t * if (t > 3) 2.5 else 2.0; if (out * 2 > h) return null
                Triple(name(listOf(b, h, t), if (b == h) "SHS" else "RHS"), three((2 * t * (b + h - 2 * t) - (4 - Math.PI) * (out * out - (out - t) * (out - t))) * STEEL), "")
            }
            else -> {
                val (a, b) = d.take(2).sortedDescending(); if (t >= b || kind == "ea" && a != b || kind == "ua" && a == b) return null
                val k = if (a == b) "EA" else "UA"; val n = name(listOf(a, b, t), k)
                angles[n.substringBefore(' ')]?.let { Triple(n, it.toDouble(), "") } ?: Triple(n, three(t * (a + b - t) * STEEL), ", not a listed size")
            }
        }
    }

    /** A length such as 6m or 6000mm, and how many, in either order. */
    private fun total(name: String, metre: Double, note: String, rest: String): String? {
        var long: Double? = null; var count = 0
        for (w in rest.split(' ').filter { it.isNotEmpty() }) {
            val unit = if (w.endsWith("mm")) "mm" else if (w.endsWith("m")) "m" else ""
            if (unit.isNotEmpty()) { if (long != null) return null; long = w.removeSuffix(unit).takeIf { Regex(N).matches(it) }?.toDouble()?.times(if (unit == "mm") .001 else 1.0)?.takeIf { it > 0 } ?: return null }
            else { if (count > 0) return null; count = w.removePrefix("x").toIntOrNull()?.takeIf { it > 0 } ?: return null }
        }
        val each = "${Units.tidy(metre)} kg/m"
        if (long == null) return if (count > 0) null else "$each ($name$note)"
        val one = metre * long
        return "${Units.tidy(one)} kg" + (if (count > 1) " each, ${Units.tidy(one * count)} kg for $count" else "") + " ($name, $each$note)"
    }

    /** Three figures, as the makers' tables have it. */
    private fun three(v: Double) = BigDecimal(v).round(MathContext(3, RoundingMode.HALF_UP)).toDouble()

    /** Kilograms in a square millimetre a metre long. */
    private const val STEEL = .00785
}

/** Tapping drills, spanners and clearance holes for metric threads, in millimetres. */
object Bolts {
    /** [din] is the spanner of the older standard, and [site] that of a high-strength structural bolt, or 0 where there is none. */
    private class Size(val pitch: String, val drill: String, val spanner: String, val din: Int, val site: Int, val hole: String, val fine: Map<String, String>)
    private val all = """
        3 0.5 2.5 5.5 0 0 3.4
        4 0.7 3.3 7 0 0 4.5
        5 0.8 4.2 8 0 0 5.5
        6 1 5 10 0 0 6.6
        8 1.25 6.8 13 0 0 9 1=7
        10 1.5 8.5 16 17 0 11 1=9 1.25=8.8
        12 1.75 10.2 18 19 21 13.5 1=11 1.25=10.8 1.5=10.5
        14 2 12 21 22 0 15.5 1.5=12.5
        16 2 14 24 0 27 17.5 1=15 1.5=14.5
        18 2.5 15.5 27 0 0 20 1.5=16.5 2=16
        20 2.5 17.5 30 0 32 22 1.5=18.5 2=18
        22 2.5 19.5 34 32 0 24 1.5=20.5 2=20
        24 3 21 36 0 41 26 1.5=22.5 2=22
        27 3 24 41 0 0 30 2=25
        30 3.5 26.5 46 0 50 33 2=28
        33 3.5 29.5 50 0 0 36 2=31
        36 4 32 55 0 60 39 3=33
    """.trim().lines().map { it.trim().split(' ') }.associate { w -> w[0] to Size(w[1], w[2], w[3], w[4].toInt(), w[5].toInt(), w[6], w.drop(7).associate { it.substringBefore('=') to it.substringAfter('=') }) }
    private val shape = Regex("m? ?(\\d+)(?: ?[x*] ?(\\d+(?:\\.\\d+)?))?")
    private fun read(q: String) = shape.matchEntire(q.trim().lowercase())?.destructured

    /** "m12", or "m12x1.5" for a fine thread. Anything else is tried as an [Inch] thread, and null if it isn't in that table either. */
    fun tap(q: String): String? {
        val (d, typed) = read(q) ?: return Inch.tap(q); val s = all[d] ?: return Inch.tap(q)
        val p = if (typed.isEmpty()) s.pitch else BigDecimal(typed).let { if (it.signum() == 0) "0" else it.stripTrailingZeros().toPlainString() }
        return (if (p == s.pitch) s.drill else s.fine[p])?.let { "M$d x $p: $it mm drill" } ?: Inch.tap(q)
    }

    /** "m12": the spanner and the clearance hole. */
    fun bolt(q: String): String? {
        val (d, p) = read(q) ?: return Inch.bolt(q); val s = all[d]?.takeIf { p.isEmpty() } ?: return Inch.bolt(q)
        val other = listOfNotNull(if (s.din > 0) "older ${s.din} mm" else null, if (s.site > 0) "structural ${s.site} mm" else null)
        // AS 4100 lets the hole be 2 mm bigger than the bolt, or 3 mm over M24.
        val site = "${d.toInt() + if (d.toInt() > 24) 3 else 2}".takeIf { s.site > 0 && it != s.hole }
        return "M$d: ${s.spanner} mm spanner" + (if (other.isEmpty()) "" else " (${other.joinToString(", ")})") + ", ${s.hole} mm hole" + if (site == null) "" else " (structural $site mm)"
    }
}

/** UNC and UNF threads, #4 to 1 1/2 inch. Spanners and holes are in inches, and tapping drills in millimetres. */
object Inch {
    /** [site] is the spanner of a high-strength structural bolt, or "-". The numbered screws have no hexagon head, so no [spanner]. */
    private class Size(val coarse: Pair<String, String>, val fine: Pair<String, String>, val spanner: String?, val site: String, val hole: String)
    private val all = """
        #4 40 2.35 48 2.4
        #6 32 2.85 40 2.95
        #8 32 3.5 36 3.5
        #10 24 3.9 32 4.1
        1/4 20 5.1 28 5.5 7/16 - 9/32
        5/16 18 6.6 24 6.9 1/2 - 11/32
        3/8 16 8 24 8.5 9/16 - 13/32
        7/16 14 9.4 20 9.9 5/8 - 15/32
        1/2 13 10.8 20 11.5 3/4 7/8 9/16
        9/16 12 12.2 18 12.9 13/16 - 5/8
        5/8 11 13.5 18 14.5 15/16 1_1/16 11/16
        3/4 10 16.5 16 17.5 1_1/8 1_1/4 13/16
        7/8 9 19.5 14 20.4 1_5/16 1_7/16 15/16
        1 8 22.25 12 23.25 1_1/2 1_5/8 1_3/32
        1_1/8 7 25 12 26.5 1_11/16 1_13/16 1_7/32
        1_1/4 7 28 12 29.5 1_7/8 2 1_11/32
        1_3/8 6 30.75 12 32.75 2_1/16 2_3/16 1_1/2
        1_1/2 6 34 12 36 2_1/4 2_3/8 1_5/8
    """.trim().lines().map { l -> l.trim().split(' ').map { it.replace('_', ' ') } }.associate { w -> w[0] to Size(w[1] to w[2], w[3] to w[4], w.getOrNull(5), w.getOrElse(6) { "-" }, w.getOrElse(7) { "" }) }
    private val shape = Regex("(#|no\\.? ?)?(\\d+/\\d+|\\d+(?:[ -]\\d+/\\d+)?) ?(\"|inch|in)?(?: ?[x-] ?(\\d+))? ?(unc|unf)?")

    /** The size, and which of its threads were meant: both, unless the threads per inch or the series say. Null if there is no such thread. */
    private fun read(q: String): Pair<String, List<String>>? {
        val (no, d, inch, tpi, series) = shape.matchEntire(q.trim().lowercase())?.destructured ?: return null
        // A whole number says too little by itself: 10 could be M10.
        if (no.isEmpty() && inch.isEmpty() && tpi.isEmpty() && series.isEmpty() && '/' !in d) return null
        val name = d.replace('-', ' ').let { if (no.isNotEmpty() || inch.isEmpty() && "#$it" in all) "#$it" else it }
        val s = all[name] ?: return null
        val meant = listOf("UNC" to s.coarse, "UNF" to s.fine).filter { (k, t) -> (tpi.isEmpty() || tpi == t.first) && (series.isEmpty() || series == k.lowercase()) }
        return if (meant.isEmpty()) null else name to meant.map { (k, t) -> "$name-${t.first} $k: ${t.second} mm drill" }
    }

    /** "1/2 unc", "1/2-13" or "10-32". "1/2" gives both threads. */
    fun tap(q: String): String? = read(q)?.second?.joinToString(", ")

    /** "1/2": the spanner and the clearance hole, the same for both threads. */
    fun bolt(q: String): String? {
        val name = read(q)?.first ?: return null; val s = all[name]!!; val spanner = s.spanner ?: return null
        val mm = s.hole.split(' ', '/').map { it.toInt() }.let { n -> (if (n.size == 3) n[0] + n[1].toDouble() / n[2] else n[0].toDouble() / n[1]) * 25.4 }
        return "$name in: $spanner in spanner" + (if (s.site == "-") "" else " (structural ${s.site} in)") + ", ${s.hole} in hole (${BigDecimal(mm).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()} mm)"
    }
}
