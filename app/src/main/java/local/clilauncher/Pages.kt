package local.clilauncher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** The last box on the home screen. It holds one or more pages, and a sideways swipe on it changes page instead of opening a sidebar. */
@SuppressLint("ViewConstructor")
class Pages(private val a: MainActivity, private val store: Store, private val all: Map<String, View>, private val shown: (String) -> Unit) : Panel(a, "") {
    companion object { val ALL = listOf("favourites", "anki") }

    private var x = 0f
    private var y = 0f
    private var pulling = false
    private val names get() = store.pages
    val page get() = names.let { l -> store.page.takeIf { it in l } ?: l[0] }

    init { all.values.forEach { addView(it) }; refresh() }

    fun refresh() {
        val l = names; val now = page
        title = if (l.size > 1) "$now ${l.indexOf(now) + 1}/${l.size}" else now
        all.forEach { (n, v) -> v.visibility = if (n == now) VISIBLE else GONE; v.translationX = 0f; v.alpha = 1f }
        shown(now)
    }

    /** Goes round, so a swipe here never opens a sidebar by surprise. */
    fun turn(by: Int) { val l = names; store.page = l[(l.indexOf(page) + by).mod(l.size)]; refresh() }

    private fun watch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y; pulling = false; if (names.size > 1) a.holdSides() }
            MotionEvent.ACTION_MOVE -> if (!pulling && names.size > 1 && abs(e.x - x) > a.dp(16) && abs(e.x - x) > abs(e.y - y) * 1.5f) {
                pulling = true; x = e.x; a.holdSwipe(); parent.requestDisallowInterceptTouchEvent(true)
            }
        }
        return pulling
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = watch(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (names.size < 2) return super.onTouchEvent(e)
        watch(e)
        if (!pulling) return true
        val v = all.getValue(page); val dx = e.x - x
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> { v.translationX = dx; v.alpha = 1 - (abs(dx) / width).coerceAtMost(.7f) }
            MotionEvent.ACTION_UP -> {
                pulling = false
                if (abs(dx) < a.dp(40)) { v.translationX = 0f; v.alpha = 1f; return true }
                turn(if (dx < 0) 1 else -1)
                if (ValueAnimator.areAnimatorsEnabled()) all.getValue(page).apply { translationX = if (dx < 0) width * .5f else -width * .5f; alpha = .3f; animate().translationX(0f).alpha(1f).setDuration(140).start() }
            }
            MotionEvent.ACTION_CANCEL -> { pulling = false; v.translationX = 0f; v.alpha = 1f }
        }
        return true
    }
}
