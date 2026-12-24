package local.clilauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Picture
import android.view.View

/** Works out whether something was designed for a light screen. */
object Light {
    private const val SIDE = 40

    /** Null when it is empty or can't be drawn. The view's own filter is not included in this. */
    fun of(v: View): Boolean? {
        fun paint(c: Canvas) { c.scale(SIDE.toFloat() / v.width, SIDE.toFloat() / v.height); v.draw(c) }
        val b = try { Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888).also { paint(Canvas(it)) } }
        // Pictures kept in graphics memory can only be drawn by the graphics chip.
        catch (e: Exception) { runCatching { val p = Picture(); paint(p.beginRecording(SIDE, SIDE)); p.endRecording(); Bitmap.createBitmap(p, SIDE, SIDE, Bitmap.Config.HARDWARE).copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null }
        return of(IntArray(SIDE * SIDE).also { b.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) })
    }

    fun of(pixels: IntArray): Boolean? {
        var cover = 0.0; var bright = 0.0
        for (p in pixels) { val a = Color.alpha(p) / 255.0; cover += a; bright += a * (.3 * Color.red(p) + .59 * Color.green(p) + .11 * Color.blue(p)) / 255 }
        if (cover < pixels.size * .005) return null
        bright /= cover
        // With a background, that is most of what shows. Without one only the words show, and dark words mean a light screen.
        return if (cover > pixels.size * .45) bright > .5 else bright < .3
    }
}
