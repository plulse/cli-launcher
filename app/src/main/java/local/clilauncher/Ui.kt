package local.clilauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDateTime

const val FG = 0xFF00EB46.toInt()
const val DIM = 0xFF00962D.toInt()
const val DARK = 0xFF005F1E.toInt()
const val HI = 0xFFC8FFD5.toInt()
const val WARN = 0xFFE6FF4D.toInt()
/** The usual green, red for overdue and yellow for today. */
val TONES = intArrayOf(FG, 0xFFFF5A4D.toInt(), WARN)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()
val Context.hack: Typeface get() = resources.getFont(R.font.hack_regular)
val Context.hackBold: Typeface get() = resources.getFont(R.font.hack_bold)

/** No background until pressed, as in the CLI theme. */
fun pressable(on: Boolean = false): Drawable = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(DARK))
    addState(intArrayOf(android.R.attr.state_focused), ColorDrawable(DARK))
    addState(intArrayOf(), ColorDrawable(if (on) DARK else Color.TRANSPARENT))
}

fun Context.text(s: CharSequence, colour: Int = FG, size: Float = 15f) = TextView(this).apply {
    text = s; typeface = hack; setTextColor(colour); textSize = size
}

fun Context.button(s: CharSequence, on: Boolean = false, tap: () -> Unit) = text(s, if (on) HI else FG).apply {
    gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(8), 0, dp(8), 0)
    background = pressable(on); isSelected = on; setOnClickListener { tap() }
}

/** A button with a line round it. */
fun Context.key(s: CharSequence, tap: () -> Unit) = button(s, tap = tap).apply { background = LayerDrawable(arrayOf(pressable(), outline())); setPadding(0, 0, 0, 0); textSize = 14f; maxLines = 1 }

/** Red once a task is overdue and yellow on its day, or 0 if it is neither or the colours are off. */
fun Store.colour(i: Item, now: LocalDateTime) = if (taskColours) TONES[tone(i, now)].takeIf { it != FG } ?: 0 else 0
/** The same as a number: 1 for overdue and 2 for today. */
fun tone(i: Item, now: LocalDateTime): Int { val today = now.toLocalDate(); val d = i.due(today) ?: return 0; return if (i.ticked(today)) 0 else if (d.late(now)) 1 else if (d.at.toLocalDate() == today) 2 else 0 }
/** Colours the words of a [row], unless [colour] is 0. */
fun LinearLayout.paint(colour: Int) = apply { if (colour != 0) for (k in 0 until childCount) (getChildAt(k) as TextView).setTextColor(colour) }

/** A name on the left and something dim on the right, tall enough to tap. */
fun Context.row(left: CharSequence, right: CharSequence = "", on: Boolean = false, indent: Int = 8, tap: () -> Unit) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(44); setPadding(dp(indent), 0, dp(8), 0); background = pressable(on)
    addView(text(left, if (on) HI else FG).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(if (right.isEmpty()) 0 else WRAP, WRAP, if (right.isEmpty()) 1f else 0f))
    if (right.isNotEmpty()) addView(text(right, if (on) HI else DIM).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.END; setPadding(dp(10), 0, 0, 0)
    }, LinearLayout.LayoutParams(0, WRAP, 1f))
    setOnClickListener { tap() }
}

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.line() = View(this).apply { setBackgroundColor(DARK); layoutParams = LinearLayout.LayoutParams(MATCH, dp(1)) }
fun Context.outline() = GradientDrawable().apply { setStroke(dp(1), DARK) }

/** A box with its title set into the top edge. */
open class Panel(c: Context, title: String) : LinearLayout(c) {
    var title = title; set(v) { field = v; invalidate() }
    private val edge = Paint().apply { color = DARK; style = Paint.Style.STROKE; strokeWidth = c.dp(1).toFloat() }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DIM; typeface = c.hack; textSize = 14 * c.resources.displayMetrics.scaledDensity }
    private val fill = Paint().apply { color = Color.TRANSPARENT }
    /** Darkens what is behind the panel, so text stays readable over a picture. */
    var shade = Color.TRANSPARENT; set(v) { field = v; fill.color = v; invalidate() }

    init {
        orientation = VERTICAL; setWillNotDraw(false)
        setPadding(c.dp(10), ink.textSize.toInt() + c.dp(4), c.dp(10), c.dp(6))
    }

    override fun onDraw(g: Canvas) {
        val y = ink.textSize * .6f
        val h = edge.strokeWidth / 2
        val x = context.dp(16).toFloat()
        val from = x - context.dp(6)
        val to = x + ink.measureText(title) + context.dp(6)
        val r = width - h
        val b = height - h
        g.drawRect(h, y, r, b, fill)
        g.drawRect(from, 0f, to, y, fill)
        g.drawLines(floatArrayOf(from, y, h, y, h, y, h, b, h, b, r, b, r, b, r, y, r, y, to, y), edge)
        g.drawText(title, x, ink.textSize * .95f, ink)
    }
}

class Bar(c: Context) : View(c) {
    var part = 0f; set(v) { field = v; invalidate() }
    var colour = FG; set(v) { field = v; invalidate() }
    private val p = Paint()
    override fun onDraw(g: Canvas) {
        p.color = DARK; g.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.color = colour; g.drawRect(0f, 0f, width * part, height.toFloat(), p)
    }
}
