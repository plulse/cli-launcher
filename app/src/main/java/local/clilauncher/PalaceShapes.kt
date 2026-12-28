package local.clilauncher

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// The objects that memories are tied to. Each is a list of convex parts, so a part can be drawn with its back
// left out and its front filled black. That hides the lines behind it. No Android in this file.

/** A flat side: its corners as x, y, z, which way it faces, and lines drawn on it. */
class Side3(val p: FloatArray, val nx: Float, val ny: Float, val nz: Float, val both: Boolean) { var on: FloatArray? = null }
/** [lines] are on the front of a part and only seen from there, six numbers each. [tone] is 1 for red and 2 for yellow. */
class Part(val sides: List<Side3>, val lines: FloatArray, val cx: Float, val cy: Float, val cz: Float) { var tone = 0 }

object Shapes {
    /** What can be chosen, in this order. */
    val names = listOf("anvil", "crate", "lantern", "clock", "book", "bell", "tree", "key", "stone", "chair", "frame", "rocket", "ufo")
    /** The ground floor of a building and its door, well above your eyes. The floors above are nearly as tall. */
    const val GROUND = 3.5f
    const val FLOOR = 3.2f
    const val ENTRY = 2.7f

    private val none = FloatArray(0)
    private fun l(vararg v: Double) = FloatArray(v.size) { v[it].toFloat() }

    fun part(faces: List<FloatArray>, lines: FloatArray = none, both: Boolean = false): Part {
        val all = if (faces.isEmpty()) lines else faces.fold(none) { a, b -> a + b }; val n = all.size / 3
        fun mean(p: FloatArray, i: Int) = (i until p.size step 3).sumOf { p[it].toDouble() }.toFloat() / (p.size / 3)
        val c = if (n == 0) none else FloatArray(3) { mean(all, it) }
        return Part(faces.map { p ->
            val a = FloatArray(3) { p[3 + it] - p[it] }; val b = FloatArray(3) { p[6 + it] - p[it] }
            var x = a[1] * b[2] - a[2] * b[1]; var y = a[2] * b[0] - a[0] * b[2]; var z = a[0] * b[1] - a[1] * b[0]
            if (x * (mean(p, 0) - c[0]) + y * (mean(p, 1) - c[1]) + z * (mean(p, 2) - c[2]) < 0) { x = -x; y = -y; z = -z }
            Side3(p, x, y, z, both)
        }, lines, c[0], c[1], c[2])
    }

    /** A box that may be narrower at the top: middle x and z, bottom y, height, then width and depth at each end. */
    fun box(x: Double, y: Double, z: Double, w: Double, h: Double, d: Double, w2: Double = w, d2: Double = d, x2: Double = x, lines: FloatArray = none): Part {
        fun ring(cx: Double, y: Double, a: Double, b: Double) = listOf(l(cx - a / 2, y, z - b / 2), l(cx + a / 2, y, z - b / 2), l(cx + a / 2, y, z + b / 2), l(cx - a / 2, y, z + b / 2))
        val a = ring(x, y, w, d); val b = ring(x2, y + h, w2, d2)
        return part(listOf(a.reduce { p, q -> p + q }, b.reduce { p, q -> p + q }) + (0..3).map { a[it] + a[(it + 1) % 4] + b[(it + 1) % 4] + b[it] }, lines)
    }

    /** A slice of something turned on a lathe. */
    fun turn(r1: Double, y1: Double, r2: Double, y2: Double, n: Int = 8): Part {
        fun ring(r: Double, y: Double) = List(n) { val a = (it + .5) / n * 2 * PI; l(r * cos(a), y, r * sin(a)) }
        val a = ring(r1, y1); val b = ring(r2, y2)
        val f = a.indices.map { val j = (it + 1) % n; if (r1 < .001) a[it] + b[j] + b[it] else if (r2 < .001) a[it] + a[j] + b[it] else a[it] + a[j] + b[j] + b[it] }.toMutableList()
        if (r1 > .001) f += a.reduce { p, q -> p + q }; if (r2 > .001) f += b.reduce { p, q -> p + q }
        return part(f)
    }
    private fun lathe(n: Int, vararg p: Pair<Double, Double>) = p.toList().zipWithNext { a, b -> turn(a.first, a.second, b.first, b.second, n) }
    private fun loop(n: Int, r: Double, x: Double, y: Double, z: Double) = (0 until n).fold(none) { o, i -> val a = i * 2 * PI / n; val b = (i + 1) * 2 * PI / n; o + l(x + r * cos(a), y + r * sin(a), z, x + r * cos(b), y + r * sin(b), z) }
    private fun plinth() = box(.0, .0, .0, .8, .55, .8)
    private fun many(from: IntRange, f: (Int) -> FloatArray) = from.fold(none) { o, i -> o + f(i) }

    private fun make(name: String): List<Part> = when (name) {
        "anvil" -> listOf(box(.0, .0, .0, .9, .2, .6, .6, .45), box(.0, .2, .0, .45, .35, .35), box(.0, .55, .0, 1.0, .32, .42, 1.1, .46), box(.8, .62, .0, .5, .25, .3, .8, .1, .9))
        "lantern" -> listOf(turn(.34, .0, .3, .12, 6), turn(.08, .12, .08, 1.1, 4), turn(.34, 1.1, .34, 1.2, 6), turn(.2, 1.2, .28, 1.75, 6), turn(.38, 1.75, .0, 2.05, 6))
        "clock" -> listOf(box(.0, .0, .0, .7, .3, .5), box(.0, .3, .0, .5, 1.1, .38, lines = l(.0, 1.3, .2, .0, .65, .2) + loop(8, .1, .0, .6, .2)), box(.0, 1.4, .0, .7, .65, .5, lines = loop(12, .25, .0, 1.72, .26)), box(.0, 2.05, .0, .8, .22, .5, .1, .4))
        "book" -> listOf(turn(.35, .0, .3, .1, 6), turn(.07, .1, .07, .95, 4), part(listOf(l(-.62, 1.2, -.3, .0, 1.08, -.3, .0, .85, .3, -.62, .97, .3), l(.62, 1.2, -.3, .0, 1.08, -.3, .0, .85, .3, .62, .97, .3)),
            many(0..7) { val k = .15 + it / 2 * .2; val y = 1.2 - .23 * k; val z = -.3 + .6 * k; val s = if (it % 2 == 0) -1 else 1; l(s * .54, y, z, s * .1, y - .09, z) }, true))
        "bell" -> listOf(box(-.55, .0, .0, .1, 1.7, .3), box(.55, .0, .0, .1, 1.7, .3), box(.0, 1.7, .0, 1.4, .12, .4), turn(.06, .5, .06, .62, 6), turn(.44, .62, .3, .8, 10), turn(.3, .8, .24, 1.25, 10), turn(.24, 1.25, .06, 1.45, 10), turn(.03, 1.45, .03, 1.7, 4))
        "tree" -> listOf(turn(.13, .0, .09, .8, 5), turn(.75, .7, .2, 1.35, 7), turn(.6, 1.2, .14, 1.8, 7), turn(.42, 1.65, .0, 2.4, 7))
        "key" -> listOf(plinth(), part(emptyList(), loop(12, .24, .0, 1.75, .0) + loop(12, .15, .0, 1.75, .0) + listOf(l(-.05, .75, -.05, 1.52), l(.05, .75, .05, 1.52), l(-.05, .75, .05, .75), l(.05, .78, .26, .78), l(.26, .78, .26, .9), l(.26, .9, .05, .9), l(.05, 1.0, .2, 1.0), l(.2, 1.0, .2, 1.1), l(.2, 1.1, .05, 1.1)).fold(none) { o, v -> o + floatArrayOf(v[0], v[1], 0f, v[2], v[3], 0f) }))
        "stone" -> listOf(box(.0, .0, .0, 1.1, .18, .7), box(.0, .18, .0, .85, 1.5, .34, .75, .3), box(.0, 1.68, .0, .75, .14, .3, .4, .2))
        "chair" -> listOf(-.27 to .27, .27 to .27, -.27 to -.27, .27 to -.27).map { box(it.first, .0, it.second, .08, .5, .08) } + box(.0, .5, .0, .68, .08, .68) + box(.0, .58, -.3, .68, .85, .07)
        "frame" -> listOf(box(-.4, .0, -.05, .06, .9, .06, .06, .06, -.3), box(.4, .0, -.05, .06, .9, .06, .06, .06, .3), box(.0, .85, .0, 1.2, .95, .08))
        "gate" -> listOf(box(-1.05, .0, .0, .3, 3.1, .3), box(1.05, .0, .0, .3, 3.1, .3), box(.0, 3.1, .0, 2.7, .36, .4))
        "lift" -> listOf(box(.0, .0, .0, 1.5, .1, 1.5), box(.0, .1, .0, 1.3, 2.4, 1.3, lines = l(.0, .1, .66, .0, 2.5, .66, -.35, 1.0, .66, -.2, 1.25, .66, -.2, 1.25, .66, -.05, 1.0, .66, .05, 1.25, .66, .2, 1.0, .66, .2, 1.0, .66, .35, 1.25, .66)), box(.0, 2.5, .0, 1.5, .12, 1.5))
        "page" -> listOf(box(.0, .0, .0, .7, .1, .5), box(.0, .1, .0, .08, .7, .08), box(.0, .8, .0, .85, 1.1, .06, lines = many(0..5) { l(-.3, 1.7 - it * .14, .04, if (it % 3 == 2) .05 else .3, 1.7 - it * .14, .04) }))
        "disc" -> listOf(box(.0, .0, .0, .8, .5, .5), box(.0, .5, .0, 1.1, 1.1, .12, lines = loop(16, .45, .0, 1.05, .07) + loop(8, .12, .0, 1.05, .07)))
        "reel" -> listOf(turn(.4, .0, .1, .7, 3), box(.0, .7, .0, .9, .55, .5, lines = l(-.2, .85, .26, .2, .97, .26, .2, .97, .26, -.2, 1.1, .26, -.2, 1.1, .26, -.2, .85, .26)), part(emptyList(), loop(10, .26, -.25, 1.53, .0) + loop(10, .26, .28, 1.53, .0)))
        "cabinet" -> listOf(box(.0, .0, .0, 1.1, 1.9, .7, lines = many(0..3) { l(-.55, it * .475, .36, .55, it * .475, .36, -.15, it * .475 + .28, .36, .15, it * .475 + .28, .36) }))
        "rocket" -> listOf(box(-.42, .0, .0, .1, .7, .05, .3, .05, -.28), box(.42, .0, .0, .1, .7, .05, .3, .05, .28)) + lathe(8, .18 to .12, .27 to .3, .3 to 1.1, .2 to 1.6, .0 to 2.05)
        "ufo" -> listOf(part(emptyList(), listOf(-.5 to .0, -.17 to .3, .17 to .3, .5 to .0).fold(none) { o, (x, z) -> o + l(x * .4, 1.1, z * .4, x * 1.3, .0, z * 1.3) })) + lathe(10, .25 to 1.08, .85 to 1.3, .3 to 1.48) + lathe(8, .3 to 1.48, .24 to 1.68, .0 to 1.78)
        // A crate, also for a shape that a newer version made up.
        else -> listOf(box(.0, .0, .0, 1.0, .9, 1.0, lines = l(-.5, .0, .5, .5, .9, .5, .5, .0, .5, -.5, .9, .5)), box(.1, .9, -.05, .6, .5, .6))
    }

    private val made = HashMap<String, List<Part>>()
    fun of(name: String) = made.getOrPut(name) { make(name) }

    /** The bench carries a crate for each open task, and [tones] says which are red or yellow. */
    fun bench(tones: List<Int>) = made.getOrPut("bench" + tones.take(24).joinToString("")) {
        listOf(box(-.8, .0, .0, .1, .85, .6), box(.8, .0, .0, .1, .85, .6), box(.0, .85, .0, 2.0, .1, .8)) + tones.take(24).mapIndexed { i, t ->
            val k = i % 8; val up = i / 8; box(-.69 + k % 4 * .46 + up * .05, .95 + up * .32, if (k < 4) .19 else -.19, .36, .3, .3).also { it.tone = t } }
    }

    /** A folder seen from the street: a floor for each folder in it, and a window for each room on that floor. */
    fun tower(t: Tower): List<Part> {
        val out = ArrayList<Part>(); val w = t.w.toDouble(); val d = t.d.toDouble(); fun y0(i: Int) = if (i == 0) .0 else GROUND + (i - 1) * FLOOR.toDouble()
        t.floors.forEachIndexed { i, rooms ->
            val b = box(.0, y0(i), .0, w, if (i == 0) GROUND.toDouble() else FLOOR.toDouble(), d); val n = min(rooms, 7)
            for (f in b.sides) {
                if (abs(f.ny) > .01) continue
                val front = f.nz > .01; val side = abs(f.nx) > .01; val m = if (front && i == 0) 0 else if (side) min(3, n) else n; val span = if (side) d else w
                fun at(k: Double, y: Double) = if (side) floatArrayOf(f.p[0], y.toFloat(), k.toFloat()) else floatArrayOf(k.toFloat(), y.toFloat(), f.p[2])
                var on = none
                fun pane(k: Double, y: Double, a: Double, h: Double) { val q = listOf(at(k - a, y), at(k + a, y), at(k + a, y + h), at(k - a, y + h)); for (j in 0..3) on = on + q[j] + q[(j + 1) % 4] }
                for (j in 0 until m) pane(((j + .5) / m - .5) * span * .92, y0(i) + if (i == 0) 1.1 else .95, min(.42, span / m * .32), if (i == 0) 1.2 else 1.3)
                if (front && i == 0) { pane(.0, .0, .8, ENTRY.toDouble()); if (t.shut) on = on + at(-.8, .0) + at(.8, ENTRY.toDouble()) + at(.8, .0) + at(-.8, ENTRY.toDouble()) }
                f.on = on
            }
            out += b
        }
        val top = y0(t.floors.size); out += box(.0, top, .0, w + .3, .16, d + .3)
        if (t.floors.size > 4) { out += box(w * .2, top + .16, .0, .9, .7, .9); out += part(emptyList(), l(-w * .25, top + .16, .0, -w * .25, top + 1.9, .0)) }
        return out
    }

    fun tall(parts: List<Part>) = parts.maxOf { p -> (p.sides.map { it.p } + listOf(p.lines)).maxOf { a -> (1 until a.size step 3).maxOfOrNull { a[it] } ?: 0f } }
}
