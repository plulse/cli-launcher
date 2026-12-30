package local.clilauncher

import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import androidx.core.util.Consumer
import androidx.window.java.layout.WindowInfoTrackerCallbackAdapter
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The mind palace: rooms you walk through and build, which hold what you want to remember, and a street of the phone's folders. */
class PalaceActivity : Activity(), PalaceHost {
    private lateinit var store: Store
    private lateinit var world: World
    lateinit var view: PalaceView; private set
    private lateinit var stick: Stick
    private lateinit var root: FrameLayout
    private lateinit var sheet: LinearLayout
    private lateinit var out: LinearLayout
    private lateinit var outScroll: ScrollView
    private lateinit var prompt: EditText
    private lateinit var where: TextView
    private lateinit var late: TextView
    private lateinit var compass: TextView
    private lateinit var hud: LinearLayout
    private lateinit var keys: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private val reader = Executors.newSingleThreadExecutor()
    private var undo: (() -> Unit)? = null
    /** Set while the palace on this phone can't be read. Nothing is saved then. */
    private var broken = false
    private var leaving = false
    private var fold: Rect? = null
    private var edge = Rect()
    private var keyboard = false
    private val foldWatch by lazy { WindowInfoTrackerCallbackAdapter(WindowInfoTracker.getOrCreate(this)) }
    private val foldChanged = Consumer<WindowLayoutInfo> { w ->
        val f = w.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()?.takeIf { it.state == FoldingFeature.State.HALF_OPENED && it.orientation == FoldingFeature.Orientation.HORIZONTAL }?.bounds
        folded(f)
    }
    private val fresh: () -> Unit = { tasks(); if (backupShown) backup() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this); world = World.fresh()
        try { val w = PalaceFile.load(this); if (w != null) world = w else PalaceFile.save(this, world); PalaceFile.sweep(this, world) } catch (e: Exception) { broken = true }
        setContentView(build()); view.show(world, world.at); tasks()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        val l = Letters.last; val page = intent.getStringExtra(PAGE)
        if (b != null || l == null || page != null || !android.animation.ValueAnimator.areAnimatorsEnabled()) { arrive(page); return }
        controls(false)
        root.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener { override fun onGlobalLayout() {
            if (view.height == 0) return
            root.viewTreeObserver.removeOnGlobalLayoutListener(this); above(true); view.fall = Fall(view, l, false) { arrive(null) }; view.wake()
        } })
    }
    private fun arrive(page: String?) { controls(true); if (broken) unreadable() else if (page == "backup") backup() else hello() }
    private fun controls(on: Boolean) { for (v in listOf(sheet, stick, hud)) v.visibility = if (on) View.VISIBLE else View.INVISIBLE }

    override fun onStart() { super.onStart(); foldWatch.addWindowLayoutInfoListener(this, mainExecutor, foldChanged) }
    override fun onStop() { super.onStop(); foldWatch.removeWindowLayoutInfoListener(foldChanged); remember(); PalaceSync.save(this) }
    override fun onResume() { super.onResume(); Sync.watch = fresh; PalaceSync.watch = fresh; tasks(); view.wake() }
    // The home screen can be back before this one pauses, and then it is the one that listens.
    override fun onPause() { super.onPause(); if (Sync.watch === fresh) Sync.watch = null; if (PalaceSync.watch === fresh) PalaceSync.watch = null }
    override fun onDestroy() { reader.shutdownNow(); super.onDestroy() }

    // ---- the screen

    private fun build(): View {
        view = PalaceView(this, this).apply { contentDescription = "The palace. Everything in it can also be reached by typing commands." }
        stick = Stick(this, { x, y -> view.steer(x, y) }) { steered(it); it.not() || view.fall == null && !view.travelling && !view.map }
        where = text("", HI).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.START }; late = text("", DIM, 13f); compass = text("", DIM)
        hud = LinearLayout(this).apply { addView(column().apply { addView(where); addView(late) }, LinearLayout.LayoutParams(0, WRAP, 1f)); addView(compass) }
        out = column().apply { setPadding(0, dp(6), 0, dp(6)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        outScroll = object : ScrollView(this) { override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(most(), MeasureSpec.AT_MOST)) }.apply { addView(out) }
        prompt = EditText(this).apply {
            id = R.id.prompt; typeface = hack; setTextColor(FG); setHintTextColor(DIM); textSize = 16f; background = null; minHeight = dp(48)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = EditorInfo.IME_ACTION_GO or QUIET
            setOnEditorActionListener { _, _, e -> if (e == null || e.action == KeyEvent.ACTION_DOWN) enter(); true }
        }
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(button(">") { front() }.apply { contentDescription = "open what is in front"; minWidth = dp(40) }); addView(prompt, LinearLayout.LayoutParams(0, WRAP, 1f)) }
        keys = LinearLayout(this)
        sheet = column().apply { setBackgroundColor(Color.BLACK); isClickable = true; addView(line()); addView(outScroll); addView(line()); addView(line); addView(keys) }
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK); isFocusableInTouchMode = true
            addView(view, FrameLayout.LayoutParams(MATCH, MATCH)); addView(hud, FrameLayout.LayoutParams(MATCH, WRAP)); addView(stick, FrameLayout.LayoutParams(dp(112), dp(112), Gravity.BOTTOM or Gravity.END)); addView(sheet, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { _, i ->
                val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()); keyboard = i.isVisible(WindowInsets.Type.ime()); edge = Rect(s.left, s.top, s.right, s.bottom)
                hud.setPadding(s.left + dp(14), s.top + dp(8), s.right + dp(14), 0); sheet.setPadding(s.left + dp(14), 0, s.right + dp(14), s.bottom + dp(14)); outScroll.requestLayout(); WindowInsets.CONSUMED
            }
        }
        sheet.addOnLayoutChangeListener { _, _, t, _, _, _, ot, _, _ -> if (t != ot) root.post { above() } }
        return root
    }
    /** The panel never takes more than half of the height. */
    private fun most() = min(dp(300), (((fold?.let { root.height - it.bottom - dp(120) } ?: ((if (root.height > 0) root.height else resources.displayMetrics.heightPixels) * .45f).toInt()) - dp(if (keyboard) 60 else 110)).coerceAtLeast(dp(70))))
    private fun above(now: Boolean = false) {
        val top = if (view.stroll || sheet.height == 0) root.height else sheet.top; view.above(if (fold != null) view.height else top, now)
        (stick.layoutParams as FrameLayout.LayoutParams).let { p -> val b = (root.height - top).coerceAtMost(root.height - dp(180)) + dp(14); if (p.bottomMargin != b) { p.bottomMargin = b; p.marginEnd = edge.right + dp(14); stick.layoutParams = p } }
    }
    /** Half folded and standing up, the palace is above the fold and everything else below it. */
    fun folded(f: Rect?) {
        if (f == fold) return; fold = f
        view.layoutParams = FrameLayout.LayoutParams(MATCH, f?.top ?: MATCH); outScroll.requestLayout(); root.post { above() }
    }

    private var inFiles: Boolean? = null
    override fun drawn() {
        if (inFiles != (area !== world)) {
            inFiles = area !== world; prompt.hint = if (inFiles!!) "cd, ls, find or help" else "go, place, dig, find or help"; keys.removeAllViews()
            for ((i, k) in (if (inFiles!!) listOf("up" to "cd ..", "palace" to "palace", "map" to "map", "list" to "ls", "leave" to "leave") else listOf("place", "dig", "map", "list", "recall", "leave").map { it to it }).withIndex())
                keys.addView(key(k.first) { prompt.setText(""); run(k.second) }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        val r = room(); val y = Math.floorMod((view.yaw / (Math.PI / 4)).roundToInt(), 8)
        where.say(if (view.map) "map" else if (area !== world) (r?.folder ?: (area as FileArea).top).path else r?.name ?: "corridor"); compass.say(if (view.map) "" else listOf("n", "ne", "e", "se", "s", "sw", "w", "nw")[y])
    }
    private fun TextView.say(s: String) { if (text.toString() != s) text = s }

    private var backupShown = false
    private fun say(vararg l: Any) {
        backupShown = false; view.wall = null; out.removeAllViews(); outScroll.scrollTo(0, 0)
        l.forEachIndexed { i, v -> out.addView(if (v is View) v else text(v as CharSequence, if (i == 0) FG else DIM)) }; view.wake()
    }
    private fun title(s: String) = text(s, DIM).apply { setPadding(0, 0, 0, dp(4)) }
    private fun big(s: String) = text(s, HI, 18f).apply { setPadding(0, 0, 0, dp(8)); setTextIsSelectable(false) }
    private fun row(vararg b: Pair<String, () -> Unit>, on: String? = null) = LinearLayout(this).apply { b.forEachIndexed { i, (t, f) -> addView(key(t) { f() }.apply { if (t == on) { setTextColor(HI); isSelected = true; setBackgroundColor(DARK) } }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(6); topMargin = dp(6) }) } }
    /** Buttons that may be wider than the screen. */
    private fun strip(l: List<Pair<String, () -> Unit>>, on: String?) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(context).apply { l.forEach { (t, f) -> addView(button(t, t == on) { f() }) } }) }
    /** Less and more, with how much it is now between them. */
    private fun amount(less: String, now: String, more: String, by: (Int) -> Unit) = LinearLayout(this).apply {
        val cells = listOf(key(less) { by(-1) }, text(now).apply { gravity = Gravity.CENTER }, key(more) { by(1) }); cells.forEach { addView(it, LinearLayout.LayoutParams(0, dp(44), 1f).apply { topMargin = dp(6) }) } }
    private fun field(hint: String, value: String = "", lines: Int = 1, done: (() -> Unit)? = null) = EditText(this).apply {
        typeface = hack; setTextColor(FG); setHintTextColor(DIM); this.hint = hint; textSize = 16f; background = outline(); setPadding(dp(8), dp(8), dp(8), dp(8)); setText(value); setSelection(length())
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0; maxLines = max(1, lines + 1); imeOptions = EditorInfo.IME_ACTION_DONE or QUIET
        if (done != null) setOnEditorActionListener { _, _, e -> if (e == null || e.action == KeyEvent.ACTION_DOWN) done(); true }
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) }
    }
    private val typed: EditText? get() = (0 until out.childCount).map { out.getChildAt(it) }.filterIsInstance<EditText>().firstOrNull()
    private fun hideKeyboard() { currentFocus?.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0) }
    /** What the panel says now. */
    val answer: String get() = (0 until out.childCount).mapNotNull { (out.getChildAt(it) as? TextView)?.text }.joinToString("\n")

    private fun enter() { val q = prompt.text.toString().trim(); prompt.setText(""); hideKeyboard(); if (q.isEmpty()) front() else run(q) }
    private fun back() {
        if (leaving) return; view.fall?.let { it.skip(); return }
        if (halt()) return; if (view.map) { view.closeMap { hello() }; return }
        if (view.focus != null || test != null || view.held != null || out.childCount > 0 && !atRest) { drop(); hello() } else leave()
    }
    private var atRest = false

    // ---- where you are

    private val area get() = view.area
    private fun room(): Room? = view.here.let { view.plan.at(it.x, it.z, .4f)?.room }
    private fun drop() { view.held?.held = false; view.held = null; test = null; view.focus = null; view.stop() }

    private fun save() { if (broken) return; remember(false); PalaceFile.save(this, world); PalaceSync.changed(this) }
    /** Where you stand is kept too, but that alone is not worth a new backup. */
    private fun remember(write: Boolean = true) { if (view.fall != null || leaving && !write) return; if (area === world && !view.travelling) view.here.let { world.at = Spot(it.x, it.z, it.yaw) }; if (write && !broken) PalaceFile.save(this, world) }

    private fun hello() {
        val a = area; view.focus = null
        if (a is FileArea) { val n = room()?.folder ?: a.top; val what = "${Folders.many(n.dirs.size, "folder")}, ${Folders.many(n.files.size, "file")}"
            if (a.street) say("The street: $what. Each building is a folder.", "A floor for each folder inside it, and a window for each room. Walk into a door, or tap a building.")
            else say("${n.name}: $what.", if (a.i == 0) (if (a.b!!.dirs.isEmpty()) "It has no folders inside, so this is the only floor." else "The ground floor holds its own files. Take the lift to its folders.") else if (n.dirs.isNotEmpty()) "Rooms off this one are the folders inside it." else "Go back the way you came, or tap up.")
        } else { val r = room(); val n = world.things.count { it.room == r?.id }
            say(if (r == null) "A corridor." else "${r.name}: ${Folders.many(n, "thing")} here." + if (world.things.any { it.kind == "gate" && it.room == r.id }) " The gate marked files leads to your folders." else "", "Tap the floor to walk, drag to look, tap a thing to open it.") }
        atRest = true; out.post { atRest = true }
    }
    private fun show(vararg l: Any) { say(*l); atRest = false }
    private fun closed(): () -> Unit = { view.focus = null; hideKeyboard(); hello() }

    /** The palace on the phone is damaged. It is left as it is until you choose. */
    private fun unreadable() = show("The palace on this phone could not be read, so nothing in it was changed.", "Load it from its backup file, or start a new one. The damaged one is kept either way.",
        row("load a file" to { pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), LOAD) }, "start again" to { PalaceFile.aside(this); broken = false; world = World.fresh(); view.show(world, world.at); save(); hello() }))

    // ---- your tasks

    private val book by lazy { Notebook(store) }
    private var items: Map<String, Item> = emptyMap()
    private var open: List<Item> = emptyList()
    override var crates: List<Int> = emptyList(); private set
    private fun toneOf(i: Item?): Int = if (i == null) 0 else tone(i, LocalDateTime.now())
    /** Reads the launcher's own tasks, and gives each repeating one its plant. */
    private fun tasks() {
        val today = LocalDate.now(); val all = book.items; items = all.filter { !it.gone }.associateBy { it.id }
        open = Notebook.live(all, false).filter { !it.ticked(today) }.sortedBy { it.due(today)?.at ?: LocalDateTime.MAX }; crates = open.map { toneOf(it) }
        plants(today); val n = crates.count { it == 1 }; val d = crates.count { it == 2 }
        late.say(listOfNotNull(if (n > 0) "$n overdue" else null, if (d > 0) "$d due today" else null).joinToString(", ")); late.setTextColor(TONES[if (n > 0) 1 else 2]); view.let { if (it.isLaidOut) it.wake() }
    }
    private fun plants(today: LocalDate) {
        val live = Notebook.live(items.values.toList(), false).filter { it.repeat != null }; val ids = live.map { it.id }.toSet(); var changed = world.things.removeAll { it.kind == "streak" && it.of !in ids }
        for (i in live) {
            val k = min(1.6f, .35f + (Streak.of(i, today)?.now ?: 0) * .15f); val t = world.things.firstOrNull { it.kind == "streak" && it.of == i.id }
            if (t != null) { if (t.k != k) { t.k = k; changed = true }; continue }
            if (i.id in world.cut) continue
            val plan = Plan3(world); val at = world.rooms.filter { it.open }.firstNotNullOfOrNull { r -> plan.spot(r, r.x - 2.8f, r.z - 2.6f)?.let { r to it } } ?: continue
            world.things += Thing(World.id(), at.first.id, "tree", "streak", x = at.second.first, z = at.second.second, r = .4f, s = 2, k = k, of = i.id); changed = true
        }
        if (changed && ::view.isInitialized) save()
    }
    private fun note(t: Thing) = t.of.ifEmpty { null }?.let { items[it] }
    /** What a thing says: its own words, or those of the note or task it holds. */
    private fun words(t: Thing): String = if (t.of.isEmpty()) t.text else note(t)?.text ?: "What it held was deleted from your notes."
    private fun name(t: Thing) = t.mark.ifEmpty { if (t.shape == "tree" && t.kind == "streak") "plant" else t.shape }
    private fun about(t: Thing): String { val i = note(t); val today = LocalDate.now(); return when {
        t.kind == "bench" -> Folders.many(crates.size, "open task")
        t.kind == "streak" && i != null -> "${i.text}, " + Streak.of(i, today).let { if (it != null && i.repeat!!.target > 0) it.short else "${it?.now ?: 0} in a row" }
        i != null && !i.note -> (if (i.ticked(today)) "[x] " else "[ ] ") + said(i)
        else -> words(t) } }
    private fun said(i: Item): String { val now = LocalDateTime.now(); return i.short(now.toLocalDate()) + (i.due(now.toLocalDate())?.takeIf { !i.ticked(now.toLocalDate()) }?.let { ", " + it.words(now).removePrefix("due ") } ?: "") }
    private fun tick(i: Item) { book.tick(i.id); tasks() }

    override fun tone(t: Thing) = if (t.kind == "bench" || t.kind == "streak" || t.of.isEmpty()) 0 else toneOf(note(t))
    private fun worst(l: List<Int>) = if (1 in l) 1 else if (2 in l) 2 else 0
    override fun roomTone(id: String) = if (area !== world) 0 else worst(world.things.filter { it.room == id }.flatMap { if (it.kind == "bench") crates else listOf(tone(it)) })
    override fun label(t: Thing, map: Boolean): String = if (t.tower != null) t.sign else if (t.kind == "gate") (if (map && area !== world) t.sign else "") else if (map) (if (t.kind == "bench" && worst(crates) > 0) late.text.toString() else "") else if (test != null || view.stroll || t === view.focus) "" else about(t).let { if (it.length > 20) it.take(19).trim() + "…" else it }

    // ---- pictures

    private val pics = object : LruCache<String, Pic>(96 * 1024) { override fun sizeOf(k: String, v: Pic) = v.b.allocationByteCount / 1024 + 1 }
    private val asked = HashSet<String>()
    override fun picture(src: String): Pic? {
        pics.get(src)?.let { return it }
        if (src.isNotEmpty() && asked.add(src)) reader.execute {
            val p = runCatching { when {
                src == "hills" -> Pic(hills(), false); src == "sample" -> Pic(small(hills()), true)
                src.startsWith(Folders.FILE) -> Pic(small(decode(ImageDecoder.createSource(File(src.removePrefix(Folders.FILE))), 400)), true)
                else -> PalaceFile.picture(this, src).let { f -> Pic(BitmapFactory.decodeFile(f.path)!!, f.inputStream().use { it.read() } == 0x89) }
            } }.getOrNull()
            // One that can't be read is not asked for again.
            main.post { if (p != null) { pics.put(src, p); asked -= src; view.wake() } }
        }
        return null
    }
    private fun decode(s: ImageDecoder.Source, longest: Int) = ImageDecoder.decodeBitmap(s) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val k = longest.toFloat() / max(info.size.width, info.size.height); if (k < 1) d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1)) }
    /** For a stand: small, cropped to fit and in a few shades of green. */
    private fun small(b: Bitmap): Bitmap {
        val w = 192; val h = 148; val o = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val k = max(w / b.width.toFloat(), h / b.height.toFloat()); val pen = Paint(Paint.FILTER_BITMAP_FLAG)
        Canvas(o).run { drawColor(Color.BLACK); translate((w - b.width * k) / 2, (h - b.height * k) / 2); scale(k, k); drawBitmap(b, 0f, 0f, pen) }
        val p = IntArray(w * h); o.getPixels(p, 0, w, 0, 0, w, h)
        for (i in p.indices) { val c = p[i]; val l = ((.3f * Color.red(c) + .59f * Color.green(c) + .11f * Color.blue(c)) / 28).roundToInt() * 28; p[i] = Color.rgb(if (l > 225) 160 else 0, min(255, (l * .92f).toInt()), (l * .3f).toInt()) }
        o.setPixels(p, 0, w, 0, 0, w, h); return o
    }
    /** For a wall: its colour is taken out before it is kept. */
    private fun grey(b: Bitmap): Bitmap = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { o -> Canvas(o).run { drawColor(Color.BLACK); drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }) } }
    /** The sample: ridges under a low sun. Made here, so it is nobody's photo. */
    private fun hills(): Bitmap {
        val w = 640; val h = 270; val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val d = Dice("hills")
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF202020.toInt(), 0xFFB0B0B0.toInt(), Shader.TileMode.CLAMP); c.drawPaint(p); p.shader = null; p.color = 0xFFF0F0F0.toInt(); c.drawCircle(440f, 128f, 34f, p)
        for (k in 0..4) { val g = 130 - k * 26; p.color = Color.rgb(g, g, g); val path = Path().apply { moveTo(0f, h.toFloat()) }; val q = d.next() * 6; for (x in 0..w step 8) path.lineTo(x.toFloat(), 130f + k * 28 - 26 * sin(x / (90f - k * 9) + q) - 12 * sin(x / 31f + q * 2)); path.lineTo(w.toFloat(), h.toFloat()); path.close(); c.drawPath(path, p) }
        return b
    }

    /** What to do with the picture or file that is picked, and what to say if it can't be read. */
    private var chosen: ((Bitmap) -> Unit)? = null
    private fun choose(then: (Bitmap) -> Unit) { chosen = then; @Suppress("DEPRECATION") try { startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), PICTURE) } catch (e: Exception) { show("Could not open the photo picker.") } }
    private fun pick(i: Intent, code: Int) { @Suppress("DEPRECATION") try { startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code) } catch (e: Exception) { show("Could not open the file picker.") } }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, i: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(code, result, i); val uri = i?.data; if (result != RESULT_OK || uri == null) return
        when (code) {
            PICTURE -> { val then = chosen ?: return; chosen = null; useImage(uri, then) }
            LOAD -> load(uri)
            NEW, KEEP -> if (runCatching { PalaceSync.use(this, uri) }.isSuccess) backup() else show("That app does not let its files be kept open. Try another place.", row("back" to { backup() }))
        }
    }
    fun useImage(uri: Uri, then: (Bitmap) -> Unit) = later({ decode(ImageDecoder.createSource(contentResolver, uri), 800) }) { b -> if (b == null) show("That picture could not be read.", row("back" to { hello() })) else then(b) }

    private var asking = 0
    /** Works something out in the background. Only the latest answer is used. */
    private fun <T> later(f: () -> T, then: (T?) -> Unit) { val n = ++asking; reader.execute { val r = runCatching(f).getOrNull(); main.post { if (n == asking && !isDestroyed) then(r) } } }

    // ---- opening things

    private fun open(t: Thing) {
        view.focus = t
        when (t.kind) { "bench" -> { bench(t); return }; "folder" -> { tower(t); return }; "file" -> { fileBox(t); return }; "more" -> { listFolder(t.folder!!); return }; "lift" -> { lift(t); return } }
        val i = note(t); val today = LocalDate.now(); val strong = listOf("fading", "faint", "clear", "strong")[t.s.coerceIn(0, 3)]
        val l = ArrayList<View>(); l += title(if (t.kind in listOf("streak", "task")) name(t) else "${name(t)}, $strong ${"#".repeat(t.s)}${".".repeat(3 - t.s)}" + if (i != null) ", your ${if (i.note) "note" else "task"}" else ""); l += big(about(t))
        if (t.kind == "streak" && i != null) { val s = Streak.of(i, today); if (s != null) l += text("best ${s.best}. It grows with every one in a row.", DIM); l += row((if (i.ticked(today)) "not done" else "done") to { tick(i); open(t) }, "remove" to { remove(t) }, "close" to closed()); show(*l.toTypedArray()); return }
        if (t.url.isNotEmpty()) l += row("open the link" to { start(Intent(Intent.ACTION_VIEW, Uri.parse(t.url))) })
        if (i != null && !i.note) l += row((if (i.ticked(today)) "not done" else "done") to { tick(i); open(t) })
        if (t.kind == "photo") l += amount("smaller", "size ${(t.k * 100).roundToInt()}%", "bigger") { n -> t.k = ((t.k * 100).roundToInt() + n * 20).coerceIn(60, 160) / 100f; save(); open(t) }
        l += row("edit" to { edit(t) }, "move" to { t.held = true; view.held = t; view.wake(); show("Tap the floor where the ${name(t)} should stand.", row("cancel" to { drop(); hello() })) }, "remove" to { remove(t) }, "close" to closed())
        show(*l.toTypedArray())
    }

    private fun edit(t: Thing) {
        val i = note(t); if (t.of.isNotEmpty() && i == null) { show("What it held was deleted from your notes.", row("remove the ${name(t)}" to { remove(t) }, "close" to closed())); return }
        val box = field("what to remember", words(t), 2); val day = if (i != null && !i.note) field("when, such as fri 2pm or every fri. Empty leaves it") else null; val l = ArrayList<View>()
        l += title(if (i != null) "edit your ${if (i.note) "note" else "task"}. It changes everywhere" else "edit ${name(t)}")
        if (t.kind == "photo") l += row("a different photo" to { choose { b -> t.img = PalaceFile.add(this, small(b), false); save(); open(t) } })
        l += box; day?.let { l += it }
        l += row("save" to { val s = box.text.toString().trim(); hideKeyboard()
            if (i == null) { if (s.isNotEmpty()) { t.text = s; save() }; open(t) } else if (retime(i, s, day?.text.toString())) open(t) }, "cancel" to { hideKeyboard(); open(t) })
        show(*l.toTypedArray())
    }
    /** Changes a real note or task. False if the day could not be read. */
    private fun retime(i: Item, s: String, day: String): Boolean {
        val d = day.trim().takeIf { it.isNotEmpty() && it != "null" }; val p = d?.let { Plan.typed(it, LocalDateTime.now()) }
        if (d != null && p == null) { android.widget.Toast.makeText(this, "Not a day: $d. Try fri 2pm", android.widget.Toast.LENGTH_SHORT).show(); return false }
        if (s.isNotEmpty() && s != i.text) book.edit(i.id, s); if (p != null) book.plan(i.id, p.due, p.repeat); tasks(); return true
    }
    private fun remove(t: Thing) {
        world.things -= t; if (t.kind == "streak") world.cut += t.of; view.focus = null; save()
        undo = { world.things += t; world.cut -= t.of; save(); open(t) }
        show("Removed the ${name(t)}." + if (note(t) != null) " What it held is still in your ${if (note(t)!!.note) "notes" else "tasks"}." else "", row("undo" to { back1() }, "close" to closed()))
    }
    private fun back1() { val u = undo; undo = null; if (u != null) u() else show("Nothing to undo.") }

    private fun bench(t: Thing?) {
        t?.let { view.focus = it }; val today = LocalDate.now(); val l = ArrayList<View>(); val ticked = book.tasks.filter { it.ticked(today) }
        l += title("bench: ${Folders.many(open.size, "open task")}, one crate each")
        for (i in open + ticked) l += line(i) { bench(t) }
        l += row("add a task" to { task(null) { bench(t) } }, "close" to closed()); show(*l.toTypedArray())
    }
    /** A task to tick, with its words to change it. */
    private fun line(i: Item, again: () -> Unit) = LinearLayout(this).apply {
        val done = i.ticked(LocalDate.now()); val c = if (done) DIM else TONES[toneOf(i)]; gravity = Gravity.CENTER_VERTICAL
        addView(button(if (done) "[x]" else "[ ]") { tick(i); again() }.apply { setTextColor(c); contentDescription = (if (done) "untick " else "tick ") + i.text; minWidth = dp(48) })
        addView(button(said(i)) { task(i, again) }.apply { setTextColor(c); gravity = Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }
    private fun task(i: Item?, after: () -> Unit) {
        if (i == null) { lateinit var box: EditText; val ok = { if (add(box.text.toString()) != null || box.text.isBlank()) { hideKeyboard(); after() } }; box = field("new task, such as order plate fri", done = ok); show(box, row("add" to ok, "cancel" to { hideKeyboard(); after() })); focus(box); return }
        val box = field("task", i.text); val day = field("when, such as fri 2pm or every fri. Empty leaves it")
        show(title("a task"), box, day, row("save" to { hideKeyboard(); if (retime(i, box.text.toString().trim(), day.text.toString())) after() }, "cancel" to { hideKeyboard(); after() }))
    }
    /** Adds a real task, read the same way as on the home screen, and gives back its id. */
    private fun add(s: String): String? { if (s.isBlank()) return null; val p = Plan.split(s.trim(), LocalDateTime.now()); return book.add(false, listOf(p))[0].also { tasks() } }
    private fun focus(b: EditText) { b.requestFocus(); b.postDelayed({ getSystemService(InputMethodManager::class.java).showSoftInput(b, 0) }, 60) }

    /** Everything in the palace, to browse or to tick. */
    private fun list(kind: String = "all") {
        val l = ArrayList<View>(); l += strip(listOf("all", "note", "task", "photo", "link", "word", "plant").map { k -> k to { list(k) } }, kind)
        fun walk(t: Thing) = off { if (area === world) goTo(t) else toPalace { goTo(t) } }
        fun sort(t: Thing) = if (t.kind == "streak") "plant" else note(t)?.let { if (it.note) "note" else "task" } ?: t.kind.takeIf { it in listOf("photo", "link", "word") } ?: "note"
        for (t in world.things) if (t.kind !in listOf("bench", "gate") && (kind == "all" || sort(t) == kind)) l += row(if (t.mark.isEmpty()) name(t) else t.mark, about(t)) { walk(t) }.apply { tone(t).let { if (it > 0) (getChildAt(1) as TextView).setTextColor(TONES[it]) } }
        if (kind == "task") for (i in open) if (world.things.none { it.of == i.id }) l += line(i) { list(kind) }
        if (l.size == 1) l += text("None yet.", DIM); show(*l.toTypedArray())
    }

    // ---- adding to the palace

    private var shape = "anvil"; private var sort = "note"
    private fun palaceOnly(): Boolean { if (area === world) return false; show("That works in the palace. This part only shows your files.", row("back to the palace" to { toPalace() }, "stay" to { hello() })); return true }
    private fun placer(text: String = "") {
        if (palaceOnly()) return; if (room() == null) { show("Step into a room first. Nothing stands in a corridor."); return }
        val hints = linkedMapOf("note" to "what to remember", "task" to "what to do, such as order plate fri", "photo" to "what the photo should remind you of", "link" to "https://... and what it is", "word" to "word = meaning"); val l = ArrayList<View>(); lateinit var box: EditText
        l += strip((hints.keys.toList() + listOf("mine", "wall")).map { k -> k to { if (k == "wall") waller() else if (k == "mine") mine() else { sort = k; shape = mapOf("word" to "stone", "photo" to "frame", "task" to "crate")[k] ?: shape; placer(box.text.toString()) } } }, sort)
        if (sort !in listOf("photo", "word")) l += shapes { shape = it }
        box = field(hints[sort]!!, text, 2); l += box
        fun go(img: Bitmap? = null) { val s = box.text.toString().trim(); if (s.isEmpty()) { focus(box); return }; hideKeyboard(); put(if (sort == "photo") "frame" else if (sort == "word") "stone" else shape, s, sort, img) }
        l += if (sort == "photo") row("choose the photo" to { if (box.text.isBlank()) focus(box) else choose { go(it) } }, "cancel" to closed()) else row("put it here" to { go() }, "cancel" to closed())
        show(*l.toTypedArray())
    }
    /** The things to choose from, each drawn small. */
    private fun shapes(pick: (String) -> Unit): View {
        val all = LinearLayout(this); val cells = HashMap<String, View>(); fun mark(s: String) = cells.forEach { (n, v) -> v.setBackgroundColor(if (n == s) DARK else Color.TRANSPARENT) }
        for (s in Shapes.names) all.addView(column().apply {
            gravity = Gravity.CENTER; setPadding(dp(4), dp(4), dp(4), dp(4)); contentDescription = s; addView(Thumb(context, s), LinearLayout.LayoutParams(dp(68), dp(58))); addView(text(s, FG, 12f).apply { gravity = Gravity.CENTER }); cells[s] = this; setOnClickListener { pick(s); mark(s) } })
        mark(shape); return column().apply { addView(text("Tie it to a thing. The odder, the easier to recall.", DIM, 13f)); addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(all) }) }
    }
    /** A note or task you already have, to stand in the room. */
    private fun mine() {
        if (palaceOnly()) return; val l = ArrayList<View>(); l += strip(listOf("note", "task", "photo", "link", "word").map { k -> k to { sort = k; placer() } } + listOf("mine" to { mine() }, "wall" to { waller() }), "mine"); l += shapes { shape = it }
        val all = book.notes + open; if (all.isEmpty()) l += text("You have no notes or tasks yet.", DIM)
        for (i in all.take(200)) l += row(if (i.note) "note" else "[ ]", i.text) { put(shape, "", if (i.note) "note" else "task", of = i.id) }
        show(*l.toTypedArray())
    }

    private fun put(shape: String, text: String, kind: String = "note", img: Bitmap? = null, of: String = "") {
        if (palaceOnly()) return; val r = room() ?: run { show("Step into a room first."); return }
        val (ax, az) = Plan3.ahead(view.yaw, 2.6f); val s = view.plan.spot(r, view.ex + ax, view.ez + az, me = view.ex to view.ez) ?: run { show("This room is full. Dig another one."); return }
        val url = if (of.isEmpty() && kind != "task") Regex("https://\\S+").find(text)?.value ?: "" else ""; val words = if (url.isEmpty()) text else text.replace(url, "").trim().ifEmpty { url }
        // Letters, however many bytes each takes.
        fun first(t: String, n: Int) = t.codePoints().limit(n.toLong()).toArray().let { String(it, 0, it.size) }
        val mark = if (kind == "word") first(text.split(Regex("\\s*[=:]\\s*"))[0].trim(), 5) else if (shape == "stone") (words.firstOrNull { it.code > 0x2e80 }?.toString() ?: first(words.ifEmpty { "?" }, 1)) else ""
        val held = of.ifEmpty { if (kind == "task") add(text) ?: return else "" }
        val t = Thing(World.id(), r.id, shape, if (url.isNotEmpty()) "link" else kind, if (held.isEmpty()) words else "", s.first, s.second, atan2(s.first - view.ex, view.ez - s.second), 1, mark = mark, img = if (kind == "photo") img?.let { PalaceFile.add(this, small(it), false) } ?: "sample" else "", url = url, of = held)
        t.born = SystemClock.uptimeMillis(); world.things += t; view.wantYaw = atan2(s.first - view.ex, -(s.second - view.ez)); save(); open(t); view.busy(1000)
        undo = { world.things -= t; if (kind == "task" && of.isEmpty()) { book.delete(listOf(held)); tasks() }; save(); hello() }
    }

    // ---- pictures on the walls

    private fun waller(d: Way = Way.facing(view.yaw), stay: Boolean = false) {
        if (palaceOnly()) return; val r = room() ?: run { show("Step into a room first."); return }
        if (r.open) { show("There are no walls out here, only a fence.", "Pictures go in rooms with walls."); return }
        val p = r.walls[d]; val at = if (p?.whole == true) view.lies(r, d) else null; val mid = at?.mid ?: 0f
        if (!stay) { view.wantYaw = atan2(r.x + d.dx * Size.HALF - d.dz * mid - view.ex, -(r.z + d.dz * Size.HALF + d.dx * mid - view.ez)); view.wantPitch = 0f }; view.focus = null; view.stop()
        fun set(q: Hung) { r.walls[d] = q; save(); waller(d, stay) }
        val change = { choose { b -> val src = PalaceFile.add(this, grey(b), true); picture(src); set((r.walls[d] ?: Hung(src)).copy(src = src)) } }
        val next = "next wall" to { waller(Way.entries[(d.ordinal + 1) % 4]) }; val done = "done" to closed()
        if (p == null) { show(title("The ${d.says} wall. Pictures show in green, never in full colour."), row("choose a picture" to change), row("use the sample" to { set(Hung("hills")) }, next, done)); return }
        // Size is a share of the largest that fits. One step up from that is the whole wall.
        val b = view.host(p.src); val size = if (!p.whole) 110 else p.z ?: b?.let { (min(1f, 2.9f / it.height / Place.largest(it.width, it.height, d in r.doors)) * 10).roundToInt().times(10).coerceIn(20, 100) } ?: 70
        fun nudge(i: Float, j: Float) { val q = view.lies(r, d) ?: return; val door = d in r.doors; var (k, y) = Place.settle(q.mid + i, q.high + j, q.w, q.h, door); if (i != 0f && door && abs(k - q.mid) < .01f) k = (if (i > 0) 1 else -1) * (Size.DOOR + .1f + q.w / 2); set(p.copy(x = k, y = y)) }
        val l = ArrayList<View>(); l += title("The ${d.says} wall. " + if (p.whole) "Drag the picture to move it." else "Make it smaller to move it.")
        l += amount("darker", "bright ${p.b}%", "lighter") { n -> set(p.copy(b = (p.b + n * 10).coerceIn(10, 100))) }
        l += amount("smaller", if (size > 100) "whole wall" else "size $size%", "bigger") { n -> val z = (size + n * 10).coerceIn(20, 110); set(if (z > 100) p.copy(whole = false) else p.copy(whole = true, z = z)) }
        if (p.whole) l += row("left" to { nudge(-.5f, 0f) }, "right" to { nudge(.5f, 0f) }, "up" to { nudge(0f, .3f) }, "down" to { nudge(0f, -.3f) })
        l += row("change" to change, "remove" to { r.walls.remove(d); save(); undo = { r.walls[d] = p; save(); waller(d) }; show("Took the picture down.", row("undo" to { back1() }, done)) }, next, done)
        show(*l.toTypedArray()); view.wall = d
    }
    private fun PalaceView.host(src: String) = picture(src)?.b
    override fun movedPicture(d: Way) { save(); waller(d, true) }
    override fun tappedWall(d: Way) { if (area === world && test == null) waller(d) }

    // ---- digging

    private var style = "beams"
    private fun freeWall(r: Room): Way? { val i = Way.facing(view.yaw).ordinal; return listOf(0, 1, 3, 2).map { Way.entries[(i + it) % 4] }.firstOrNull { it !in r.doors } }
    private fun digger(name: String = "") {
        if (palaceOnly()) return; val r = room() ?: run { show("Step into a room first. A new room opens off a wall."); return }
        val d = freeWall(r) ?: run { show("Every wall here has a door already. Dig from another room."); return }; view.wantYaw = d.yaw; view.wake()
        world.beside(r, d)?.let { show("Behind the ${d.says} wall is the ${it.name}.", row("open a door to it" to { dig("", d) }, "cancel" to closed())); return }
        val kinds = linkedMapOf("workshop" to "beams", "library" to "shelves", "bare" to "plain", "open air" to "open"); lateinit var box: EditText
        val go = { if (box.text.isBlank()) focus(box) else { hideKeyboard(); dig(box.text.toString(), d, style) } }; box = field("name of the room", name, done = go)
        show(title("Through the ${d.says} wall. Face another wall to dig there."), box, row(*kinds.map { (n, s) -> n to { style = s; digger(box.text.toString()) } }.toTypedArray(), on = kinds.entries.first { it.value == style }.key), row("dig ${d.says}" to go, "cancel" to closed()))
    }
    private fun dig(said: String, way: Way? = null, kind: String? = null) {
        if (palaceOnly()) return; val r = room() ?: run { show("Step into a room first."); return }; val name = said.trim().lowercase().take(18).trim()
        val d = way ?: freeWall(r) ?: run { show("Every wall here has a door already."); return }; if (d in r.doors) { show("There is a door ${d.says} already."); return }
        val made = world.beside(r, d) == null
        if (made) { if (name.isEmpty()) { digger(); return }; if (world.rooms.any { it.name == name }) { show("There is a $name already."); return } }
        val n = Plan3.dig(world, r, d, name, kind ?: Plan3.style(name)); view.show(world); val now = SystemClock.uptimeMillis(); val door = view.plan.of(r.id)!!.doors.first { it.way == d }
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) { door.into!!.let { it.born = now + 150; it.fromX = door.x; it.fromZ = door.z }; if (made) view.plan.of(n.id)!!.let { it.born = now + 800; it.fromX = door.x + d.dx * 5; it.fromZ = door.z + d.dz * 5 } }
        view.wantYaw = d.yaw; view.busy(2200); save(); tasks()
        show(if (made) "Dug the ${n.name}, ${d.says} of the ${r.name}." else "Opened a door to the ${n.name}.", row("walk in" to { go(n) }, "stay" to { hello() }))
    }

    // ---- walking

    private fun go(r: Room, then: () -> Unit = { hello() }) {
        if (room() === r) { show("You are in the ${r.name}."); return }; val p = view.plan.route(view.ex, view.ez, r.id) ?: run { show("No way there yet."); return }
        val mid = r.x to r.z; view.start(if (area.things.any { hypot(it.x - r.x, it.z - r.z) < 1 } && p.isNotEmpty()) p else p + mid, then); show("Walking to the ${r.name}.")
    }
    private fun goTo(t: Thing, then: () -> Unit = { open(t) }) {
        val r = area.room(t.room) ?: return; val p = view.plan.route(view.ex, view.ez, r.id) ?: run { show("No way there yet."); return }
        fun face(pitch: Float) { view.focus = t; view.wantYaw = atan2(t.x - view.ex, -(t.z - view.ez)); view.wantPitch = pitch; view.wake(); then() }
        if (t.kind == "gate") { view.start(p + listOf(t.x - sin(t.r) * 1.3f to t.z + cos(t.r) * 1.3f, t.x to t.z)) { through(t) }; return }
        t.stand?.let { s -> view.start(p + s) { face(.12f) }; return }
        // Stand in front of it, a little way off.
        val last = p.lastOrNull() ?: (view.ex to view.ez); val cx = if (area.street) view.ex else r.x; val cz = if (area.street) view.ez else r.z; val a = atan2(cx * .5f + last.first * .5f - t.x, cz * .5f + last.second * .5f - t.z); val far = 1.9f + view.tall(t) * .35f; var x = t.x + sin(a) * far; var z = t.z + cos(a) * far
        if (!area.street) { x = x.coerceIn(r.x - 4.4f, r.x + 4.4f); z = z.coerceIn(r.z - 4.4f, r.z + 4.4f) }
        view.start(p + (x to z)) { face(-.12f) }
    }
    override fun tapped(t: Thing) { if (test == null) goTo(t) }
    override fun tappedFloor(x: Float, z: Float) {
        val t = view.held
        if (t != null) { val r = view.plan.at(x, z, .4f)?.room; val at = r?.let { view.plan.spot(it, x, z, t) }; if (at == null) { show("Tap the floor of a room."); return }; t.x = at.first; t.z = at.second; t.room = r.id; drop(); save(); open(t); return }
        if (test == null) { view.focus = null; hello() }; view.start(listOf(x to z)) { if (test == null) hello() }
    }
    override fun touched(): Boolean { if (leaving) return true; view.fall?.let { it.skip(); return true }; if (halt()) return true; if (keyboard) hideKeyboard(); return false }
    override fun steered(on: Boolean) {
        if (on) { if (view.fall != null) return; halt(); if (view.map) { view.closeMap { hello() }; return }; if (keyboard) hideKeyboard(); if (test != null || view.focus != null || view.walking || view.held != null) { drop(); hello() } }
        else if (test == null && !view.travelling && atRest) hello()
    }
    override fun settled() {}
    private fun front() { val t = view.inFront(); if (t == null) show("Nothing in front of you.") else goTo(t) }

    // ---- from above

    private fun off(then: () -> Unit) { if (view.map) view.closeMap(then) else then() }
    override fun tappedMap(t: Thing?, r: Room?) = view.closeMap { if (t != null) goTo(t) else if (r != null && area.rooms.size > 1) go(r) else hello() }
    private fun map() {
        if (view.map) { view.closeMap { hello() }; return }
        drop(); view.openMap(); show("From above. Tap a room or a thing to walk there.", "Drag to turn it round. Tap map again to come down.",
            row("wander" to { off { wander() } }, if (area === world) "files" to { off { visit(null) } } else "palace" to { off { toPalace() } }, "backup" to { off { backup() } }))
    }

    // ---- recall: walk the route and say what each thing holds

    private class Test(val l: List<Thing>) { var i = -1; var knew = 0 }
    private var test: Test? = null
    private fun recall() {
        if (palaceOnly()) return; val order = ArrayList<Thing>(); val from = room() ?: world.rooms[0]; val seen = hashSetOf(from); val q = ArrayDeque(listOf(from))
        while (q.isNotEmpty()) { val r = q.removeFirst(); order += world.things.filter { it.room == r.id && it.kind !in listOf("bench", "streak", "task", "gate") }; for (d in r.doors) world.beside(r, d)?.let { if (seen.add(it)) q += it } }
        if (order.isEmpty()) { show("Nothing to recall yet. Place something first."); return }; test = Test(order); ask()
    }
    private fun ask() {
        val t = test ?: return
        if (++t.i >= t.l.size) { test = null; view.focus = null; save(); show("You recalled ${t.knew} of ${t.l.size}.", if (t.knew < t.l.size) "The ones you missed are drawn with broken lines until you recall them again." else "Every line is solid."); return }
        val o = t.l[t.i]; val n = "${t.i + 1} of ${t.l.size}"; val stop = "stop" to { drop(); hello() }; show("$n: walking to the ${o.shape}.", row(stop))
        goTo(o) { if (test === t) show(title(n), big("What does the ${o.shape} hold?"), row("show" to {
            fun mark(knew: Boolean) { o.s = if (knew) min(3, o.s + 1) else 0; if (knew) t.knew++; save(); ask() }
            show(title(o.shape), big(words(o)), row("knew it" to { mark(true) }, "forgot" to { mark(false) }, stop))
        }, stop)) }
    }

    // ---- wander: a slow stroll with nothing on the screen but the palace

    private fun wander() {
        drop(); val r0 = room(); if (r0 == null) { go(area.rooms[0]) { wander() }; return }; view.stroll = true; controls(false); above(); var up = view.ez > 0; hideKeyboard()
        fun next() {
            if (!view.stroll) return; fun chance() = Math.random().toFloat()
            if (area.street) { val l = area.streetZ - 5; view.start(listOf((chance() - .5f) * 4 to if (up) -l else l)) { next() }; up = !up; return }
            val r = room() ?: area.rooms[0]; val ways = r.doors.mapNotNull { area.beside(r, it) }; val a = chance() * 6.28f; val to = if (chance() < .45f && ways.isNotEmpty()) ways.random() else null
            if (to != null) view.start(view.plan.route(view.ex, view.ez, to.id).orEmpty() + (to.x + sin(a) * 1.5f to to.z + cos(a) * 1.5f)) { next() } else view.start(listOf(r.x + sin(a) * 2.6f to r.z + cos(a) * 2.6f)) { next() }
        }
        next()
    }
    private fun halt(): Boolean { if (!view.stroll) return false; view.stroll = false; view.stop(); controls(true); above(); hello(); return true }

    // ---- the street of folders

    private val files get() = Environment.getExternalStorageDirectory()
    private fun allowed(): Boolean {
        if (Environment.isExternalStorageManager(files)) return true
        show("Your folders need All files access. Android only shows them to an app with that.", row("tap to allow" to { if (!start(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")), true)) start(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }, "not now" to { hello() })); return false
    }
    override fun through(t: Thing) { when {
        t.tower?.shut == true -> open(t)
        t.folder != null -> visit(t.folder!!.at)
        t.sign == "files" || t.sign == "street" -> visit(null)
        else -> toPalace() } }

    private fun toPalace(then: () -> Unit = { hello() }) {
        if (area === world) { then(); return }; val g = world.things.first { it.kind == "gate" }; val dx = -sin(g.r); val dz = cos(g.r)
        show("Back to the palace."); tasks(); view.travel(world, Spot(g.x + dx * 1.7f, g.z + dz * 1.7f, atan2(dx, -dz)), end = then)
    }
    /** Goes to a folder: on foot if it is on this floor, and otherwise by the lift or the street. Null is the street itself. The folders are read again each time. */
    private fun visit(to: File?, then: () -> Unit = { hello() }) {
        if (!allowed()) return; if (view.travelling) return; if (area === world) remember(); show("Reading folders...")
        later({ (Folder(files, null).to(to ?: files) ?: error("gone")).let { n -> n to Folders.area(n.chain.firstOrNull { it.locked }?.up ?: n) } }) { got ->
            if (got == null) { show("That folder could not be read."); return@later }
            val (n, a) = got; val now = area as? FileArea; val shut = n.chain.firstOrNull { it.locked }
            fun arrive() { val r = area.rooms.firstOrNull { it.folder == n && !it.landing }; if (shut != null) show("${shut.name} is locked.", "Android shuts apps out of it.") else if (r != null && r !== room()) go(r, then) else then() }
            if (now != null && now.top == a.top && now.b == a.b && now.i == a.i) { arrive(); return@later }
            if (now == null && !a.street) { view.travel(a, a.at) { arrive() }; return@later }
            val lift = if (now?.b != null && now.b == a.b) (a.i - now.i).coerceIn(-1, 1) else 0
            val at = a.things.firstOrNull { a.street && it.folder != null && it.folder == now?.b && it.tower != null }?.let { t -> val left = t.x < 0; Spot(if (left) -2f else 2f, t.z, if (left) 1.57f else -1.57f) } ?: a.at
            val b = a.b?.let { b -> area.things.firstOrNull { area.street && it.tower != null && it.folder == b } }
            show(if (a.street) "To the street of folders." else "To ${a.top.name}.")
            if (b != null) view.start(listOf(0f to b.z, b.door!!.first to b.z)) { view.travel(a, at) { arrive() } } else view.travel(a, at, lift) { arrive() }
        }
    }

    private fun tower(t: Thing) {
        val n = t.folder!!; if (n.locked) { show("${n.name} is locked.", "Android shuts apps out of it.", row("close" to closed())); return }
        show(title(n.path), big("${Folders.many(n.dirs.size + 1, "floor")}, ${Folders.many(n.files.size, "file")} on the ground floor"), row("go in" to { visit(n.at) }, "close" to closed()))
    }
    private fun lift(t: Thing) {
        val a = area as FileArea; val b = a.b!!; val l = ArrayList<View>(); l += title("lift")
        for (k in b.dirs.size downTo 0) l += row("$k", if (k == 0) "${b.name}, its own files" else b.dirs[k - 1].name, k == a.i) { if (k == a.i && k == 0) hello() else visit((if (k == 0) b else b.dirs[k - 1]).at) }
        l += row("close" to closed()); show(*l.toTypedArray())
    }
    /** What a folder holds, as a list. */
    private fun listFolder(n: Folder = room()?.folder ?: (area as FileArea).top) {
        val l = ArrayList<View>(); l += title(n.path); if (n.up != null) l += row("..", "up") { off { visit(n.up.at) } }
        for (d in n.dirs) l += row("${d.name}/") { off { visit(d.at) } }
        for (f in n.files.take(200)) l += row(f.name, Folders.look(f).second) { off { openFile(f) } }
        if (n.files.size > 200) l += text("and ${n.files.size - 200} more. Type find and part of a name.", DIM); if (n.dirs.isEmpty() && n.files.isEmpty()) l += text("Nothing in it.", DIM); show(*l.toTypedArray())
    }
    private fun fileBox(t: Thing) { val f = t.file!!; show(title("${Folders.look(f).second}, ${PalaceFile.size(f.length())}, ${PalaceFile.date(f.lastModified())}"), big(f.name), row("open" to { openFile(f) }, "close" to closed())) }
    /** In its own app. Android's list of files gives the address that another app may open. */
    private fun openFile(f: File) {
        later({ val base = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL); contentResolver.query(base, arrayOf(MediaStore.Files.FileColumns._ID), "${MediaStore.Files.FileColumns.DATA} = ?", arrayOf(f.path), null)?.use { if (it.moveToFirst()) ContentUris.withAppendedId(base, it.getLong(0)) else null } }) { uri ->
            val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
            fun go(u: Uri?) { if (u == null || !start(Intent(Intent.ACTION_VIEW).setDataAndType(u, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), true)) show("${f.name} could not be opened.", "Nothing on this phone opens it, or Android doesn't know the file yet.") }
            if (uri != null) go(uri) else MediaScannerConnection.scanFile(this, arrayOf(f.path), null) { _, u -> main.post { if (!isDestroyed) go(u) } }
        }
    }
    private fun cd(to: String) {
        if (!allowed()) return; val s = to.trim().removeSuffix("/"); val from = if (s.startsWith("~") || s.startsWith("/") || s.isEmpty() || area === world) files else (room()?.folder ?: (area as FileArea).top).at
        later({ Folder(files, null).let { r -> r.to(from) ?: r }.find(s.removePrefix("~").split('/').filter { it.isNotEmpty() }).also { it.first.dirs } }) { got ->
            if (got == null) show("That folder could not be read.") else if (got.second != null) show("No folder ${got.second} in ${got.first.name}.", "There is: " + got.first.dirs.joinToString(", ") { it.name }.ifEmpty { "none" }) else visit(got.first.at) }
    }
    /** Files whose name has these words, newest first. */
    private fun findFile(q: String) {
        if (!allowed()) return; show("Looking for $q...")
        later({ val l = ArrayList<File>(); val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(MediaStore.Files.FileColumns.DATA), "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? ESCAPE '\\'", arrayOf(like), "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")?.use { while (it.moveToNext() && l.size < 30) l += File(it.getString(0) ?: continue) }; l }) { l ->
            if (l.isNullOrEmpty()) show(if (l == null) "Files could not be searched." else "Nothing about $q.") else show(title("files with $q"), *l.map { f -> row(f.name, f.parentFile?.name.orEmpty()) { off { val d = if (f.isDirectory) f else f.parentFile!!; visit(d) { area.things.firstOrNull { it.file == f }?.let { goTo(it) } ?: if (f.isDirectory) hello() else openFile(f) } } } }.toTypedArray())
        }
    }
    private fun start(i: Intent, quiet: Boolean = false): Boolean = try { startActivity(i); true } catch (e: Exception) { if (!quiet) show("Nothing on this phone can do that."); false }

    // ---- the file for elsewhere

    private fun backup() {
        val s = PalaceSync.status(this); val l = ArrayList<View>(); l += title("backup: ${PalaceFile.inside(world)}")
        l += text(s ?: "Keep a copy in a file, such as in a Filen folder. It saves itself when you leave. In the next screen, pick the cloud drive from its menu.", if (s != null && (store.palaceError.isNotEmpty() || store.palaceOther)) WARN else DIM)
        if (store.palaceOther) l += row("load that one" to { load(Uri.parse(store.palaceFile), true) }, "write over it" to { store.palaceOther = false; PalaceSync.use(this, Uri.parse(store.palaceFile), true); backup() })
        if (s != null) l += if (store.palaceOther) row("stop using it" to { PalaceSync.forget(this); backup() }) else row("save now" to { store.palaceDirty = true; PalaceFile.save(this, world); PalaceSync.check(this) }, "stop using it" to { PalaceSync.forget(this); backup() })
        l += row("new file") { pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, PalaceFile.NAME), NEW) }
        l += row("use one I already have") { pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), KEEP) }
        l += row("load a palace", "from a file, once") { pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), LOAD) }
        l += row("done" to closed()); show(*l.toTypedArray()); backupShown = true
    }
    /** Reads a file and says what is in it. Nothing changes until you agree. [kept] is true for the file that is kept up to date. */
    fun load(uri: Uri, kept: Boolean = false) {
        show("Reading the file...")
        later({ try { PalaceSync.read(this, uri) to "" } catch (e: NotOurs) { null to e.message!! } }) { got ->
            val r = got?.first ?: run { show("That palace could not be loaded" + (got?.second?.let { ": $it." } ?: ".") + " Nothing was changed.", row("back" to { if (broken) unreadable() else backup() })); return@later }
            show("From ${PalaceFile.date(r.saved)}: ${PalaceFile.inside(r.palace)}.", "Loading it replaces the palace on this phone." + if (r.theirs) " Its sample tasks and plants are left out, because your real ones take their place." else "",
                row("replace" to {
                    val old = if (broken) null else world; if (old != null) { remember(false); PalaceFile.keep(this, old) } else PalaceFile.aside(this); broken = false
                    fun swap(w: World) { world = w; drop(); if (view.map) view.land(); view.show(w, w.at); save(); tasks() }
                    swap(r.palace); if (kept) { store.palaceOther = false; PalaceSync.use(this, uri, true) }
                    undo = old?.let { o -> { swap(o); hello() } }; if (old != null) show("Loaded: ${PalaceFile.inside(world)}.", row("undo" to { back1() }, "done" to closed())) else show("Loaded: ${PalaceFile.inside(world)}.", row("done" to closed()))
                }, "cancel" to { if (broken) unreadable() else backup() }))
        }
    }

    // ---- commands

    fun run(q: String) {
        val w = q.trim().split(Regex("\\s+")); val c = w[0].lowercase(); val rest = w.drop(1).joinToString(" "); if (c.isEmpty() || view.travelling || view.fall != null || leaving) return
        if (broken && c != "leave") { unreadable(); return }
        if (view.map && c != "map") view.land(); halt(); if (c != "recall") test = null; view.held?.held = false; view.held = null; val inPalace = area === world
        fun named(s: String) = area.rooms.filter { !it.landing && !area.street }.let { l -> l.firstOrNull { it.name == s } ?: l.firstOrNull { it.name.startsWith(s) } }
        fun look(s: String, l: List<Thing> = area.things) = l.firstOrNull { (about(it) + " " + it.shape + " " + it.mark).lowercase().contains(s) }
        when (c) {
            "help", "?" -> show(HELP)
            "go" -> { val s = rest.lowercase().removePrefix("to ").removePrefix("the "); val r = if (s.isEmpty()) null else named(s); val t = if (s.isEmpty() || r != null) null else look(s); val all = area.rooms.filter { !it.landing }.take(20).joinToString(", ") { it.name }; if (r != null) go(r) else if (t != null) goTo(t) else show(if (s.isEmpty()) "Go where? $all." else "No $s here. There is: $all.") }
            "place" -> { val s = w.getOrNull(1)?.lowercase()?.takeIf { it in Shapes.names }; val t = if (s != null) w.drop(2).joinToString(" ") else rest; if (s != null) shape = s; if (sort !in listOf("note", "link")) sort = "note"; if (s != null && t.isNotEmpty()) put(s, t) else placer(t) }
            "dig" -> { val d = Way.entries.firstOrNull { it.says == w.getOrNull(1)?.lowercase() }; val n = w.drop(2).joinToString(" "); if (d != null) { if (n.isNotEmpty() || room()?.let { world.beside(it, d) } != null) dig(n, d) else show("Say what to call it, such as: dig ${d.says} kitchen") } else if (rest.isNotEmpty()) dig(rest) else digger() }
            "wall" -> { val n = rest.removeSuffix("%").toIntOrNull(); val d = Way.facing(view.yaw); val r = room(); val p = r?.walls?.get(d); if (inPalace && n != null && n in 10..100 && p != null) { r.walls[d] = p.copy(b = n); save() }; waller() }
            "backup", "save", "load" -> backup()
            "files" -> if (inPalace) visit(null) else cd("~")
            "palace" -> toPalace()
            "ls" -> if (inPalace) list() else listFolder()
            "cd" -> if (rest.isEmpty()) visit(null) else cd(rest)
            "list" -> if (inPalace || rest.isNotEmpty()) list(rest.lowercase().removeSuffix("s").let { if (it == "streak") "plant" else if (it in listOf("note", "task", "photo", "link", "word", "plant")) it else "all" }) else listFolder()
            "notes" -> list("note"); "tasks" -> list("task")
            "task" -> if (rest.isEmpty()) task(null) { hello() } else { add(rest); show("On the bench. ${Folders.many(open.size, "open task")}.") }
            "note" -> if (rest.isEmpty()) { sort = "note"; placer() } else { val id = book.add(true, listOf(Plan(rest, null, null)))[0]; tasks(); show("Saved to your notes.", row("place it here" to { put(shape, "", "note", of = id) }, "close" to closed())) }
            "find" -> { val s = rest.lowercase(); val t = if (s.isEmpty()) null else look(s, world.things.filter { it.kind !in listOf("gate", "bench") }); if (s.isEmpty()) show("Find what?") else if (t != null && inPalace) { show("Walking to the ${name(t)}."); goTo(t) } else if (inPalace && !Environment.isExternalStorageManager(files)) show("Nothing about $rest.") else findFile(rest) }
            "map" -> map()
            "recall" -> recall()
            "wander" -> wander()
            "look" -> if (!inPalace) listFolder() else room().let { r -> if (r == null) hello() else show(r.name, *world.things.filter { it.room == r.id }.map { t -> row(name(t), if (t.kind == "gate") t.text else about(t)) { if (t.kind == "gate") goTo(t) else goTo(t) } }.toTypedArray()) }
            "undo" -> back1()
            "rename" -> { val r = room(); val n = rest.lowercase().take(18).trim(); if (!palaceOnly()) { if (r == null || n.isEmpty()) show("Rename the room you are in, such as: rename shed") else if (world.rooms.any { it !== r && it.name == n }) show("There is a $n already.") else { r.name = n; view.show(world); save(); hello() } } }
            "time" -> { val h = rest.replace(':', '.').toFloatOrNull()?.takeIf { it in 0f..24f }; view.hour = h?.let { it % 24 }; show(if (h == null) "The sky follows the clock." else "The sky is set to $rest. Type time to go back to the clock.") }
            "stats" -> show("${view.lines} lines in this view, ${"%.1f".format(view.ms)} ms to draw it.", "${view.pictures} pictures drawn since you came. While nothing moves, none are.")
            "leave", "exit" -> leave()
            else -> { val s = q.trim().lowercase(); val r = named(s); if (r != null) go(r) else show("$c: not found. Try help.") }
        }
    }

    // ---- the way out

    private fun leave() {
        if (leaving) return; halt(); drop(); hideKeyboard(); if (view.map) view.land(); remember(); PalaceSync.save(this); leaving = true
        val l = Letters.last
        if (l == null || fold != null || area !== world || view.travelling || !android.animation.ValueAnimator.areAnimatorsEnabled()) { finish(); return }
        controls(false); view.fall = Fall(view, l, true) { finish() }; view.wake()
    }

    companion object {
        /** A page to show straight away. */
        const val PAGE = "page"
        private const val PICTURE = 1; private const val LOAD = 2; private const val NEW = 3; private const val KEEP = 4
        private const val QUIET = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        val HELP = """
            go <room>            walk there
            place <thing> <text> tie a memory to a thing
            dig <name>           open the wall you face
            wall                 a picture on the wall you face
            wall 10 to wall 100  how bright it is
            find <words>         a memory, or a file
            list                 notes, tasks and the rest
            recall               test yourself
            wander               a slow stroll, tap to stop
            map, look, undo
            task <text> fri      adds a real task
            note <text>          adds a real note
            rename <name>        this room
            files                the street of folders
            ls, cd <folder>, cd ..
            backup               its file, or load one
            time 21              try another sky
            stats                what drawing it costs
            leave                back to the home screen
        """.trimIndent()
    }
}

/** One of the things, drawn small to choose from. */
@android.annotation.SuppressLint("ViewConstructor")
class Thumb(c: android.content.Context, private val shape: String) : View(c) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = FG; style = Paint.Style.STROKE; strokeWidth = resources.displayMetrics.density; strokeJoin = Paint.Join.ROUND }
    private val black = Paint().apply { color = Color.BLACK }
    override fun onDraw(g: Canvas) {
        val a = .6f; val k = height / 58f
        fun x(p: FloatArray, i: Int) = width / 2f + (p[i] * cos(a) - p[i + 2] * sin(a)) * 23 * k
        fun y(p: FloatArray, i: Int) = (49 - p[i + 1] * 22 + (p[i] * sin(a) + p[i + 2] * cos(a)) * 6) * k
        val vx = sin(a); val vy = .3f; val vz = cos(a); val path = Path()
        for (p in Shapes.of(shape).sortedBy { it.cx * vx + it.cy * vy + it.cz * vz }) {
            for (s in p.sides) { if (!s.both && s.nx * vx + s.ny * vy + s.nz * vz <= 0) continue; path.rewind(); for (i in s.p.indices step 3) if (i == 0) path.moveTo(x(s.p, 0), y(s.p, 0)) else path.lineTo(x(s.p, i), y(s.p, i)); path.close(); g.drawPath(path, black); g.drawPath(path, pen) }
            for (i in p.lines.indices step 6) g.drawLine(x(p.lines, i), y(p.lines, i), x(p.lines, i + 3), y(p.lines, i + 3), pen)
        }
    }
}
