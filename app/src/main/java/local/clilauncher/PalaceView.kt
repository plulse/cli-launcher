package local.clilauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A picture, ready to be painted in perspective. [green] is true if it was made green before it was kept. */
class Pic(val b: Bitmap, val green: Boolean) { val sheet = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }

/** What the view asks of the screen it is on. */
interface PalaceHost {
    /** One for each open task: 0, or which of [TONES]. */
    val crates: List<Int>
    fun tone(t: Thing): Int
    fun roomTone(id: String): Int
    fun label(t: Thing, map: Boolean): String
    /** A picture by its name, or null while it is being read. */
    fun picture(src: String): Pic?
    /** A finger went down. True if that was all it was for, such as ending a stroll. */
    fun touched(): Boolean
    fun tapped(t: Thing)
    fun tappedWall(d: Way)
    fun tappedFloor(x: Float, z: Float)
    /** Tapped on the map: something, or the nearest room. */
    fun tappedMap(t: Thing?, r: Room?)
    fun through(t: Thing)
    fun steered(on: Boolean)
    fun movedPicture(d: Way)
    fun settled()
    /** Once for each picture drawn, for the words on top of it. */
    fun drawn()
}

/**
 * The palace, drawn as lines. Rooms and corridors are joined by doorways, and what is behind a doorway is drawn first, cut to
 * its outline, so that walls hide what they should. Nothing is drawn while nothing moves.
 */
@SuppressLint("ViewConstructor")
class PalaceView(c: Context, private val host: PalaceHost) : View(c) {
    private val dp = c.resources.displayMetrics.density
    var ex = 0f; var ey = Size.EYE; var ez = 0f; var yaw = 0f; var pitch = 0f
    lateinit var area: Area private set
    lateinit var plan: Plan3 private set
    /** The thing that is open. */
    var focus: Thing? = null
    /** The thing being moved. */
    var held: Thing? = null
    /** The wall whose picture can be dragged. */
    var wall: Way? = null
    /** A pretend hour, or null to follow the clock. */
    var hour: Float? = null
    var stroll = false
    private val still = !android.animation.ValueAnimator.areAnimatorsEnabled()
    var lines = 0; private set
    var ms = 0f; private set
    var pictures = 0; private set

    // ---- from the world to the screen

    var f = 400f; private set
    var cx = 0f; private set
    var cy = 0f; private set
    private var sy = 0f; private var cyw = 1f; private var sp = 0f; private var cp = 1f
    private var rise = 1f; private var haze = 13f
    private var tx = 0f; private var ty = 0f; private var tz = 0f

    fun aim() { sy = sin(yaw); cyw = cos(yaw); sp = sin(pitch); cp = cos(pitch) }
    /** Turns a direction to how it lies in front of the eye: right, up and forward. */
    private fun turn(dx: Float, dy: Float, dz: Float) { val u = dx * sy - dz * cyw; tx = dx * cyw + dz * sy; ty = dy * cp - u * sp; tz = u * cp + dy * sp }
    private fun to(px: Float, py: Float, pz: Float) = turn(px - ex, py * rise - ey, pz - ez)
    /** The same for a point, as an array. */
    fun ahead(px: Float, py: Float, pz: Float): FloatArray { to(px, py, pz); return floatArrayOf(tx, ty, tz) }
    fun onScreen(px: Float, py: Float, pz: Float): FloatArray? { to(px, py, pz); return if (tz < Size.NEAR) null else floatArrayOf(cx + f * tx / tz, cy - f * ty / tz, tz) }
    private fun fog(d: Float) = 1 / (1 + (d / haze).pow(1.7f))

    // ---- lines

    private class Strokes { var a = FloatArray(512); var n = 0
        fun add(x1: Float, y1: Float, x2: Float, y2: Float) { if (n + 4 > a.size) a = a.copyOf(a.size * 2); a[n++] = x1; a[n++] = y1; a[n++] = x2; a[n++] = y2 } }
    val shades = IntArray(10) { val t = (it + 1) / 10f; Color.rgb(0, (20 + 215 * t).roundToInt(), (6 + 64 * t).roundToInt()) }
    private val buckets = Array(10) { Strokes() }
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint().apply { color = Color.BLACK }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = c.hack; textAlign = Paint.Align.CENTER }
    private val dashes = DashPathEffect(floatArrayOf(3 * dp, 4 * dp), 0f)

    private fun shade(t: Int, b: Float) = TONES[t].let { Color.rgb((Color.red(it) * b).roundToInt(), (Color.green(it) * b).roundToInt(), (Color.blue(it) * b).roundToInt()) }

    /** Adds a line to a list, cut off where it passes the eye. */
    private fun seg(o: Strokes, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float): Float {
        to(x1, y1, z1); var ax = tx; var ay = ty; var az = tz; to(x2, y2, z2); var bx = tx; var by = ty; var bz = tz; val near = Size.NEAR
        if (az < near && bz < near) return -1f
        if (az < near) { val k = (near - az) / (bz - az); ax += (bx - ax) * k; ay += (by - ay) * k; az = near } else if (bz < near) { val k = (near - az) / (bz - az); bx = ax + (bx - ax) * k; by = ay + (by - ay) * k; bz = near }
        val px = cx + f * ax / az; val py = cy - f * ay / az; val qx = cx + f * bx / bz; val qy = cy - f * by / bz
        if (px < 0 && qx < 0 || px > width && qx > width || py < 0 && qy < 0 || py > height && qy > height) return -1f
        o.add(px, py, qx, qy); lines++; return (az + bz) / 2
    }
    private val one = Strokes()
    private fun line(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, bright: Float, far: Boolean = false) {
        one.n = 0; val d = seg(one, x1, y1, z1, x2, y2, z2); if (d < 0) return
        buckets[((if (far) bright else bright * fog(d)) * 10).roundToInt().minus(1).coerceIn(0, 9)].add(one.a[0], one.a[1], one.a[2], one.a[3])
    }
    private fun flush(g: Canvas) {
        pen.pathEffect = null
        for (i in 0..9) { val b = buckets[i]; if (b.n == 0) continue
            pen.color = shades[i]; if (i > 4) { pen.alpha = 41; pen.strokeWidth = 5 * dp; g.drawLines(b.a, 0, b.n, pen); pen.alpha = 255 }
            pen.strokeWidth = (if (i > 4) 1.5f else 1.1f) * dp; g.drawLines(b.a, 0, b.n, pen); b.n = 0 }
    }

    // ---- flat shapes

    private var cut = FloatArray(64); private var cuts = 0
    private var raw = FloatArray(96)
    /** Cuts a flat shape of [n] corners in [raw] at the eye, so that one reaching behind you still shows. The result is in [cut], on the screen. */
    private fun clip(n: Int) {
        cuts = 0; val near = Size.NEAR; if (cut.size < n * 4 + 8) cut = FloatArray(n * 4 + 8)
        fun put(px: Float, py: Float, pz: Float) { cut[cuts++] = cx + f * px / pz; cut[cuts++] = cy - f * py / pz }
        for (i in 0 until n) { val a = i * 3; val b = (i + 1) % n * 3; val az = raw[a + 2]; val bz = raw[b + 2]
            if (az >= near) put(raw[a], raw[a + 1], az)
            if (az >= near != bz >= near) { val k = (near - az) / (bz - az); put(raw[a] + (raw[b] - raw[a]) * k, raw[a + 1] + (raw[b + 1] - raw[a + 1]) * k, near) } }
    }
    private fun corner(i: Int, px: Float, py: Float, pz: Float) { if (raw.size < i * 3 + 3) raw = raw.copyOf(raw.size * 2); to(px, py, pz); raw[i * 3] = tx; raw[i * 3 + 1] = ty; raw[i * 3 + 2] = tz }
    private fun Path.shape() { rewind(); for (i in 0 until cuts step 2) if (i == 0) moveTo(cut[0], cut[1]) else lineTo(cut[i], cut[i + 1]); close() }
    private val poly = Path()

    private val image = Paint().apply { isAntiAlias = true }
    private val filters = arrayOfNulls<android.graphics.ColorFilter>(202)
    private val slant = Matrix(); private val nine = FloatArray(9)
    /** A part of a picture on a flat surface, whose top left corner is o, and which runs u to the right and down by [high]. */
    private fun pane(g: Canvas, b: Pic, sx: Float, sy: Float, sw: Float, sh: Float, ox: Float, oy: Float, oz: Float, ux: Float, uz: Float, high: Float, bright: Float, smooth: Boolean) {
        corner(0, ox, oy, oz); corner(1, ox + ux, oy, oz + uz); corner(2, ox + ux, oy - high, oz + uz); corner(3, ox, oy - high, oz); clip(4); if (cuts < 6) return
        // One matrix takes the whole picture to the screen, with its perspective. Only what is in front of the eye is painted.
        turn(ux / sw, 0f, uz / sw); val ax = tx; val ay = ty; val az = tz; turn(0f, -high * rise / sh, 0f); val bx = tx; val by = ty; val bz = tz
        to(ox, oy, oz); val px = tx - sx * ax - sy * bx; val py = ty - sx * ay - sy * by; val pz = tz - sx * az - sy * bz
        nine[0] = f * ax + cx * az; nine[1] = f * bx + cx * bz; nine[2] = f * px + cx * pz; nine[3] = -f * ay + cy * az; nine[4] = -f * by + cy * bz; nine[5] = -f * py + cy * pz; nine[6] = az; nine[7] = bz; nine[8] = pz
        slant.setValues(nine)
        b.sheet.setLocalMatrix(slant)
        val i = (bright * 100).roundToInt().coerceIn(0, 100); val k = if (b.green) i + 101 else i
        image.shader = b.sheet; image.isFilterBitmap = smooth; image.colorFilter = filters[k] ?: Background.filter(if (b.green) Background.COLOUR else Background.GREEN, i).also { filters[k] = it }
        poly.shape(); g.drawPath(poly, image)
    }

    /** Writing painted on a surface, in its perspective. It is cut in two where part of it is behind you. */
    private fun writing(g: Canvas, s: String, wx: Float, wy: Float, wz: Float, ux: Float, uz: Float, size: Float, colour: Int) {
        if (s.isEmpty()) return
        ink.textSize = 40f; val w = ink.measureText(s); val k = size / 40; val h = w / 2 * k
        val c = arrayOf(onScreen(wx - ux * h, wy, wz - uz * h), onScreen(wx + ux * h, wy, wz + uz * h), onScreen(wx + ux * h, wy + size, wz + uz * h), onScreen(wx - ux * h, wy + size, wz - uz * h))
        if (c.any { it == null || it[2] < .3f }) {
            if (s.length < 2) return
            val m = s.length / 2; val a = ink.measureText(s, 0, m) * k; val b = w * k - a
            writing(g, s.take(m), wx - ux * (h - a / 2), wy, wz - uz * (h - a / 2), ux, uz, size, colour); writing(g, s.drop(m), wx + ux * (h - b / 2), wy, wz + uz * (h - b / 2), ux, uz, size, colour); return
        }
        if (!slant.setPolyToPoly(floatArrayOf(0f, 0f, w, 0f, w, -40f, 0f, -40f), 0, FloatArray(8) { c[it / 2]!![it % 2] }, 0, 4)) return
        g.save(); g.concat(slant); ink.color = colour; ink.textAlign = Paint.Align.LEFT; g.drawText(s, 0f, 0f, ink); ink.textAlign = Paint.Align.CENTER; g.restore()
    }
    /** A name floating over something. */
    private fun tag(g: Canvas, s: String, wx: Float, wy: Float, wz: Float, colour: Int, least: Float = 13f) {
        val p = onScreen(wx, wy, wz) ?: return; if (p[0] < -20 * dp || p[0] > width + 20 * dp) return
        ink.textSize = (f * .16f / p[2]).coerceIn(least * dp, 18 * dp); val half = ink.measureText(s) / 2 + 6 * dp; val at = if (half * 2 > width) width / 2f else p[0].coerceIn(half, width - half)
        ink.style = Paint.Style.STROKE; ink.strokeWidth = 4 * dp; ink.color = Color.BLACK; g.drawText(s, at, p[1], ink); ink.style = Paint.Style.FILL; ink.color = colour; g.drawText(s, at, p[1], ink)
    }

    // ---- the sky over open rooms

    private class Star(val x: Float, val y: Float, val z: Float, val b: Float)
    private val sky = Dice("sky")
    private val stars = List(90) { val a = sky.next() * 6.283f; val e = .1f + sky.next().pow(1.5f) * 1.3f; Star(sin(a) * cos(e), sin(e), -cos(a) * cos(e), sky.next()) }
    private val hills = List(48) { if (it % 2 == 1) 3 + sky.next() * 11 else 1 + sky.next() * 4 }
    private fun sky(g: Canvas) {
        val r = 90f; fun far(a: Float, h: Float, b: Float, h2: Float, k: Float) = line(ex + sin(a) * r, h, ez - cos(a) * r, ex + sin(b) * r, h2, ez - cos(b) * r, k, true)
        val now = hour ?: LocalTime.now().let { it.hour + it.minute / 60f }; val day = now >= 6 && now < 18; val tau = (2 * PI).toFloat()
        for (i in hills.indices) { val a = i / 48f * tau; val b = (i + 1) / 48f * tau; far(a, 0f, b, 0f, .5f); far(a, hills[i], b, hills[(i + 1) % 48], .42f); if (i % 2 == 1) far(a, hills[i], a + .03f, 0f, .2f) }
        // The sun or moon crosses from east to west, by the clock.
        val t = if (day) (now - 6) / 12 else (now + 6) % 24 / 12; val a = (PI / 2 - PI * t).toFloat(); val h = 12 + 34 * sin(PI.toFloat() * t); val q = 9f
        for (i in 0 until 24) { val k = i / 24f * tau; val l = (i + 1) / 24f * tau; far(a + cos(k) * q / r, h + sin(k) * q, a + cos(l) * q / r, h + sin(l) * q, .85f) }
        if (day) for (i in 1 until 8) { val k = -1 + i / 4f; val w = sqrt(1 - k * k) * q / r; far(a - w, h + k * q, a + w, h + k * q, .6f) }
        else for (i in 0 until 12) { val k = (i / 12f * PI).toFloat(); val l = ((i + 1) / 12f * PI).toFloat(); far(a + sin(k) * q / r * .45f, h + cos(k) * q, a + sin(l) * q / r * .45f, h + cos(l) * q, .6f) }
        flush(g)
        if (!day) for (s in stars) onScreen(ex + s.x * 90, s.y * 90, ez + s.z * 90)?.let { p -> fill.color = shades[5 + floor(s.b * 4.99f).toInt()]; val w = (1.3f + s.b) * dp; g.drawRect(p[0], p[1], p[0] + w, p[1] + w, fill) }
        fill.color = Color.BLACK
    }

    // ---- rooms and things

    private class Hit(val t: Thing, val b: RectF)
    private val hits = ArrayList<Hit>()
    private var now = 0L

    fun lies(r: Room, d: Way): Place? = r.walls[d]?.let { p -> host.picture(p.src)?.b?.let { Place.of(p, it.width, it.height, d in r.doors) } }

    private fun paper(g: Canvas, s: Space): Boolean {
        val r = s.room ?: return false; var any = false
        for ((d, p) in r.walls) {
            val wx = r.x + d.dx * Size.HALF; val wz = r.z + d.dz * Size.HALF; if (-(ex - wx) * d.dx - (ez - wz) * d.dz < .05f) continue
            val b = host.picture(p.src) ?: continue; val at = Place.of(p, b.b.width, b.b.height, d in r.doors); any = true; val ux = -d.dz.toFloat(); val uz = d.dx.toFloat()
            // Further walls are darker.
            val light = max(.35f, fog(hypot(wx - ex, wz - ez) * .8f))
            pane(g, b, at.sx, at.sy, at.sw, at.sh, wx + ux * at.k1, at.y2, wz + uz * at.k1, ux * at.w, uz * at.w, at.h, p.b / 100f * light, true)
            if (p.whole) {
                fun side(k: Float, h: Float, k2: Float, h2: Float) = line(wx + ux * k, h, wz + uz * k, wx + ux * k2, h2, wz + uz * k2, .9f)
                side(at.k1, at.y1, at.k2, at.y1); side(at.k2, at.y1, at.k2, at.y2); side(at.k2, at.y2, at.k1, at.y2); side(at.k1, at.y2, at.k1, at.y1)
            }
        }
        return any
    }

    private fun drawLines(s: Space, map: Boolean) {
        val l = s.lines; val age = if (s.born == 0L) 1f else (now - s.born) / 900f
        if (age >= 1) { for (i in 0 until s.used step 8) if (!map || l[i + 7] == 0f) line(l[i], l[i + 1], l[i + 2], l[i + 3], l[i + 4], l[i + 5], l[i + 6]); return }
        // A room just dug pushes out from its doorway.
        val k = if (age <= 0) 0f else 1 - (1 - age).pow(3); fun a(v: Float, o: Float) = o + (v - o) * k
        for (i in 0 until s.used step 8) line(a(l[i], s.fromX), l[i + 1] * k, a(l[i + 2], s.fromZ), a(l[i + 3], s.fromX), l[i + 4] * k, a(l[i + 5], s.fromZ), l[i + 6])
    }

    private fun drawSpace(g: Canvas, s: Space, from: Space?, c: RectF, depth: Int) {
        if (s.open) sky(g)
        val hung = !s.open && s.room?.walls?.isNotEmpty() == true && paper(g, s); flush(g)
        for (d in s.doors) {
            val into = d.into ?: continue; if (into === from || depth > 6) continue
            val side = (ex - d.x) * d.nx + (ez - d.z) * d.nz; if (side < -.01f) continue
            if (side < .3f && abs((ex - d.x) * d.ux + (ez - d.z) * d.uz) < Size.DOOR) { drawSpace(g, into, s, c, depth + 1); continue }
            val w = Size.DOOR; corner(0, d.x - d.ux * w, 0f, d.z - d.uz * w); corner(1, d.x - d.ux * w, Size.LINTEL, d.z - d.uz * w); corner(2, d.x + d.ux * w, Size.LINTEL, d.z + d.uz * w); corner(3, d.x + d.ux * w, 0f, d.z + d.uz * w); clip(4)
            if (cuts < 6) continue
            val b = RectF(cut[0], cut[1], cut[0], cut[1]); for (i in 2 until cuts step 2) b.union(cut[i], cut[i + 1]); if (!b.intersect(c)) continue
            val hole = Path().apply { shape() }; g.save(); g.clipPath(hole); if (s.open || hung) g.drawColor(Color.BLACK)
            drawSpace(g, into, s, b, depth + 1); g.restore()
        }
        drawLines(s, false); flush(g)
        if (s.born == 0L || now - s.born > 900) for (t in s.signs) writing(g, t.words, t.x, t.y, t.z, t.ux, t.uz, t.size, host.roomTone(t.room).let { if (it == 0) SIGN else shade(it, .9f) })
        s.room?.let { r -> drawThings(g, r.id, c, depth, false) }
    }

    private fun drawThings(g: Canvas, room: String, c: RectF, depth: Int, map: Boolean) {
        for (t in area.things.filter { it.room == room }.sortedByDescending { hypot(it.x - ex, it.z - ez) }) {
            val d = hypot(t.x - ex, t.z - ez); if (!map && d > 75) continue
            val b = drawThing(g, t) ?: continue; if (b.intersect(c)) hits += Hit(t, b)
            if (map || depth < 1 && d < (if (t.solid) 45f else 7.5f) && !(t.solid && d < 11)) { val l = host.label(t, map); if (l.isNotEmpty()) tag(g, l, t.x, Shapes.tall(parts(t)) * t.k + .22f, t.z, if (t === focus) HI else host.tone(t).let { if (it == 0) SIGN else TONES[it] }) }
        }
    }

    private val towers = java.util.WeakHashMap<Tower, List<Part>>()
    private fun parts(t: Thing) = t.tower?.let { towers.getOrPut(it) { Shapes.tower(it) } } ?: if (t.shape == "bench") Shapes.bench(host.crates) else Shapes.of(t.shape)
    fun tall(t: Thing) = Shapes.tall(parts(t)) * t.k

    private val edges = Strokes(); private val marks = Strokes()
    private var solid = FloatArray(1024); private var solids = 0
    private var blacks = IntArray(1024) { Color.BLACK }
    private fun drawThing(g: Canvas, t: Thing): RectF? {
        val c = cos(t.r); val s = sin(t.r); val k = t.k * if (t.born == 0L) 1f else ((now - t.born) / 450f).coerceIn(.01f, 1f); val lift = if (t.held) .25f else 0f; val on = t === focus
        fun wx(a: Float, b: Float) = t.x + (a * c - b * s) * k
        fun wy(b: Float) = b * k + lift
        fun wz(a: Float, b: Float) = t.z + (a * s + b * c) * k
        val d = hypot(t.x - ex, t.z - ez); val bright = if (on) 1f else min(1f, .72f + .1f * t.s) * max(if (t.solid) .2f else .3f, fog(d)); val tone = host.tone(t)
        val plain = if (on) HI else shades[(bright * 9).roundToInt().coerceIn(0, 9)]; val front = -s * (ex - t.x) + c * (ez - t.z); var box: RectF? = null
        fun see(px: Float, py: Float) { box?.union(px, py) ?: run { box = RectF(px, py, px, py) } }
        for (p in parts(t).sortedByDescending { hypot(hypot(wx(it.cx, it.cz) - ex, wy(it.cy) - ey), wz(it.cx, it.cz) - ez) }) {
            edges.n = 0; marks.n = 0; solids = 0
            for (q in p.sides) {
                val v = q.p; val vx = wx(v[0], v[2]); val vy = wy(v[1]); val vz = wz(v[0], v[2])
                if (!q.both && (q.nx * c - q.nz * s) * (ex - vx) + q.ny * (ey - vy) + (q.nx * s + q.nz * c) * (ez - vz) <= 0) continue
                val n = v.size / 3; for (i in 0 until n) corner(i, wx(v[i * 3], v[i * 3 + 2]), wy(v[i * 3 + 1]), wz(v[i * 3], v[i * 3 + 2])); clip(n); if (cuts < 6) continue
                if (solids + cuts * 3 > solid.size) { solid = solid.copyOf(solid.size * 2); blacks = IntArray(solid.size) { Color.BLACK } }
                for (i in 0 until cuts step 2) { val j = (i + 2) % cuts; edges.add(cut[i], cut[i + 1], cut[j], cut[j + 1]); see(cut[i], cut[i + 1]); if (i in 2 until cuts - 2) { solid[solids++] = cut[0]; solid[solids++] = cut[1]; solid[solids++] = cut[i]; solid[solids++] = cut[i + 1]; solid[solids++] = cut[j]; solid[solids++] = cut[j + 1] } }
                lines += cuts / 2
                q.on?.let { l -> for (i in l.indices step 6) seg(marks, wx(l[i], l[i + 2]), wy(l[i + 1]), wz(l[i], l[i + 2]), wx(l[i + 3], l[i + 5]), wy(l[i + 4]), wz(l[i + 3], l[i + 5])) }
            }
            // Lines on the front of a part show only from the front.
            val l = p.lines; val from = edges.n; if (l.isNotEmpty() && (front > 0 || p.sides.isEmpty() || p.sides[0].both)) for (i in l.indices step 6) seg(edges, wx(l[i], l[i + 2]), wy(l[i + 1]), wz(l[i], l[i + 2]), wx(l[i + 3], l[i + 5]), wy(l[i + 4]), wz(l[i + 3], l[i + 5]))
            for (i in from until edges.n step 2) see(edges.a[i], edges.a[i + 1])
            // The sides of one part never cover each other, so they are filled in one go.
            if (solids > 0) g.drawVertices(Canvas.VertexMode.TRIANGLES, solids, solid, 0, null, 0, blacks, 0, null, 0, 0, fill)
            val own = if (p.tone != 0) p.tone else tone; pen.color = if (own == 0) plain else shade(own, if (on) 1f else max(.55f, bright)); pen.strokeWidth = (if (on) 1.9f else 1.4f) * dp; pen.pathEffect = if (t.s < 1) dashes else null
            if (edges.n > 0) g.drawLines(edges.a, 0, edges.n, pen); if (marks.n > 0) { pen.strokeWidth = dp; g.drawLines(marks.a, 0, marks.n, pen) }
        }
        pen.pathEffect = null
        if (t.shape == "stone" && t.mark.isNotEmpty() && front > 0) writing(g, t.mark, wx(0f, .19f), wy(.68f), wz(0f, .19f), c, s, .62f * k / max(1f, t.mark.length * .85f), HI)
        t.tower?.let { w -> if (front > w.d / 2) writing(g, t.sign, wx(0f, w.d / 2 + .02f), wy(Shapes.ENTRY + .22f), wz(0f, w.d / 2 + .02f), c, s, min(.5f, w.w * .92f / max(1, t.sign.length) / .62f), HI) }
            ?: if (t.sign.isNotEmpty() && front > .15f) writing(g, t.sign, wx(0f, .21f), wy(3.19f), wz(0f, .21f), c, s, min(.3f, 2.4f * .92f / t.sign.length / .62f), HI) else Unit
        if (t.shape == "frame" && front > 0 && t.img.isNotEmpty()) host.picture(t.img)?.let { b ->
            pane(g, b, 0f, 0f, b.b.width.toFloat(), b.b.height.toFloat(), wx(-.55f, .05f), wy(1.75f), wz(-.55f, .05f), c * 1.1f * k, s * 1.1f * k, .85f * k, if (on) 1f else max(.5f, bright), false) }
        return box
    }

    // ---- one picture

    private val whole = RectF()
    var fall: Fall? = null

    override fun onDraw(g: Canvas) {
        if (!::plan.isInitialized) return
        val t0 = System.nanoTime(); lines = 0; hits.clear(); aim(); haze = if (map) max(13f, ey * 1.5f) else 13f; whole.set(0f, 0f, width.toFloat(), height.toFloat()); g.drawColor(Color.BLACK)
        if (map) {
            for (s in plan.spaces) drawLines(s, true); flush(g)
            for (s in plan.spaces) s.room?.let { drawThings(g, it.id, whole, 0, true) }
            if (!area.street) for (s in plan.spaces) s.room?.let { r -> if (!r.landing) tag(g, r.name, r.x, 0f, r.z + Size.HALF + 1.6f, host.roomTone(r.id).let { if (it == 0) HI else TONES[it] }, 14f) }
            me?.let { tag(g, "@", it.x, 1f, it.z, WARN, 18f) }
        } else plan.at(ex, ez, .4f)?.let { drawSpace(g, it, null, whole, 0) }
        val a = trip?.alpha ?: fall?.world ?: 1f; if (a < 1) g.drawColor(Color.argb(((1 - a) * 255).roundToInt().coerceIn(0, 255), 0, 0, 0))
        fall?.draw(g, this)
        ms = ms * .9f + (System.nanoTime() - t0) / 1e6f * .1f; pictures++
        host.drawn()
    }

    // ---- moving. It only runs while something moves.

    private class Walk(val pts: ArrayDeque<Pair<Float, Float>>, val end: () -> Unit) { var stuck = 0f }
    private var walk: Walk? = null
    val walking get() = walk != null
    var wantYaw: Float? = null; var wantPitch: Float? = null
    private var stickX = 0f; private var stickY = 0f
    private var last = 0L; private var until = 0L; private var running = false
    private val clock = Choreographer.FrameCallback { running = false; if (isAttachedToWindow && frame(SystemClock.uptimeMillis())) wake() else if (!wakeAgain) host.settled() else { wakeAgain = false; wake() } }
    private var wakeAgain = false

    /** Draws again, and keeps going while anything moves. */
    fun wake() { if (!running) { running = true; if (last == 0L || SystemClock.uptimeMillis() - last > 100) last = SystemClock.uptimeMillis(); Choreographer.getInstance().postFrameCallback(clock) } }
    fun busy(ms: Long) { until = max(until, SystemClock.uptimeMillis() + ms); wake() }
    fun rest() { stickX = 0f; stickY = 0f; walk = null; wantYaw = null; wantPitch = null }
    fun steer(sx: Float, sy: Float) { stickX = sx; stickY = sy; wake() }

    fun show(a: Area, at: Spot? = null) {
        val old = if (::plan.isInitialized && ::area.isInitialized && area === a) plan else null; area = a; plan = Plan3(a, old)
        at?.let { place(it) }; wake()
    }
    fun place(p: Spot) { ex = p.x; ez = p.z; yaw = p.yaw; pitch = 0f; ey = Size.EYE }
    fun start(pts: List<Pair<Float, Float>>, end: () -> Unit) { walk = Walk(ArrayDeque(pts), end); wantYaw = null; wantPitch = null; wake() }
    fun stop() { walk = null }

    /** Works out where everything is [now], and gives back whether anything still moves. */
    private fun frame(now: Long): Boolean {
        val dt = min(.05f, (now - last) / 1000f).coerceAtLeast(0f); last = now; this.now = now; var on = now < until; invalidate()
        fall?.let { if (it.over(now)) { fall = null; it.end() } else return true }
        if (abs(cyWant - cy) > .5f) { cy += (cyWant - cy) * min(1f, dt * 12); on = true } else cy = cyWant
        val t = trip; val w = fly
        if (t != null) { on = true; tripFrame(t, now) } else if (w != null) {
            val k = ease((now - w.t) / if (still) 1f else 850f)
            fun mix(a: Float, b: Float) = a + (b - a) * k
            ex = mix(w.a[0], w.b[0]); ey = mix(w.a[1], w.b[1]); ez = mix(w.a[2], w.b[2]); yaw = mix(w.a[3], w.b[3]); pitch = mix(w.a[4], w.b[4]); on = true
            if (k >= 1) { fly = null; if (w.up) hub = w.hub else { map = false; me = null; w.end() } }
        } else if (!map) {
            if (stickX != 0f || stickY != 0f) { walk = null; wantYaw = null; val go = -stickY; yaw += stickX * 2 * dt; move(sin(yaw) * go * 3.6f * dt, -cos(yaw) * go * 3.6f * dt); if (go != 0f) pitch *= 1 - min(1f, dt * 4); on = true; pass(go) }
            walk?.let { q -> on = true; val (px, pz) = q.pts.first(); val dx = px - ex; val dz = pz - ez; val d = hypot(dx, dz); val end = q.pts.size == 1
                if (d < (if (end) .12f else .35f) || q.stuck > .5f) { q.pts.removeFirst(); q.stuck = 0f; if (q.pts.isEmpty()) { walk = null; q.end() } }
                else {
                    val dy = Plan3.near(atan2(dx, -dz) - yaw); val slow = max(.12f, 1 - abs(dy) / 1.9f); if (d > .5f) yaw += dy * min(1f, dt * if (stroll) 1.4f else 5.5f); pitch *= 1 - min(1f, dt * 3)
                    val v = min(d, (if (stroll) 1.3f else if (still) 9f else if (area.street) 7f else 4.6f) * slow * (if (end) min(1f, .25f + d / 1.4f) else 1f) * dt); val ox = ex; val oz = ez; move(dx / d * v, dz / d * v)
                    if (hypot(ex - ox, ez - oz) < v * .25f) q.stuck += dt
                } }
            wantYaw?.let { val dy = Plan3.near(it - yaw); yaw += dy * min(1f, dt * 7); on = true; if (abs(dy) < .004f) wantYaw = null }
            wantPitch?.let { val dp = it - pitch; pitch += dp * min(1f, dt * 7); on = true; if (abs(dp) < .004f) wantPitch = null }
        }
        return on || trip != null || fly != null || walk != null
    }
    private fun move(dx: Float, dz: Float) { val (a, b) = plan.step(ex, ez, dx, dz); ex = a; ez = b }

    /** Walking into a gate or a building's door goes through it. */
    private var armed = true
    fun disarm() { armed = false }
    private fun pass(go: Float) {
        if (trip != null) return
        fun at(t: Thing) = t.door ?: (t.x to t.z)
        val o = area.things.filter { it.kind == "gate" || it.door != null }.minByOrNull { hypot(at(it).first - ex, at(it).second - ez) } ?: return; val (px, pz) = at(o); val d = hypot(px - ex, pz - ez)
        if (d > 1.5f) armed = true
        val facing = sin(yaw) * (px - ex) - cos(yaw) * (pz - ez); if (armed && d < (if (o.door != null) .75f else .55f) && if (go > 0) facing > -.3f else facing < .3f) { armed = false; host.through(o) }
    }

    // ---- from one area to another

    private class Trip(val to: Area, val at: Spot, val lift: Int, var t: Long, val end: () -> Unit) { var out = true; var alpha = 1f }
    private var trip: Trip? = null
    val travelling get() = trip != null
    /** Fades out of here and into [to]. With [lift], 1 or -1, the floors slide past. Otherwise the new area stands up out of its floor. */
    fun travel(to: Area, at: Spot, lift: Int = 0, end: () -> Unit) { if (trip != null) return; rest(); focus = null; armed = false; trip = Trip(to, at, lift, SystemClock.uptimeMillis(), end); wake() }
    private fun tripFrame(t: Trip, now: Long) {
        val k = if (still) 1f else min(1f, (now - t.t) / if (t.out) 380f else 750f)
        if (t.out) {
            t.alpha = 1 - ease(k); ey = Size.EYE + t.lift * 2.4f * ease(k); if (t.lift == 0) move(sin(yaw) * .012f, -cos(yaw) * .012f); if (k < 1) return
            show(t.to, t.at); t.out = false; t.t = now; t.alpha = 0f; if (t.lift == 0) rise = .02f else ey = Size.EYE - t.lift * 2.4f; return
        }
        t.alpha = ease(k * 2); if (t.lift != 0) ey = Size.EYE - t.lift * 2.4f * (1 - ease(k)) else rise = max(.02f, ease(k))
        if (k >= 1) { rise = 1f; ey = Size.EYE; trip = null; t.end() }
    }

    // ---- from above

    private class Fly(val a: FloatArray, val b: FloatArray, val t: Long, val up: Boolean, val hub: FloatArray?, val end: () -> Unit)
    private var fly: Fly? = null; private var hub: FloatArray? = null
    var map = false; private set
    /** Where you stand while you look from above. */
    var me: Spot? = null; private set
    val here get() = me ?: Spot(ex, ez, yaw)
    fun openMap() {
        me = Spot(ex, ez, yaw); rest(); focus = null; val l = plan.spaces; val h = Size.HALF; val x1 = l.minOf { it.x1 } + h; val x2 = l.maxOf { it.x2 } - h; val z1 = l.minOf { it.z1 } + h; val z2 = l.maxOf { it.z2 } - h; val mx = (x1 + x2) / 2; val mz = (z1 + z2) / 2
        val need = max((x2 - mx + h + 3) * f / (width / 2f), (z2 - mz + h + 4) * f / max(80 * dp, cy - 30 * dp)).coerceAtLeast(14f); val turn = ((yaw / (2 * PI)).roundToInt() * 2 * PI).toFloat()
        fly = Fly(floatArrayOf(ex, ey, ez, yaw, pitch), floatArrayOf(mx, need * .95f, mz + need * .5f, turn, -1.09f), SystemClock.uptimeMillis(), true, floatArrayOf(mx, mz, need)) {}; map = true; wake()
    }
    fun closeMap(end: () -> Unit) { val m = me ?: return end(); fly = Fly(floatArrayOf(ex, ey, ez, yaw, pitch), floatArrayOf(m.x, Size.EYE, m.z, yaw + Plan3.near(m.yaw - yaw), 0f), SystemClock.uptimeMillis(), false, null, end); hub = null; wake() }
    /** Straight back to your feet. */
    fun land() { me?.let { place(it) }; me = null; map = false; fly = null; hub = null }

    // ---- touch

    /** Where the panel over the lower part starts. What you look at is in the middle of what is left. */
    fun above(top: Int, now: Boolean = false) { cyWant = max(top.toFloat(), height * .45f) / 2; if (now || cy == 0f) cy = cyWant; wake() }
    private var cyWant = 0f
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { f = if (w < h) max(w * .82f, h * .42f) else max(w * .5f, h * .62f); cx = w / 2f; if (cyWant == 0f) { cyWant = h / 4f; cy = cyWant }; if (map) { land(); host.steered(false) }; wake() }

    private class Grip(val s: Space, val d: Way, val dk: Float, val dy: Float, val w: Float, val h: Float)
    private var px = 0f; private var py = 0f; private var far = 0f; private var down = false; private var grip: Grip? = null

    /** Where a point on the screen meets a wall of a room: which wall, how far along it and how high. */
    private fun wallAt(s: Space, sx: Float, sy2: Float): Triple<Way, Float, Float>? {
        aim(); val a = (sx - cx) / f; val b = (cy - sy2) / f; val up = cp * b + sp; val fw = cp - sp * b; val dx = a * cyw + fw * sy; val dz = a * sy - fw * cyw; var least = Float.MAX_VALUE; var best: Triple<Way, Float, Float>? = null
        for (d in Way.entries) { val v = dx * d.dx + dz * d.dz; if (v <= .001f) continue; val t = (Size.HALF - (ex - s.x) * d.dx - (ez - s.z) * d.dz) / v; if (t > 0 && t < least) { least = t; best = Triple(d, -(ex - s.x + dx * t) * d.dz + (ez - s.z + dz * t) * d.dx, ey + up * t) } }
        return best
    }
    /** The wall picture under a point on the screen, in the room you are in. */
    private fun pictureAt(sx: Float, sy: Float): Pair<Triple<Way, Float, Float>, Place>? {
        val s = plan.at(ex, ez)?.takeIf { it.room != null && !it.open } ?: return null; val w = wallAt(s, sx, sy) ?: return null; val p = lies(s.room!!, w.first) ?: return null
        return if (w.second !in p.k1..p.k2 || w.third !in p.y1..p.y2 || w.first in s.room.doors && abs(w.second) < Size.DOOR && w.third < Size.LINTEL) null else w to p
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val slop = 9 * dp
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down = !host.touched() && trip == null && fall == null; if (!down) return true
                px = e.x; py = e.y; far = 0f; grip = null; val d = wall
                if (d != null && !map && plan.at(ex, ez)?.room?.walls?.get(d)?.whole == true) pictureAt(px, py)?.let { (w, p) -> if (w.first == d) grip = Grip(plan.at(ex, ez)!!, d, p.mid - w.second, p.high - w.third, p.w, p.h) }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!down) return true
                val dx = e.x - px; val dy = e.y - py; far += hypot(dx, dy); px = e.x; py = e.y; if (far < slop || fly != null) return true
                val q = grip; val h = hub
                if (q != null) { val w = wallAt(q.s, px, py); if (w?.first == q.d) { val r = q.s.room!!; val (k, up) = Place.settle(w.second + q.dk, w.third + q.dy, q.w, q.h, q.d in r.doors); r.walls[q.d] = r.walls.getValue(q.d).copy(x = k, y = up); wantYaw = null; wantPitch = null } }
                else if (map) { if (h != null) { yaw -= dx / dp * .006f; ex = h[0] - sin(yaw) * h[2] * .5f; ez = h[1] + cos(yaw) * h[2] * .5f } }
                else { walk = null; wantYaw = null; wantPitch = null; yaw -= dx / f * 1.15f; pitch = (pitch + dy / f * 1.1f).coerceIn(-.9f, .9f) }
                wake()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!down) return true
                down = false; val q = grip; grip = null; val tap = far < slop && e.actionMasked == MotionEvent.ACTION_UP
                if (q != null) { if (!tap) host.movedPicture(q.d) } else if (tap && fly == null && trip == null) tapAt(px, py)
            }
        }
        return true
    }

    private fun tapAt(sx: Float, sy: Float) {
        val near = 10 * dp; val h = hits.lastOrNull { sx > it.b.left - near && sx < it.b.right + near && sy > it.b.top - near && sy < it.b.bottom + near }
        if (map) { val r = area.rooms.filter { !area.street }.mapNotNull { r -> onScreen(r.x, 0f, r.z)?.let { r to hypot(it[0] - sx, it[1] - sy) } }.minByOrNull { it.second }; host.tappedMap(h?.t, r?.takeIf { it.second < 160 * dp }?.first); return }
        if (h != null && held == null) { host.tapped(h.t); return }
        if (held == null) pictureAt(sx, sy)?.let { host.tappedWall(it.first.first); return }
        // Along the floor until something is in the way.
        aim(); val a = (sx - cx) / f; val b = (cy - sy) / f; val up = cp * b + sp; val fw = cp - sp * b; val dx = a * cyw + fw * this.sy; val dz = a * this.sy - fw * cyw; val l = hypot(dx, dz)
        val reach = if (up < -.01f) min(40f, Size.EYE / -up * l) else 40f; var d = 0f; while (d < reach && plan.free(ex + dx / l * (d + .1f), ez + dz / l * (d + .1f))) d += .1f
        if (d > .3f || held != null) host.tappedFloor(ex + dx / l * d, ez + dz / l * d)
    }
    /** What is nearest to the middle of the picture. */
    fun inFront() = hits.filter { hypot(it.t.x - ex, it.t.z - ez) < 6 }.minByOrNull { abs(it.b.centerX() - cx) }?.t

    companion object {
        private const val SIGN = 0xFF00C03A.toInt()
        fun ease(t: Float) = if (t < 0) 0f else if (t > 1) 1f else t * t * (3 - 2 * t)
    }
}

/** The joystick: up and down to walk, left and right to turn. */
@SuppressLint("ViewConstructor")
class Stick(c: Context, private val moved: (Float, Float) -> Unit, private val held: (Boolean) -> Boolean) : View(c) {
    private val dp = c.resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var kx = 0f; private var ky = 0f; private var on = false
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(g: Canvas) {
        val m = width / 2f; val r = m - dp; fill.color = 0xAA000000.toInt(); g.drawCircle(m, m, r, fill)
        pen.color = DARK; g.drawLine(m, 12 * dp, m, height - 12 * dp, pen); g.drawLine(12 * dp, m, width - 12 * dp, m, pen); pen.color = DIM; g.drawCircle(m, m, r, pen)
        val k = 19 * dp; fill.color = if (on) DARK else Color.BLACK; g.drawCircle(m + kx, m + ky, k, fill); pen.color = if (on) HI else FG; pen.strokeWidth = 1.5f * dp; g.drawCircle(m + kx, m + ky, k, pen); pen.strokeWidth = dp
    }
    /** Samsung's swipe from the edge would otherwise take a thumb that starts here. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { systemGestureExclusionRects = listOf(Rect(0, 0, width, height)) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { on = held(true); if (on) put(e) }
            MotionEvent.ACTION_MOVE -> if (on) put(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (on) { on = false; kx = 0f; ky = 0f; moved(0f, 0f); held(false); invalidate() }
        }
        return true
    }
    private fun put(e: MotionEvent) {
        val x = e.x - width / 2f; val y = e.y - height / 2f; val m = 34 * dp; val l = hypot(x, y).coerceAtLeast(1f); val k = min(1f, l / m); kx = x / l * k * m; ky = y / l * k * m
        // A thumb that only rests on it does nothing.
        fun quiet(v: Float) = if (v < 0) -max(0f, -v - .16f) / .84f else max(0f, v - .16f) / .84f
        moved(quiet(kx / m) * .8f, quiet(ky / m)); invalidate()
    }
}
