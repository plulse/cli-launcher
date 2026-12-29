package local.clilauncher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.util.SizeF
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import java.time.LocalDateTime

/** A panel that slides in over the home screen. If it is see-through it draws the picture itself, so the home screen's text never shows behind its own. */
@SuppressLint("ViewConstructor")
open class Side(protected val a: MainActivity, val fromLeft: Boolean, private val picture: ImageView) : LinearLayout(a) {
    private val edge = Paint().apply { color = DARK }
    var shade = Color.BLACK; set(v) { field = v; invalidate() }

    init {
        orientation = VERTICAL; visibility = GONE; setWillNotDraw(false); isClickable = true
        isFocusableInTouchMode = true // so that its text box does not take focus by itself
        setOnApplyWindowInsetsListener { v, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding((if (fromLeft) s.left else 0) + a.dp(14), s.top + a.dp(8), (if (fromLeft) 0 else s.right) + a.dp(14), s.bottom + a.dp(12))
            WindowInsets.CONSUMED
        }
    }

    open fun refresh() {}
    open fun closed() {}
    open fun opened() {}

    override fun onDraw(g: Canvas) {
        g.drawColor(Color.BLACK)
        if (shade != Color.BLACK) { g.save(); g.translate(-left - translationX, 0f); picture.draw(g); g.restore(); g.drawColor(shade) }
        val w = a.dp(1).toFloat()
        if (fromLeft) g.drawRect(width - w, 0f, width.toFloat(), height.toFloat(), edge) else g.drawRect(0f, 0f, w, height.toFloat(), edge)
    }
}

/** Opens and closes the two side panels, and follows the finger while one is pulled. */
@SuppressLint("ViewConstructor")
class Sides(private val a: MainActivity, private val under: View, private val all: List<Side>) : FrameLayout(a) {
    private val dim = View(a).apply { setBackgroundColor(Color.BLACK); alpha = 0f; visibility = GONE; contentDescription = "close"; setOnClickListener { show(null) } }
    private val handles = all.map { View(a).apply { setBackgroundColor(DARK) } }
    /** The open panel, or null. */
    var open: Side? = null; private set
    /** Off while the drawer is open, which has its own swipes and needs the back gesture. */
    var ready = true; set(v) { field = v; edges() }

    private var x = 0f
    private var y = 0f
    private var watching = false
    private var pulled: Side? = null
    private var speed: VelocityTracker? = null

    init {
        all.forEachIndexed { i, s -> addView(handles[i], LayoutParams(a.dp(2), a.dp(EDGE), Gravity.CENTER_VERTICAL or if (s.fromLeft) Gravity.START else Gravity.END)) }
        addView(dim, LayoutParams(MATCH, MATCH))
        all.forEach { addView(it, LayoutParams(0, MATCH, if (it.fromLeft) Gravity.START else Gravity.END)) }
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> edges() }
    }

    override fun onMeasure(w: Int, h: Int) {
        all.forEach { it.layoutParams.width = MeasureSpec.getSize(w) * 88 / 100 }
        super.onMeasure(w, h)
    }

    /** Android normally takes swipes from the edge as "back". It lets an app keep 200dp of each edge, which the lines mark. */
    private fun edges() {
        val on = ready && open == null
        handles.forEach { it.visibility = if (on) VISIBLE else GONE }
        val t = (height - a.dp(EDGE)) / 2
        systemGestureExclusionRects = if (on && width > 0) listOf(Rect(0, t, a.dp(40), t + a.dp(EDGE)), Rect(width - a.dp(40), t, width, t + a.dp(EDGE))) else emptyList()
    }

    private fun away(s: Side) = (if (s.fromLeft) -1f else 1f) * s.layoutParams.width.coerceAtLeast(1)
    private fun ready(s: Side) { if (s.visibility != VISIBLE) { s.refresh(); s.translationX = away(s); s.visibility = VISIBLE; dim.visibility = VISIBLE } }
    private fun place(s: Side, at: Float) { s.translationX = at; s.invalidate(); dim.alpha = .7f * (1 - abs(at / away(s))) }

    fun show(s: Side?) {
        val old = open
        open = s; edges()
        under.importantForAccessibility = if (s == null) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        for (p in all) if (p === s) { ready(p); slide(p, 0f) } else if (p.visibility == VISIBLE) slide(p, away(p))
        if (s != old) { a.hideKeyboard(); old?.closed(); s?.opened() }
    }

    private fun slide(s: Side, to: Float) {
        fun done() { place(s, to); if (to != 0f && open !== s) { s.visibility = GONE; if (open == null) dim.visibility = GONE } }
        s.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled() || s.translationX == to) { done(); return }
        s.animate().translationX(to).setDuration(160).setUpdateListener { place(s, s.translationX) }.withEndAction { done() }.start()
    }

    fun hold() { watching = false }

    /** True once a sideways pull has begun, after which the views below must not see the touch. [cancel] tells them it is over. */
    fun touch(e: MotionEvent, canOpen: Boolean, cancel: () -> Unit): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y; pulled = null; watching = open != null || ready && canOpen; speed?.recycle(); speed = VelocityTracker.obtain().apply { addMovement(e) } }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                val dx = e.x - x; val dy = abs(e.y - y)
                if (pulled == null && watching) {
                    if (dy > a.dp(16) && dy > abs(dx)) watching = false
                    else if (abs(dx) > a.dp(16) && abs(dx) > dy * 1.5f) {
                        watching = false
                        val s = open ?: all.first { it.fromLeft == dx > 0 }
                        if (open != null && s.fromLeft == dx > 0) return false // already fully open that way
                        cancel(); s.animate().cancel(); ready(s); pulled = s; x = e.x
                    }
                }
                pulled?.let { s -> val start = if (open === s) 0f else away(s); val to = start + e.x - x; place(s, if (s.fromLeft) to.coerceIn(away(s), 0f) else to.coerceIn(0f, away(s))) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                watching = false
                val s = pulled ?: return false
                pulled = null
                speed?.addMovement(e); speed?.computeCurrentVelocity(1000)
                val v = (speed?.xVelocity ?: 0f) * if (s.fromLeft) 1 else -1
                val fast = a.dp(400)
                val want = if (e.actionMasked == MotionEvent.ACTION_CANCEL) open === s else if (abs(v) > fast) v > 0 else abs(s.translationX) < abs(away(s)) / 2
                show(if (want) s else null)
                return true
            }
        }
        return pulled != null
    }

    private companion object { const val EDGE = 200 }
}

/** Tasks to tick off, then notes. */
@SuppressLint("ViewConstructor")
class NotesSide(a: MainActivity, private val store: Store, picture: ImageView) : Side(a, true, picture) {
    private val list = a.column()
    private val box = EditText(a).apply {
        id = R.id.jot; typeface = a.hack; setTextColor(FG); setHintTextColor(DIM); textSize = 16f; background = null; minHeight = a.dp(48); maxLines = 4
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setHorizontallyScrolling(false)
        setOnEditorActionListener { _, _, e -> if (e == null || e.action == KeyEvent.ACTION_DOWN) add(); true }
    }
    private val kinds = LinearLayout(a)
    private var asNote = false
    private val book = Notebook(store)
    /** The id of the note or task being changed. */
    private var editing: String? = null
    private var undo: Pair<String, () -> Unit>? = null
    /** The box is asking when the task being changed is due. */
    private var dating = false
    /** The days before today are showing, to mark the task being changed as done on. */
    private var past = false
    private var only: String? = null
    /** Words from the prompt. Only what has them all is shown. */
    private var search: String? = null
    private val tools = LinearLayout(a)
    private val days = a.column()

    init {
        addView(ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(list) }, LayoutParams(MATCH, 0, 1f))
        addView(a.line())
        addView(LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; addView(a.text("> ")); addView(box, LayoutParams(0, WRAP, 1f)) })
        addView(days); addView(tools); addView(kinds)
    }

    override fun opened() = Sync.look(a)
    override fun closed() { undo = null; only = null; search = null; stop() }
    /** Call it once the panel is open. */
    fun search(s: String) { stop(); undo = null; only = null; search = s; refresh() }

    /** Long notes keep their lines, so there enter starts a new one. */
    private fun lines(on: Boolean) {
        val type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or if (on) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
        if (box.inputType != type) { box.inputType = type; box.setHorizontallyScrolling(false); box.maxLines = if (on) 8 else 4 }
    }
    private fun stop() { editing = null; dating = false; past = false; box.setText(""); lines(false) }

    private fun setDue(id: String) {
        val s = box.text.toString().trim(); val now = LocalDateTime.now()
        val p = if (s.isEmpty() || s.lowercase() == "none") null else Plan.typed(s, now) ?: run { box.setText(""); box.hint = "try fri 2pm, every fri, 3 times a week or none"; return }
        if (p?.due != null && p.repeat == null) book.due(id, p.due) else book.plan(id, p?.due, p?.repeat)
        stop(); refresh(); if (p?.due?.timed == true && store.dueAlerts) a.askToNotify()
    }

    private fun add() {
        val e = editing
        if (e != null && dating) { setDue(e); return }
        val raw = box.text.toString(); val note = if (e == null) asNote else book.notes.any { it.id == e }
        val s = if (note && e != null) raw.lines().joinToString("\n") { it.trimEnd() }.trim() else raw.replace(Regex("\\s+"), " ").trim()
        undo = null; stop()
        if (s.isNotEmpty()) {
            if (e != null) book.edit(e, s) else if (asNote) book.add(true, s) else Plan.split(s, LocalDateTime.now()).let { (t, d, r) -> book.add(false, t, d, r); if (d?.timed == true && store.dueAlerts) a.askToNotify() }
        }
        refresh()
    }

    private fun edit(i: Item) { editing = i.id; dating = false; past = false; undo = null; lines(i.note); box.setText(i.text); box.setSelection(box.length()); a.showKeyboard(box); refresh() }

    private fun remove(what: String, l: List<Item>, done: Boolean = false) {
        l.map { it.id }.let { if (done) book.clear(it) else book.delete(it) }; if (l.any { it.id == editing }) stop()
        undo = what to { book.restore(l); undo = null; refresh() }
        refresh()
    }

    /** Wraps instead of cutting off, since a note is worth reading in full. */
    private fun line(mark: String, s: CharSequence, colour: Int, tap: () -> Unit, change: (() -> Unit)?, delete: () -> Unit) = LinearLayout(a).apply {
        addView(a.text(SpannableStringBuilder(mark).append(s), colour).apply {
            gravity = Gravity.CENTER_VERTICAL; minHeight = a.dp(44); setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8)); background = pressable()
            setOnClickListener { tap() }; if (change != null) setOnLongClickListener { change(); true }
        }, LayoutParams(0, WRAP, 1f))
        addView(a.button("x") { delete() }.apply { setTextColor(DIM); contentDescription = "delete $s"; minWidth = a.dp(44) })
    }

    override fun refresh() {
        list.removeAllViews(); kinds.removeAllViews(); tools.removeAllViews(); days.removeAllViews()
        val all = book.tasks; val every = book.notes; val now = LocalDateTime.now()
        val tags = (all.filter { !it.done } + every).flatMap { Notebook.tags(it.text) }.toSortedSet(); if (only != null && only !in tags) only = null
        fun shows(i: Item) = (only == null || only in Notebook.tags(i.text)) && search.let { it == null || Notebook.matches(i.text, it) }
        val none = (only ?: search)?.let { "None with $it." }
        val tasks = all.filter { shows(it) }.sortedBy { it.ticked(now.toLocalDate()) }; val notes = every.filter { shows(it) }
        Sync.status(a)?.let { t -> list.addView(a.text(t, if (store.syncError.isEmpty()) DIM else WARN, 13f).apply { setPadding(0, 0, 0, a.dp(8)); background = pressable(); setOnClickListener { Sync.check(a) } }) }
        search?.let { s -> list.addView(a.row("search: $s", "show all") { search = null; refresh() }) }
        undo?.let { (s, f) -> list.addView(a.row(s, "undo") { f() }) }
        if (tags.isNotEmpty()) list.addView(HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(a).apply { tags.forEach { t -> addView(a.button(t, t == only) { only = if (only == t) null else t; refresh() }) } })
        })
        fun mark(i: Item, s: String) = if (i.pinned) "^ $s" else s
        list.addView(a.text("tasks", DIM))
        if (Check.waiting(a)) list.addView(a.row("morning check", "mark as checked") { Check.mark(a); refresh() })
        if (tasks.isEmpty()) list.addView(a.text(none ?: "Nothing to do.").apply { setPadding(a.dp(8), a.dp(8), 0, a.dp(8)) })
        tasks.forEach { t ->
            val due = t.due?.takeIf { !t.done }; val ticked = t.ticked(now.toLocalDate()); val shown = t.due(now.toLocalDate()); val colour = store.colour(t, now)
            val words = if (due == null) t.text else SpannableStringBuilder(t.text).append("\n    " + (t.reached(now.toLocalDate())?.let { r -> r + if (t.slot != null || !ticked && !shown!!.at.toLocalDate().isAfter(now.toLocalDate())) ", " + shown!!.words(now) else "" } ?: ((t.repeat?.let { "${it.words}, " } ?: "") + due.words(now).let { if (ticked) "next " + it.removePrefix("due ") else it })), ForegroundColorSpan(if (colour != 0) colour else if (shown!!.late(now)) HI else DIM), 0)
                // A long line goes on under its start.
                .apply { setSpan(android.text.style.LeadingMarginSpan.Standard(0, box.paint.measureText("    ").times(15f / 16).toInt()), t.text.length + 1, length, 0) }
            list.addView(line(mark(t, if (ticked) "[x] " else "[ ] "), words, if (ticked) DIM else if (colour != 0) colour else FG, {
                stop(); val next = book.tick(t.id)
                undo = next?.let { "done, $it" to { book.restore(listOf(t)); undo = null; refresh() } }
                refresh()
            }, { edit(t) }) { remove("deleted task", listOf(t)) })
        }
        if (tasks.any { it.done }) list.addView(a.row("clear ticked") { remove("cleared ticked tasks", tasks.filter { it.done }, true) })
        list.addView(a.line()); list.addView(a.text("notes", DIM).apply { setPadding(0, a.dp(6), 0, 0) })
        if (notes.isEmpty()) list.addView(a.text(none ?: "No notes yet.").apply { setPadding(a.dp(8), a.dp(8), 0, a.dp(8)) })
        notes.forEach { n -> list.addView(line(mark(n, "${every.indexOf(n) + 1}. "), n.text, FG, { edit(n) }, null) { remove("deleted note", listOf(n)) }) }

        val e = editing
        box.hint = if (dating) (if (all.any { it.id == e && it.repeat != null }) "move just this one, or none" else "fri 2pm, every fri, 3 times a week") else if (e != null) "change it" else if (asNote) "new note" else "new task"
        val keys = if (e != null) listOf(a.button("save") { add() }, a.button("cancel") { stop(); refresh() })
            else listOf(a.button("task", !asNote) { asNote = false; refresh() }, a.button("note", asNote) { asNote = true; refresh() }, a.button("add") { add() })
        fun fill(to: LinearLayout, l: List<TextView>) = l.forEach { to.addView(it.apply { if (!isSelected) background = LayerDrawable(arrayOf(pressable(), a.outline())) }, LayoutParams(0, a.dp(44), 1f).apply { if (to.childCount > 0) marginStart = a.dp(6) }) }
        fill(kinds, keys)
        val i = (all + every).find { it.id == e } ?: return
        // It only moves among its own kind: past a pinned or a ticked one it would spring back.
        val near = (if (i.note) notes else tasks).filter { it.pinned == i.pinned && it.ticked(now.toLocalDate()) == i.ticked(now.toLocalDate()) }; val at = near.indexOfFirst { it.id == e }
        fun move(by: Int) { book.move(near, at, at + by); refresh() }
        fill(tools, listOfNotNull(if (i.note) null else a.button("due", dating) { dating = !dating; box.setText(if (dating) "" else i.text); box.setSelection(box.length()); refresh() }, if (i.note) null else a.button("did", past) { past = !past; refresh() },
            a.button(if (i.pinned) "unpin" else "pin") { book.pin(i.id); refresh() }, a.button("up") { move(-1) }, a.button("down") { move(1) }))
        tools.setPadding(0, 0, 0, a.dp(6))
        if (past) {
            days.addView(a.text("done on, for a day you forgot to tick:", DIM, 13f)); val today = now.toLocalDate(); val on = i.days.toSet(); val name = java.time.format.DateTimeFormatter.ofPattern("EEE\nd")
            days.addView(LinearLayout(a).also { l -> fill(l, (7L downTo 1L).map { today.minusDays(it) }.map { d -> a.button(d.format(name).lowercase(), d in on) { undo = null; book.mark(i.id, d); refresh() }.apply { textSize = 13f; setPadding(0, 0, 0, 0); contentDescription = (if (d in on) "done " else "not done ") + Past.words(d, today) } }) })
            days.setPadding(0, 0, 0, a.dp(6))
        } else days.setPadding(0, 0, 0, 0)
    }
}

/** Other apps' widgets, one under another. */
@SuppressLint("ViewConstructor")
class WidgetSide(a: MainActivity, private val store: Store, private val apps: Apps, picture: ImageView) : Side(a, false, picture) {
    private val manager = AppWidgetManager.getInstance(a)
    private val host = AppWidgetHost(a, 1)
    private val views = HashMap<Int, AppWidgetHostView>()
    private val list = a.column()
    private val keys = a.column()
    private var editing = false
    /** The widget being moved or resized. */
    private var picked = 0
    private var choosing = false
    private var group: String? = null

    /** A list inside a widget scrolls when it is touched. Anywhere else scrolls the panel. */
    private val scroll = object : ScrollView(a) {
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN && inner(this, e.rawX.toInt(), e.rawY.toInt())) requestDisallowInterceptTouchEvent(true)
            return super.onInterceptTouchEvent(e)
        }
        private fun inner(g: ViewGroup, x: Int, y: Int): Boolean = (0 until g.childCount).any { i ->
            val v = g.getChildAt(i); val r = Rect()
            v.isShown && v.getGlobalVisibleRect(r) && r.contains(x, y) && (v is AbsListView && (v.canScrollVertically(1) || v.canScrollVertically(-1)) || v is ViewGroup && inner(v, x, y))
        }
    }

    init {
        addView(scroll.apply { isVerticalScrollBarEnabled = false; addView(list) }, LayoutParams(MATCH, 0, 1f))
        addView(a.line()); addView(keys.apply { setPadding(0, a.dp(8), 0, 0) })
        // An add that was never finished leaves an unused widget behind.
        val used = store.widgets.map { it.id } + store.pendingWidget
        runCatching { host.appWidgetIds.filter { it !in used }.forEach { host.deleteAppWidgetId(it) } }
    }

    fun start() { runCatching { host.startListening() } }
    fun stop() { runCatching { host.stopListening() } }
    override fun closed() { editing = false; picked = 0; choosing = false; group = null }
    /** The back gesture leaves the list of widgets first. */
    fun back(): Boolean { if (!choosing) return false; choosing = false; group = null; refresh(); return true }

    override fun refresh() {
        list.removeAllViews(); keys.removeAllViews()
        if (choosing) choices() else {
            val l = store.widgets
            if (l.isEmpty()) list.addView(a.text("No widgets yet. Tap + widget to add one.", DIM))
            rows(l)
        }
        fun line(vararg b: TextView) = keys.addView(LinearLayout(a).apply {
            b.forEachIndexed { i, k -> addView(k.apply { textSize = 14f; setPadding(0, 0, 0, 0); if (!isSelected) background = LayerDrawable(arrayOf(pressable(), a.outline())) }, LayoutParams(0, a.dp(44), 1f).apply { bottomMargin = a.dp(6); if (i > 0) marginStart = a.dp(6) }) }
        })
        val w = store.widgets.find { it.id == picked }
        if (choosing) line(a.button("cancel") { back() })
        else if (!editing) {
            val add = a.button("+ widget") { choosing = true; refresh(); scroll.scrollTo(0, 0) }
            if (store.widgets.isEmpty()) line(add) else line(add, a.button("edit") { editing = true; refresh() })
        } else {
            if (w == null) keys.addView(a.text("tap a widget to move, resize or colour it", DIM).apply { setPadding(0, 0, 0, a.dp(8)) })
            else {
                line(a.button("up") { move(w, -1) }, a.button("down") { move(w, 1) }, a.button("remove") { remove(w) })
                val own = "${w.id}" in store.colourWidgets
                val green = a.button("green", !own) { colour(w, false) }; val full = a.button("full colour", own) { colour(w, true) }
                if (own) line(green, full)
                else line(green, a.button("invert", inverted(w.id)) { store.invertWidgets += "${w.id}" to if (inverted(w.id)) "no" else "yes"; refresh() }, full)
                line(a.button("narrower") { size(w, wide(w) - 25, w.height) }, a.button("wider") { size(w, wide(w) + 25, w.height) }, a.button("shorter") { size(w, wide(w), w.height - 20) }, a.button("taller") { size(w, wide(w), w.height + 20) })
            }
            line(a.button("done", true) { editing = false; picked = 0; refresh() })
        }
    }

    private fun wide(w: Widget) = store.widgetWidths[w.id.toString()]?.toIntOrNull()?.coerceIn(25, 100) ?: 100
    /** How many pixels a widget of the full width gets. */
    private fun room() = (layoutParams.width.takeIf { it > 0 } ?: (a.resources.displayMetrics.widthPixels * 88 / 100)) - paddingLeft - paddingRight

    private fun move(w: Widget, by: Int) {
        val l = store.widgets.toMutableList(); val i = l.indexOfFirst { it.id == w.id }
        if (i >= 0 && i + by in l.indices) { l.add(i + by, l.removeAt(i)); store.widgets = l }
        refresh()
    }

    private fun size(w: Widget, wide: Int, high: Int) {
        store.widgetWidths += w.id.toString() to wide.coerceIn(25, 100).toString()
        store.widgets = store.widgets.map { if (it.id == w.id) Widget(it.id, high.coerceIn(MIN, MAX)) else it }
        refresh()
    }

    private fun inverted(id: Int) = store.invertWidgets["$id"]?.let { it == "yes" } ?: ("$id" in store.lightWidgets)

    /** Drawn as one picture first, so that the filter covers everything the widget shows, now and after it updates. */
    private fun tint(id: Int, v: View) {
        if ("$id" in store.colourWidgets) v.setLayerType(LAYER_TYPE_NONE, null)
        else v.setLayerType(LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = if (inverted(id)) Apps.INVERTED else Apps.WIDGET })
    }

    /** Looks at what a widget really shows, which can change with the time of day, and swaps its shades if it is made for a light screen. */
    private fun look(id: Int, v: View) {
        if (!v.isAttachedToWindow || v.width == 0 || v.height == 0 || "$id" in store.colourWidgets) return
        val light = Light.of(v) ?: return
        if (light == "$id" in store.lightWidgets) return
        store.lightWidgets = if (light) store.lightWidgets + "$id" else store.lightWidgets - "$id"
        tint(id, v); if (editing && picked == id) refresh()
    }
    /** Again a little later, because lists and pictures in a widget arrive after it does. */
    override fun opened() { for (ms in listOf(0L, 400L, 2000L)) postDelayed({ if (visibility == VISIBLE) views.toMap().forEach { (id, v) -> look(id, v) } }, ms) }

    private fun colour(w: Widget, own: Boolean) { store.colourWidgets = if (own) store.colourWidgets + "${w.id}" else store.colourWidgets - "${w.id}"; refresh() }

    /** Side by side for as long as they fit. */
    private fun rows(l: List<Widget>) {
        var row: LinearLayout? = null
        var used = 0
        for (w in l) {
            val part = wide(w)
            if (row == null || used + part > 100) { row = LinearLayout(a); used = 0; list.addView(row, LayoutParams(MATCH, WRAP).apply { bottomMargin = a.dp(8) }) }
            row.addView(cell(w), LayoutParams(room() * part / 100, a.dp(w.height))); used += part
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun cell(w: Widget) = FrameLayout(a).apply {
        val info = manager.getAppWidgetInfo(w.id)
        if (info == null) addView(a.row("widget not available", "remove") { remove(w) })
        else {
            val v = views.getOrPut(w.id) { host.createView(a, w.id, info).also { v -> v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> v.post { look(w.id, v) } } } }
            (v.parent as? ViewGroup)?.removeView(v)
            addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
            tint(w.id, v)
            v.updateAppWidgetSize(Bundle(), listOf(SizeF(room() * wide(w) / 100 / a.resources.displayMetrics.density, w.height.toFloat())))
        }
        if (!editing) return@apply
        val on = w.id == picked
        // Covers the widget, so that a tap picks it instead of using it.
        addView(View(a).apply {
            background = a.outline().apply { if (on) setStroke(a.dp(2), FG) }
            contentDescription = info?.loadLabel(a.packageManager) ?: "widget"; isSelected = on
            setOnClickListener { picked = if (on) 0 else w.id; refresh() }
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        if (!on) return@apply
        val whole = this
        addView(a.text("//", HI).apply {
            gravity = Gravity.CENTER; setBackgroundColor(DARK); contentDescription = "drag to resize"; tag = "resize"
            var x = 0f; var y = 0f; var wd = 0; var ht = 0
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { a.holdSides(); scroll.requestDisallowInterceptTouchEvent(true); x = e.rawX; y = e.rawY; wd = whole.width; ht = whole.height }
                    MotionEvent.ACTION_MOVE -> whole.layoutParams = whole.layoutParams.apply { width = (wd + e.rawX - x).toInt().coerceIn(room() / 4, room()); height = (ht + e.rawY - y).toInt().coerceIn(a.dp(MIN), a.dp(MAX)) }
                    // The width settles on the nearest quarter, so that widgets line up.
                    // Posted, because rebuilding the list while it is still handing out this touch breaks it.
                    MotionEvent.ACTION_UP -> { val p = whole.layoutParams; val part = Math.round(p.width * 4f / room()) * 25; val high = Math.round(p.height / a.resources.displayMetrics.density); list.post { size(w, part, high) } }
                    MotionEvent.ACTION_CANCEL -> list.post { refresh() }
                }
                true
            }
        }, FrameLayout.LayoutParams(a.dp(44), a.dp(44), Gravity.BOTTOM or Gravity.END))
    }

    private fun remove(w: Widget) { store.widgets = store.widgets.filter { it.id != w.id }; store.widgetWidths -= w.id.toString(); store.colourWidgets -= w.id.toString(); store.lightWidgets -= w.id.toString(); store.invertWidgets -= w.id.toString(); views.remove(w.id); host.deleteAppWidgetId(w.id); refresh() }

    private fun choices() {
        list.addView(a.text("choose an app", DIM))
        val pm = a.packageManager
        val found = apps.profiles().flatMap { u -> runCatching { manager.getInstalledProvidersForProfile(u) }.getOrDefault(emptyList()) }.filter { it.provider.packageName != a.packageName }
        if (found.isEmpty()) list.addView(a.text("No app on this phone offers a widget."))
        found.groupBy { p -> apps.byPackage(p.provider.packageName, p.profile)?.label ?: CoverWidget.label(a, p.provider.packageName) }.toSortedMap().forEach { (name, l) ->
            val on = group == name
            list.addView(a.row((if (on) "- " else "+ ") + name, "${l.size}") { group = if (on) null else name; refresh() })
            if (on) l.forEach { p -> list.addView(a.row(p.loadLabel(pm).lowercase(), indent = 32) { add(p) }) }
        }
    }

    // ---- adding: Android asks once for permission, then the widget may have settings of its own

    private fun add(p: AppWidgetProviderInfo) {
        forget()
        val id = host.allocateAppWidgetId()
        store.pendingWidget = id
        if (manager.bindAppWidgetIdIfAllowed(id, p.profile, p.provider, null)) { bound(); return }
        val i = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p.provider).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, p.profile)
        @Suppress("DEPRECATION")
        try { a.startActivityForResult(i, BIND) } catch (e: Exception) { failed() }
    }

    fun result(code: Int, result: Int) { if (result != Activity.RESULT_OK) { forget(); refresh() } else if (code == BIND) bound() else keep() }

    private fun bound() {
        val id = store.pendingWidget
        val info = manager.getAppWidgetInfo(id)
        if (info == null) { failed(); return }
        val skip = info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure == null || skip) { keep(); return }
        val o = if (Build.VERSION.SDK_INT < 34) null else ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
        try { host.startAppWidgetConfigureActivityForResult(a, id, 0, SET_UP, o) } catch (e: Exception) { keep() }
    }

    private fun keep() {
        val id = store.pendingWidget
        val info = manager.getAppWidgetInfo(id)
        if (info == null) { failed(); return }
        store.widgets += Widget(id, (info.minHeight / a.resources.displayMetrics.density).toInt().coerceIn(MIN, MAX))
        store.pendingWidget = 0; closed(); refresh()
    }

    private fun forget() { store.pendingWidget.let { if (it != 0) host.deleteAppWidgetId(it) }; store.pendingWidget = 0 }
    private fun failed() { forget(); refresh(); list.addView(a.text("That widget could not be added.", WARN), 0) }

    companion object { const val BIND = 5; const val SET_UP = 6; private const val MIN = 40; private const val MAX = 800 }
}
