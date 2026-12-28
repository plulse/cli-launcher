package local.clilauncher

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Where every letter and box of a screen is, so that they can fall off it. */
class Letters(val chars: List<Char3>, val boxes: List<FloatArray>) {
    class Char3(val c: String, val x: Float, val y: Float, val size: Float, val bold: Boolean, val colour: Int)

    companion object {
        private const val MOST = 1200
        /** It is only handed over in memory, and forgotten once you are back. */
        var last: Letters? = null

        fun of(a: Activity): Letters {
            val chars = ArrayList<Char3>(); val boxes = ArrayList<FloatArray>(); val p = IntArray(2); val seen = android.graphics.Rect(); val bold = a.hackBold
            fun box(x1: Float, y1: Float, x2: Float, y2: Float, from: Float = x1, to: Float = x1) {
                if (from > x1) { boxes += floatArrayOf(x1, y1, from, y1); boxes += floatArrayOf(to, y1, x2, y1) } else boxes += floatArrayOf(x1, y1, x2, y1)
                boxes += floatArrayOf(x2, y1, x2, y2); boxes += floatArrayOf(x2, y2, x1, y2); boxes += floatArrayOf(x1, y2, x1, y1)
            }
            fun write(s: CharSequence, x: Float, y: Float, paint: Paint, colour: Int, clip: android.graphics.Rect) {
                var at = x; var i = 0; val t = s.toString()
                while (i < t.length) {
                    val n = Character.charCount(t.codePointAt(i)); val c = t.substring(i, i + n); val w = paint.measureText(c); i += n
                    if (c.isNotBlank() && chars.size < MOST && clip.contains((at + w / 2).toInt(), (y - paint.textSize * .3f).toInt())) chars += Char3(c, at + w / 2, y - paint.textSize * .35f, paint.textSize, paint.typeface == bold, colour)
                    at += w
                }
            }
            fun look(v: View) {
                if (!v.isShown || v.alpha == 0f || !v.getGlobalVisibleRect(seen)) return
                v.getLocationInWindow(p); val x = p[0].toFloat(); val y = p[1].toFloat(); val clip = android.graphics.Rect(seen)
                if (v is Panel) {
                    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = a.hack; textSize = 14 * a.resources.displayMetrics.scaledDensity }; val from = x + a.dp(10); val to = x + a.dp(22) + ink.measureText(v.title)
                    if (clip.height() == v.height) box(x, y + ink.textSize * .6f, x + v.width, y + v.height, from, to); write(v.title, x + a.dp(16), y + ink.textSize * .95f, ink, DIM, clip)
                }
                if (v is Bar) { var k = y; while (k < y + v.height) { boxes += floatArrayOf(x, k, x + v.width, k); k += a.dp(2) } }
                if (v is TextView) {
                    if (v.background is LayerDrawable) box(x, y, x + v.width, y + v.height)
                    val l = v.layout; val hint = v.text.isEmpty() && v is EditText
                    if (hint) write(v.hint ?: "", x + v.totalPaddingLeft, y + v.baseline, v.paint, v.currentHintTextColor, clip)
                    else if (l != null) for (i in 0 until l.lineCount) write(l.text.subSequence(l.getLineStart(i), l.getLineEnd(i)), x + v.totalPaddingLeft + l.getLineLeft(i) - v.scrollX, y + v.totalPaddingTop + l.getLineBaseline(i) - v.scrollY, v.paint, v.currentTextColor, clip)
                }
                if (v is ViewGroup) for (i in 0 until v.childCount) look(v.getChildAt(i))
            }
            look(a.window.decorView); return Letters(chars, boxes)
        }
    }
}

/** The way in: the letters of the home screen fall onto the floor of the palace, and then they and its boxes become the room. [back] runs it the other way. */
class Fall(private val v: PalaceView, l: Letters, private val back: Boolean, private val t0: Long = SystemClock.uptimeMillis(), val end: () -> Unit) {
    private class Letter(val c: Letters.Char3, val p: FloatArray, val w: Float, val wait: Float, val land: FloatArray, val drop: Float, val spin: Float, val late: Float, val to: FloatArray)
    private class Edge(val a: FloatArray, val b: FloatArray, val ta: FloatArray, val tb: FloatArray, val late: Float)
    private val d: Float; private val letters: List<Letter>; private val edges: List<Edge>
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 32f }
    private val hack = v.context.hack; private val hackBold = v.context.hackBold; private val m = Matrix(); private var skip = false

    init {
        v.pitch = 0f; v.aim(); val dice = Dice("fall"); val f = v.f; val h = v.height.toFloat()
        // Close enough to the eye that the lowest letter starts above the floor.
        d = max(.5f, .97f * Size.EYE * f / max(60f, h - v.cy)); fun at(x: Float, y: Float) = floatArrayOf((x - v.cx) * d / f, (v.cy - y) * d / f, d)
        val s = v.plan.at(v.ex, v.ez, .4f); val all = ArrayList<Triple<FloatArray, FloatArray, Float>>()
        if (s != null) for (i in 0 until s.used step 8) { val a = v.ahead(s.lines[i], s.lines[i + 1], s.lines[i + 2]); val b = v.ahead(s.lines[i + 3], s.lines[i + 4], s.lines[i + 5]); if (a[2] > .8f && b[2] > .8f && (seen(a) || seen(b))) all += Triple(a, b, s.lines[i + 6]) }
        val main = all.filter { it.third >= .75f }; val pool = if (main.size > 12) main else all; val low = l.chars.maxOfOrNull { it.y } ?: 0f; val lastX = l.chars.lastOrNull()?.x ?: 0f
        letters = l.chars.map { c ->
            val p = at(c.x, c.y); val wait = .12f + min(.6f, hypot(c.x - lastX, low - c.y) / h * .75f) + dice.next() * .12f; val z = 1.8f + dice.next().pow(1.3f) * 6
            val land = floatArrayOf(p[0] / d * z * .75f + (dice.next() - .5f) * 1.5f, -Size.EYE + .06f, z); val drop = .34f + .3f * sqrt(max(.02f, (p[1] + Size.EYE) / 2)); val spin = (dice.next() - .5f) * 7; val late = dice.next() * .35f
            val e = if (pool.isEmpty()) null else pool[(dice.next() * pool.size).toInt().coerceAtMost(pool.size - 1)]; val k = dice.next()
            Letter(c, p, c.size * d / f, wait, land, drop, spin, late, if (e == null) land else mix(e.first, e.second, k))
        }
        edges = l.boxes.mapIndexed { i, q -> val a = at(q[0], q[1]); val b = at(q[2], q[3]); val e = if (pool.isEmpty()) null else pool[i * 7 % pool.size]; Edge(a, b, e?.first ?: a, e?.second ?: b, dice.next() * .5f) }
    }
    private fun seen(p: FloatArray): Boolean { val x = v.cx + v.f * p[0] / p[2]; val y = v.cy - v.f * p[1] / p[2]; return x > 0 && x < v.width && y > 0 && y < v.height }
    private fun mix(a: FloatArray, b: FloatArray, k: Float) = FloatArray(3) { a[it] + (b[it] - a[it]) * k }

    private var t = if (back) LONG else 0f
    /** A touch goes straight to the end. */
    fun skip() { skip = true }
    fun over(now: Long): Boolean { val e = (now - t0) / 1000f; t = if (back) LONG - e * 1.7f else e; return skip || if (back) t <= 0 else t >= LONG }
    /** How much of the room can be seen. */
    val world get() = PalaceView.ease((t - 1.7f) / 1.4f)

    fun draw(g: Canvas, v: PalaceView) {
        val f = v.f; val dp = v.resources.displayMetrics.density; val ease = PalaceView::ease
        for (s in edges) {
            val k = ease((t - .55f - s.late) / 1.5f); val sag = sin(min(1f, k) * PI.toFloat()) * -.35f; val a = mix(s.a, s.ta, k); val b = mix(s.b, s.tb, k); a[1] = max(-Size.EYE, a[1] + sag); b[1] = max(-Size.EYE, b[1] + sag * .6f)
            pen.color = if (k > .02f) v.shades[(3 + 6 * min(1f, k * 1.5f)).roundToInt()] else DARK; pen.alpha = ((1 - ease((t - 2.7f) / .6f)) * 255).toInt(); pen.strokeWidth = (if (k > .02f) 1.5f else 1f) * dp
            g.drawLine(v.cx + f * a[0] / a[2], v.cy - f * a[1] / a[2], v.cx + f * b[0] / b[2], v.cy - f * b[1] / b[2], pen)
        }
        for (l in letters) {
            val u = t - l.wait; val k = u / l.drop; var p: FloatArray; var turn = 0f; val c = l.c
            if (k <= 0) { p = l.p; if (u > -.12f) turn = sin(t * 60 + c.x) * .06f }
            else if (k < 1) { p = floatArrayOf(l.p[0] + (l.land[0] - l.p[0]) * k * .6f, l.p[1] + (l.land[1] - l.p[1]) * k * k, l.p[2] + (l.land[2] - l.p[2]) * k * .6f); turn = l.spin * k }
            else { val w = min(1f, (k - 1) / 1.1f); val q = .6f + .4f * (1 - (1 - w) * (1 - w)); p = floatArrayOf(l.p[0] + (l.land[0] - l.p[0]) * q, l.land[1] + 1.6f * w * (1 - w), l.p[2] + (l.land[2] - l.p[2]) * q); turn = l.spin * (1 + w * .3f) }
            val r = ease((t - 1.75f - l.late) / .8f); if (r > 0) { p = mix(p, l.to, r); p[1] += sin(r * PI.toFloat()) * .3f; turn *= 1 - r }
            val seen = 1 - ease((t - 2.55f - l.late) / .45f); if (seen <= 0) continue
            val z = l.w * f / p[2] * (1 + max(0f, p[2] / d - 1) * .12f) / 32; ink.color = if (r > .1f) HI else c.colour; ink.alpha = (Color.alpha(ink.color) * seen).toInt(); ink.typeface = if (c.bold) hackBold else hack
            m.setRotate(Math.toDegrees(turn.toDouble()).toFloat()); m.postScale(z, z); m.postTranslate(v.cx + f * p[0] / p[2], v.cy - f * p[1] / p[2]); g.save(); g.concat(m); g.drawText(c.c, 0f, 11f, ink); g.restore()
        }
    }
    companion object { const val LONG = 3.3f }
}
