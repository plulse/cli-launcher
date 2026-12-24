package local.clilauncher

import android.graphics.Canvas
import android.graphics.Paint
import android.text.style.ReplacementSpan
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Draws the text it covers with its reading in small letters above, as furigana. The text underneath stays the plain word. */
class Reading(val reading: String) : ReplacementSpan() {
    private fun Paint.small(f: Paint.() -> Unit) { val was = textSize; textSize = was * .5f; f(); textSize = was }

    override fun getSize(p: Paint, s: CharSequence, from: Int, to: Int, fm: Paint.FontMetricsInt?): Int {
        var wide = p.measureText(s, from, to); var extra = 0
        p.small { wide = maxOf(wide, measureText(reading)); extra = ceil(-ascent()).toInt() }
        if (fm != null) { p.getFontMetricsInt(fm); fm.ascent -= extra; fm.top = minOf(fm.top, fm.ascent) }
        return ceil(wide).toInt()
    }

    override fun draw(g: Canvas, s: CharSequence, from: Int, to: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val whole = getSize(p, s, from, to, null)
        g.drawText(s, from, to, x + (whole - p.measureText(s, from, to)) / 2, y.toFloat(), p)
        // Japanese letters fill about this much of the line above where they stand.
        val over = y - (p.textSize * .92f).roundToInt()
        p.small { g.drawText(reading, x + (whole - measureText(reading)) / 2, over.toFloat(), this) }
    }
}
