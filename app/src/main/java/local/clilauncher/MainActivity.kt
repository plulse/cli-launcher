package local.clilauncher

import android.Manifest
import android.app.Activity
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Environment
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import androidx.core.util.Consumer
import androidx.window.java.layout.WindowInfoTrackerCallbackAdapter
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import java.text.SimpleDateFormat
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

open class MainActivity : Activity() {
    /** True where only the prompt shows, over another app. What needs the home screen is passed on to it. */
    protected open val floating get() = false
    private lateinit var store: Store
    lateinit var apps: Apps private set
    private lateinit var drawer: Drawer
    private lateinit var home: ScrollView
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var battery: TextView
    private lateinit var bar: Bar
    private lateinit var phonePower: LinearLayout
    private lateinit var gearPower: LinearLayout
    private lateinit var timerBox: Panel
    private lateinit var gears: Gears
    private lateinit var timer: TextView
    private lateinit var notes: LinearLayout
    private lateinit var favourites: LinearLayout
    private lateinit var anki: AnkiPage
    private lateinit var pages: Pages
    private lateinit var out: LinearLayout
    private lateinit var outScroll: ScrollView
    private lateinit var hits: LinearLayout
    private lateinit var prompt: EditText
    private lateinit var wipe: TextView
    private lateinit var mark: TextView
    private lateinit var appsButton: TextView
    private lateinit var middle: List<TextView>
    private val main = Handler(Looper.getMainLooper())
    private val history = ArrayList<String>()
    private var at = 0
    private var afterPermission: (() -> Unit)? = null
    private var swipeFrom = -1f
    private var resumed = false
    private var minute = 0L
    private lateinit var picture: ImageView
    private lateinit var lower: LinearLayout
    private val panels = ArrayList<Panel>()
    private lateinit var sides: Sides
    private lateinit var notesSide: NotesSide
    private lateinit var widgetSide: WidgetSide
    val sideOpen get() = when (sides.open) { null -> null; notesSide -> "notes"; else -> "widgets" }
    private lateinit var desk: LinearLayout
    private lateinit var deskTop: FrameLayout
    private lateinit var deskOwn: List<View>
    private lateinit var deskClock: TextView
    private lateinit var deskDate: TextView
    private lateinit var deskTimer: TextView
    private lateinit var deskTitle: TextView
    private lateinit var deskPlay: TextView
    private lateinit var deskNotes: LinearLayout
    private lateinit var music: Music
    private var fold: Rect? = null
    private var deskByHand = false
    private var charging = false
    private var showing: String? = null
    val deskOpen get() = fold != null || deskByHand
    private val foldWatch by lazy { WindowInfoTrackerCallbackAdapter(WindowInfoTracker.getOrCreate(this)) }
    private val foldChanged = Consumer<WindowLayoutInfo> { w ->
        val f = w.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
        folded(f?.takeIf { it.state == FoldingFeature.State.HALF_OPENED && it.orientation == FoldingFeature.Orientation.HORIZONTAL }?.bounds)
    }
    val drawerOpen get() = drawer.visibility == View.VISIBLE

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            clock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
            date.text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now)).lowercase()
            val end = store.timerEnd
            timer.text = Timer.text(end, now)
            timer.setTextColor(if (end in 1..now) WARN else FG)
            deskClock.text = clock.text; deskDate.text = date.text
            deskTimer.text = "timer ${timer.text}"; deskTimer.setTextColor(if (end in 1..now) WARN else FG)
            stayOn()
            if (now / 60_000 != minute) { minute = now / 60_000; if (pages.page == "anki") anki.minute(); if (resumed && store.gear) gears.look() }
            // Once a second only while a timer runs, otherwise once a minute, to save battery.
            main.postDelayed(this, if (end > now) 1000 - now % 1000 else 60_000 - now % 60_000)
        }
    }
    private val notesChanged: () -> Unit = { showNotes(); if (drawerOpen) drawer.refresh() }
    private val power = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = showBattery(i) }
    private val changes = object : LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: UserHandle) = reload()
        override fun onPackageAdded(p: String, u: UserHandle) = reload()
        override fun onPackageChanged(p: String, u: UserHandle) = reload()
        override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
        override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this)
        apps = Apps(this, store)
        music = Music(this) { showMusic() }
        gears = Gears(this) { showGear(it) }
        setContentView(build())
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        apps.watch(changes)
        showBackground()
        if (floating) { reload(first = true); return }
        Timer.schedule(this); Reminders.schedule(this); Dues.schedule(this); Sync.hourly(this)
        say { it.addView(text("Loading apps...", DIM)) }
        if (b == null) toTasks(intent)
        reload(first = true)
    }

    /** A sideways drag that belongs to something inside a side panel, not to the panel. */
    fun holdSides() = sides.hold()
    /** The same for a swipe up. */
    fun holdSwipe() { swipeFrom = -1f }

    override fun onStart() {
        super.onStart()
        if (floating) return
        // Android can leave the listener unconnected after an update.
        if (NoteFeed.service == null && notesAllowed()) runCatching { NotificationListenerService.requestRebind(ComponentName(this, NoteListener::class.java)) }
        foldWatch.addWindowLayoutInfoListener(this, mainExecutor, foldChanged); music.start(); widgetSide.start()
    }
    override fun onStop() { super.onStop(); if (floating) { finish(); return }; foldWatch.removeWindowLayoutInfoListener(foldChanged); music.stop(); widgetSide.stop() }

    override fun onDestroy() { apps.unwatch(changes); anki.close(); if (!floating) Shell.forget(); super.onDestroy() }

    override fun onResume() {
        super.onResume()
        if (floating) { Sync.watch = { fresh?.invoke() }; return }
        NoteFeed.watchers += notesChanged
        registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { showBattery(it) }
        gears.start()
        main.removeCallbacks(tick); tick.run()
        showNotes()
        if (sides.open === notesSide) notesSide.refresh()
        resumed = true; if (pages.page == "anki") anki.back()
        Sync.watch = { if (sides.open === notesSide) notesSide.refresh(); if (page == "notes file") notesFile(); if (page == "watch") watch(); fresh?.invoke() }; Sync.retry(this); Sync.home(this); PalaceSync.retry(this); Watch.changed(this)
        if (setupShowing) setup()
        passOn()
    }

    override fun onPause() {
        super.onPause()
        if (floating) { Sync.watch = null; return }
        resumed = false; anki.quiet(); Sync.watch = null
        NoteFeed.watchers -= notesChanged
        unregisterReceiver(power); gears.stop()
        main.removeCallbacks(tick)
    }

    /** The home button was pressed while already home. */
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (floating) { setIntent(i); stopReply(); prompt.setText(""); say {}; begin(i); return }; toTasks(i); if (i.hasCategory(Intent.CATEGORY_HOME)) { stopReply(); prompt.setText(""); sides.show(null); showDrawer(false); hideKeyboard(); home.scrollTo(0, 0) } }

    private fun back() { if (floating) { if (replying != null) stopReply() else finish(); return }; if (sides.open != null) { if (sides.open !== widgetSide || !widgetSide.back()) sides.show(null); return }; if (drawerOpen) { prompt.setText(""); showDrawer(false) } else if (up != null && replying == null && prompt.text.isEmpty()) up?.invoke() else { stopReply(); prompt.setText("") }; hideKeyboard() }

    private fun reload(first: Boolean = false) {
        thread {
            val list = apps.load()
            main.post {
                if (isDestroyed) return@post
                apps.use(list); apps.forgetIcons()
                if (store.firstRun) store.favourites = apps.firstFavourites()
                showFavourites(); showNotes(); if (drawerOpen) drawer.refresh()
                loaded = true
                if (floating) { if (first) begin(intent); return@post }
                val g = greeting; greeting = null
                if (resumed && next != null) { passOn(); return@post }
                if (first && g != null) tell(g) else if (first) if (missing().isEmpty()) tell("Type help for commands.", DIM) else setup()
            }
        }
    }

    // ---- screen

    private fun build(): View {
        clock = text("", FG, 52f).apply { typeface = hackBold; includeFontPadding = false }
        date = text("")
        battery = text(""); bar = Bar(this); timer = text("")
        notes = column(); favourites = column(); out = column(); hits = column()

        fun panel(title: String, vararg v: View) = Panel(this, title).apply {
            panels += this; v.forEach { addView(it) }
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            addView(clock, LinearLayout.LayoutParams(0, WRAP, 1f)); addView(date)
            setOnClickListener { start(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        }
        val pair = LinearLayout(this).apply {
            phonePower = column().apply { addView(battery); addView(bar, barSize()) }; gearPower = column().apply { visibility = View.GONE }
            val l = panel("battery", phonePower, gearPower).apply { setOnClickListener { if (store.gear && !Gears.allowed(context)) askGear() else start(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }
            val r = panel("timer", timer).apply { setOnClickListener { if (store.timerEnd in 1..System.currentTimeMillis()) { Timer.set(context, 0); tickNow() } } }
            timerBox = r
            addView(l, LinearLayout.LayoutParams(0, MATCH, 1f).apply { bottomMargin = dp(8); marginEnd = dp(5) })
            addView(r, LinearLayout.LayoutParams(0, MATCH, 1f).apply { bottomMargin = dp(8); marginStart = dp(5) })
        }
        anki = AnkiPage(this, store)
        pages = Pages(this, store, mapOf("favourites" to favourites, "anki" to anki)) { if (it != "anki") anki.quiet() else if (resumed) anki.back(); if (::desk.isInitialized) deskPage(it) }.apply { panels += this; layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) } }
        home = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column().apply { setPadding(dp(6), 0, dp(6), 0); addView(panel("clock", top)); addView(pair); addView(panel("notifications", notes)); addView(pages) })
        }
        drawer = Drawer(this, apps, store).apply { visibility = View.GONE; setPadding(dp(6), 0, dp(6), 0) }
        val screens = FrameLayout(this).apply { addView(home, FrameLayout.LayoutParams(MATCH, MATCH)); addView(buildDesk(), FrameLayout.LayoutParams(MATCH, MATCH)); addView(drawer, FrameLayout.LayoutParams(MATCH, MATCH)) }

        outScroll = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(dp(330), View.MeasureSpec.AT_MOST))
        }.apply { addView(out.apply { setPadding(0, dp(6), 0, dp(6)) }) }

        prompt = EditText(this).apply {
            id = R.id.prompt; typeface = hack; setTextColor(FG); setHintTextColor(DIM); hint = "app or command"; textSize = 16f; background = null; minHeight = dp(48)
            inputType = COMMAND; imeOptions = EditorInfo.IME_ACTION_GO or QUIET
            setOnEditorActionListener { _, _, e -> if (e == null || e.action == KeyEvent.ACTION_DOWN) enter(); true }
            setOnKeyListener { _, k, e -> k == KeyEvent.KEYCODE_DPAD_UP && e.action == KeyEvent.ACTION_DOWN && at > 0 && run { setText(history[--at]); setSelection(length()); true } }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) = typed(s.toString())
                override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            })
        }
        appsButton = key("apps") { stopReply(); prompt.setText(""); showDrawer(!drawerOpen) }
        middle = store.buttons.indices.map { i -> key("") { press(i) }.apply { ellipsize = android.text.TextUtils.TruncateAt.END; setOnLongClickListener { choose(middleSlots, i); true } } }
        val keys = LinearLayout(this).apply {
            (listOf(appsButton) + middle + key("options") { toggle("options") { options() } })
                .forEachIndexed { i, k -> addView(k, LinearLayout.LayoutParams(0, dp(44), if (i == 0) 5f else 7f).apply { if (i > 0) marginStart = dp(6) }) }
        }
        nameButtons()
        // Clears what was typed. The keyboard stays for another try, unless the button is held.
        wipe = button("x") { if (prompt.text.isEmpty()) stopReply() else prompt.setText("") }.apply {
            contentDescription = "clear"; visibility = View.GONE; minWidth = dp(48); minHeight = dp(48)
            setOnLongClickListener { stopReply(); prompt.setText(""); hideKeyboard(); true }
        }
        val line = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            mark = text("> ").apply { contentDescription = "hold for the mind palace"; setOnLongClickListener { (replying == null && !floating).also { if (it) palace() } } }; addView(mark); addView(prompt, LinearLayout.LayoutParams(0, WRAP, 1f)); addView(wipe)
        }
        lower = column().apply { setPadding(dp(6), 0, dp(6), dp(6)); addView(line()); addView(outScroll); addView(hits); addView(line()); addView(line); addView(keys) }
        val all = column().apply {
            isFocusableInTouchMode = true // stops the prompt taking focus, and the keyboard opening, on its own
            if (floating) addView(View(context).apply { contentDescription = "close"; setOnClickListener { finish() } }, LinearLayout.LayoutParams(MATCH, 0, 1f))
            else addView(screens, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(lower)
            setOnApplyWindowInsetsListener { v, i ->
                val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(s.left + dp(8), s.top + dp(8), s.right + dp(8), s.bottom + dp(12))
                WindowInsets.CONSUMED
            }
        }
        picture = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        notesSide = NotesSide(this, store, picture); widgetSide = WidgetSide(this, store, apps, picture)
        sides = Sides(this, all, listOf(notesSide, widgetSide))
        if (floating) { lower.background = LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(Color.BLACK), outline())); return all }
        return FrameLayout(this).apply { setBackgroundColor(Color.BLACK); for (v in listOf(picture, all, sides)) addView(v, FrameLayout.LayoutParams(MATCH, MATCH)) }
    }

    // ---- desk mode: the phone half folded and standing up

    private fun buildDesk(): View {
        deskClock = text("", FG, 96f).apply { typeface = hackBold; includeFontPadding = false; maxLines = 1; setAutoSizeTextTypeUniformWithConfiguration(40, 96, 2, android.util.TypedValue.COMPLEX_UNIT_SP) }
        deskDate = text("", FG, 18f); deskTimer = text("", FG, 18f)
        deskTitle = text("", DIM, 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        deskNotes = column()
        val first = column().apply {
            gravity = Gravity.CENTER
            for (v in listOf(deskClock, deskDate, deskTimer, deskTitle)) { v.gravity = Gravity.CENTER; addView(v, LinearLayout.LayoutParams(MATCH, if (v === deskClock) dp(110) else WRAP)) }
        }
        fun keys(vararg k: TextView) = LinearLayout(this).apply { k.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(0, dp(52), 1f).apply { topMargin = dp(8); if (i > 0) marginStart = dp(6) }) } }
        deskPlay = key("play") { music.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        val bottom = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column().apply {
                addView(keys(key("prev") { music.press(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }, deskPlay, key("next") { music.press(KeyEvent.KEYCODE_MEDIA_NEXT) }))
                addView(keys(*listOf(5, 10, 30).map { m -> key("$m min") { setTimer(m.toDouble()) } }.toTypedArray(), key("off") { run("timer off") }))
                addView(deskNotes)
            })
        }
        deskOwn = listOf(first, bottom)
        fun both(a: View, b: View) = FrameLayout(this).apply { for (v in listOf(a, b)) addView(v, FrameLayout.LayoutParams(MATCH, MATCH)) }
        deskTop = both(first, anki.upper); val under = both(bottom, anki.under)
        desk = column().apply { visibility = View.GONE; setPadding(dp(6), 0, dp(6), 0); addView(deskTop, LinearLayout.LayoutParams(MATCH, 0)); addView(under, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { bottomMargin = dp(8) }) }
        deskPage(pages.page)
        return desk
    }

    /** Anki has laptop mode to itself while it is the page in the last box. Otherwise the clock does. */
    private fun deskPage(page: String) {
        val cards = page == "anki"
        deskOwn.forEach { it.visibility = if (cards) View.GONE else View.VISIBLE }
        for (v in listOf(anki.upper, anki.under)) v.visibility = if (cards) View.VISIBLE else View.GONE
    }

    /** Called with where the crease is while the phone is half folded, or null when it is flat. */
    fun folded(crease: Rect?) {
        if (crease == null && fold != null) deskByHand = false
        fold = crease; showDesk()
    }

    private fun showDesk() {
        val on = deskOpen; anki.split = on
        desk.visibility = if (on && !drawerOpen) View.VISIBLE else View.GONE
        home.visibility = if (on || drawerOpen) View.GONE else View.VISIBLE
        stayOn()
        if (on) desk.post {
            // The top part ends at the crease, so nothing sits on the bend.
            val at = IntArray(2).also { desk.getLocationInWindow(it) }
            val c = fold ?: (window.decorView.height / 2).let { Rect(0, it, 0, it) }
            deskTop.layoutParams = LinearLayout.LayoutParams(MATCH, (c.top - at[1] - dp(8)).coerceIn(0, desk.height)).apply { bottomMargin = c.height() + dp(16) }
        }
    }

    /** A desk clock should stay lit, but only when that won't flatten the battery. */
    private fun stayOn() {
        if (deskOpen && (charging || store.timerEnd > System.currentTimeMillis())) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun showMusic() {
        deskTitle.text = music.title ?: if (notesAllowed()) "nothing playing" else ""
        deskPlay.text = if (music.playing) "pause" else "play"
    }

    // ---- background

    private fun showBackground() {
        if (floating) return
        val mode = store.background
        val on = mode != Background.BLACK && Background.exists(this)
        fun black(clear: Int) = Color.argb(255 * (100 - clear) / 100, 0, 0, 0)
        val shade = if (on) black(store.transparency) else Color.TRANSPARENT
        for (v in listOf(notesSide, widgetSide)) v.shade = if (on) black(store.sideTransparency) else Color.BLACK
        panels.forEach { it.shade = shade }
        for (v in listOf(lower, drawer, desk)) v.setBackgroundColor(shade)
        if (!on) { picture.setImageDrawable(null); return }
        picture.colorFilter = Background.filter(mode, store.brightness)
        if (picture.drawable == null) thread {
            val b = Background.load(this)
            main.post { if (store.background != Background.BLACK) { picture.setImageBitmap(b); notesSide.invalidate(); widgetSide.invalidate() } }
        }
    }

    private fun setBackground(mode: Int) {
        if (mode != Background.BLACK && !Background.exists(this)) { wanted = mode; pickImage(); return }
        store.background = mode; showBackground()
    }

    private var wanted = Background.GREEN
    @Suppress("DEPRECATION")
    private fun pickImage() { try { startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), 4) } catch (e: Exception) { tell("Could not open the photo picker.", WARN) } }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, i: Intent?) {
        super.onActivityResult(code, result, i)
        if (code == 4 && result == RESULT_OK) i?.data?.let { useImage(it) }
        if ((code == NEW_FILE || code == OLD_FILE) && result == RESULT_OK) i?.data?.let { if (runCatching { Sync.use(this, it) }.isSuccess) notesFile() else tell("That app does not let its files be kept open. Try another place.", WARN) }
        if (code == SAVE_SETTINGS && result == RESULT_OK) i?.data?.let { saveSettings(it) }
        if (code == READ_SETTINGS && result == RESULT_OK) i?.data?.let { readSettings(it) }
        if (code == WidgetSide.BIND || code == WidgetSide.SET_UP) widgetSide.result(code, result)
    }

    fun useImage(from: Uri) {
        val mode = if (store.background == Background.BLACK) wanted else store.background
        tell("Loading picture...", DIM)
        thread {
            val ok = runCatching { Background.copy(this, from) }.isSuccess
            main.post { if (isDestroyed) return@post; if (ok) { picture.setImageDrawable(null); store.background = mode; showBackground(); look() } else tell("That picture could not be read.", WARN) }
        }
    }

    // ---- the three buttons you can choose

    private fun nameButtons() = middle.zip(store.buttons).forEach { (b, q) ->
        b.text = q.substringBefore(' ')
        b.layoutParams = (b.layoutParams as LinearLayout.LayoutParams).apply { weight = b.text.length.coerceIn(5, 9).toFloat() }
    }

    /** A command that needs more typing goes into the prompt. Anything else runs straight away. */
    private fun press(i: Int) {
        val q = store.buttons[i]
        stopReply()
        if (q == "timer") { toggle(q) { timers() }; return }
        if (drawerOpen) showDrawer(false)
        if (showing == q) { say {}; return }
        if (understand(q) !is Cmd.Usage && q !in listOf("web", "call", "note")) { run(q); if (q in listOf("today", "tomorrow", "reminders")) showing = q; return }
        prompt.setText("$q "); prompt.setSelection(prompt.length()); showKeyboard(prompt)
    }

    /** A row of buttons whose commands can be changed: the middle three here, or the four on the front screen. */
    private inner class Slots(val word: String, val choices: List<String>, val get: () -> List<String>, val set: (List<String>) -> Unit, val from: String = "buttons", val back: () -> Unit = { buttonOptions() })
    private val middleSlots = Slots("button", listOf("today", "timer", "torch", "tasks", "widgets", "web", "call", "text", "remind", "weight", "find", "desk", "clear", "reminders", "alarm"), { store.buttons }, { store.buttons = it; nameButtons() })
    private val tileSlots = Slots("tile", listOf("note", "task", "timer 10", "timer 30", "desk", "tasks", "today", "widgets", "torch", "find", "event", "reminders"), { store.tiles }, { store.tiles = it; CliTile.refresh(this) })
    private val frontSlots = Slots("front", Front.choices, { store.frontButtons }, { store.frontButtons = it })
    private val watchSlots = Slots("watch", Watch.choices, { store.watchCommands }, { store.watchCommands = it; Watch.changed(this) }, "watch", { watch() })

    private fun choose(s: Slots, i: Int): Unit = if (floating) goHome(s.word) else sheet(s.word + i, if (s === watchSlots) "commands" else s.word + "s", { chooseWhich(s) }) { o ->
        o.addView(text("${s.word} ${i + 1}, or type ${s.word} ${i + 1} <${if (s === watchSlots) "command" else if (s === frontSlots) "app" else "any command or app"}>", DIM))
        (s.choices + if (s !== frontSlots) (store.routines.keys + store.lists.keys).sorted().filter { s !== watchSlots || Watch.works(store, it) } else emptyList()).chunked(3).forEach { l -> o.addView(choices(*l.map { Triple(it, s.get()[i] == it) { set(s, i, it) } }.toTypedArray())) }
        if (s === tileSlots) o.addView(row("put it in the pull-down panel") { addTile(i) })
    }

    private fun chooseWhich(s: Slots): Unit = sheet(if (s === watchSlots) "watch commands" else s.word, s.from, s.back) { o ->
        o.addView(text(if (s === watchSlots) "what CLI Watch can run" else "which button? You can also long press it", DIM))
        s.get().forEachIndexed { i, q -> o.addView(row("${s.word} ${i + 1}", q) { choose(s, i) }) }
    }

    private fun set(s: Slots, i: Int, q: String) {
        if (s === frontSlots) {
            val c = understand(q)
            if (c is Cmd.RunRoutine || c is Cmd.RunList) { tell("${if (c is Cmd.RunList) "Lists" else "Routines"} only work on the main screen.", WARN); return }
            if (!Front.works(c)) { tell("$q won't work there, because the front screen has no keyboard. Try ${Front.choices.joinToString(", ")} or an app.", WARN); return }
            if (c is Cmd.Open && apps.find(q).isEmpty()) { tell("Not found: $q", WARN); return }
        }
        if (s === watchSlots) {
            if (!Watch.works(store, q)) { tell("$q won't work there, because it needs the phone's screen. Try ${Watch.choices.joinToString(", ")}, a task, a note, or a routine of those.", WARN); return }
            if (WatchTalk.bytes(q) > WatchTalk.LONGEST_COMMAND) { tell("That is too long for the watch. Make it a routine, and use its word.", WARN); return }
        }
        s.set(s.get().mapIndexed { k, o -> if (k == i) q else o }); tell("${s.word} ${i + 1}: $q")
    }

    /** Android asks the user before it adds a tile. */
    private fun addTile(i: Int) {
        val c = ComponentName(this, CliTile.all[i])
        getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(c, store.tiles[i], android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor) { r ->
            if (isDestroyed) return@requestAddTileService
            when (r) {
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> tell("tile ${i + 1} added: ${store.tiles[i]}")
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> tell("tile ${i + 1} is there already: ${store.tiles[i]}")
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> tell("tile ${i + 1} was not added", DIM)
                else -> tell("Pull down the quick settings, tap edit, and drag CLI ${i + 1} into place.", WARN)
            }
        }
    }

    // ---- the rest of the phone

    private fun beyond(): Unit = sheet("apps", "options", { options() }) { o ->
        val assist = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
        o.addView(row("prompt over any app", if (assist) "on" else "set as assistant") { if (!start(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), quiet = true)) start(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) })
        o.addView(row("live wallpaper", "choose") {
            val i = Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, CliWallpaper::class.java))
            if (!start(i, quiet = true)) start(Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
        })
        o.addView(row("screen saver", "choose") { start(Intent(Settings.ACTION_DREAM_SETTINGS)) })
        o.addView(row("text and share menus", "choose") { menus() })
    }

    /** Which of the launcher's entries other apps show when text is selected or shared. */
    private fun menus(): Unit = sheet("menus", "other apps", { beyond() }) { o ->
        for ((title, l) in listOf("when text is selected in an app" to Menus.text, "when something is shared" to Menus.share)) {
            o.addView(text(title, DIM).apply { setPadding(dp(8), dp(6), dp(8), 0) })
            for ((name, label) in l) { val on = Menus.on(this, name); o.addView(row(label, if (on) "shown" else "hidden") { Menus.set(this, name, !on); menus() }) }
        }
    }

    /** A Pebble watch with CLI Watch on it. Nothing is sent until the Pebble app is chosen here, because it sees tasks and runs commands. */
    private fun watch(): Unit = sheet("watch", "options", { options() }) { o ->
        if (store.watch.isEmpty()) {
            o.addView(text("Show today's tasks, the timer and a few commands on a Pebble watch with CLI Watch. They go through the Pebble app on this phone.", DIM))
            val l = Watch.apps(this)
            if (l.isEmpty()) o.addView(text("The Pebble app is not on this phone.", WARN))
            l.forEach { p -> o.addView(row(if (l.size == 1) "turn on" else "turn on with", label(p)) { Watch.use(this, p) }) }
        } else {
            o.addView(text(if (store.watchError.isNotEmpty()) "Last time ${store.watchError}." else store.watchPins.size.let { "on, with ${if (it == 1) "1 task" else "$it tasks"} on the timeline" }, if (store.watchError.isEmpty()) DIM else WARN))
            o.addView(row("commands", store.watchCommands.joinToString(", ")) { chooseWhich(watchSlots) })
            val no = People.missing(this)
            o.addView(row("calls and texts", if (no.isEmpty()) "on" else "off, press to allow") { if (no.isNotEmpty()) allowPeople() else tell("On. To turn it off, take the permissions away in Android's settings for CLI Launcher.", DIM) })
            o.addView(row("turn off", label(store.watch)) { Watch.stop(this); watch() })
            o.addView(text("Press speak on the watch and say, such as: task order plate friday 2pm, note gate is 2.4 m, timer 10 minutes, torch on, what is 12 times 3, or tick off order plate. The Pebble app turns it into words. It may use the internet for that, which its own settings decide.", DIM))
            o.addView(text("With calls and texts on, you can also say: call Sam, or: text Sam I'm on my way. You pick the person on the watch before anyone is called or texted. A call runs through the phone, its speaker or a headset. Texts are ordinary SMS, and can cost money.", DIM))
        }
    }
    /** One permission after the other. */
    private fun allowPeople() { val p = People.missing(this).firstOrNull(); if (p == null) { watch(); return }
        ask(p, when (p) { Manifest.permission.CALL_PHONE -> "phone calls"; Manifest.permission.SEND_SMS -> "texts. If Android didn't ask, open its settings for CLI Launcher, press the three dots and allow restricted settings"; else -> "contacts, to find who you mean" }) { allowPeople() } }
    private fun label(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().lowercase() }.getOrDefault(pkg)

    // ---- the prompt over another app

    private var loaded = false

    /** What to do each time the floating prompt is opened. */
    protected open fun begin(i: Intent) {}

    /** Waits for typing, or runs [q] straight away. One that needs more typing goes into the prompt. */
    protected fun ready(q: String, chosen: Boolean) {
        if (chosen && q.isNotEmpty() && understand(q) !is Cmd.Usage && q !in listOf("web", "call", "note")) { run(q); return }
        if (q.isNotEmpty()) { prompt.setText("$q "); prompt.setSelection(prompt.length()) }
        showKeyboard(prompt)
    }

    /** What to do with some text from another app. */
    protected fun ask(text: String) {
        hideKeyboard()
        say { o ->
            o.addView(text(text.take(120), DIM))
            for ((what, label) in listOf("Note" to "save as note", "Task" to "save as task", "Units" to "convert units", "Event" to "add event")) o.addView(row(label) {
                val sizes = if (what == "Units") Units.common(text) else emptyList()
                if (sizes.isNotEmpty()) show(sizes) else { Menus.use(this, what, text); finish() }
            })
        }
    }

    protected fun show(l: List<String>) {
        hideKeyboard()
        say { o -> o.addView(text("tap one to copy it", DIM)); l.forEach { s -> o.addView(row(s) { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("size", s.substringAfter("= "))); finish() }) } }
    }

    private fun goHome(q: String) {
        next = q
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish()
    }
    /** The morning check was tapped. */
    private fun toTasks(i: Intent) { if (i.action == TASKS) next = "tasks" }
    /** Runs what the floating prompt left for the home screen. It is kept in memory, because other apps can open the home screen too. */
    private fun passOn() { val q = next ?: return; if (!loaded) return; next = null; main.post { if (!isDestroyed) run(q) } }

    /** These change or need the home screen itself. A routine goes there whole if any of its commands do. */
    private fun needsHome(c: Cmd): Boolean = when (c) {
        Cmd.Apps, Cmd.Icons, Cmd.Unhide, Cmd.Setup, Cmd.Tasks, Cmd.Widgets, Cmd.Desk, Cmd.Palace -> true
        is Cmd.Options, is Cmd.Key, is Cmd.Tile, is Cmd.Watch, is Cmd.Transparency, is Cmd.Background, is Cmd.Favourite, is Cmd.Move, is Cmd.Hide, is Cmd.Search -> true
        is Cmd.Quiet -> c.app.isEmpty()
        is Cmd.RunRoutine -> store.routines[c.word].orEmpty().lines().any { understand(it).let { s -> s !is Cmd.RunRoutine && needsHome(s) } }
        else -> false
    }
    /** Once something else has opened, the floating prompt is in the way. */
    private fun done() { if (floating && steps.isEmpty()) finish() }

    // ---- button panels

    private fun toggle(name: String, show: () -> Unit) { stopReply(); if (showing == name) say {} else { if (drawerOpen) showDrawer(false); show(); showing = name } }
    private fun choices(vararg c: Triple<String, Boolean, () -> Unit>) = LinearLayout(this).apply { c.forEach { (t, on, f) -> addView(button(t, on, f), LinearLayout.LayoutParams(0, WRAP, 1f)) } }

    private var up: (() -> Unit)? = null
    private var page: String? = null

    /** One page of the options. Its first row, and the back gesture, go to the page it came from. A page that is drawn again stays where it was scrolled to. */
    private fun sheet(name: String, from: String, back: () -> Unit, fill: (LinearLayout) -> Unit) {
        if (floating || gathering) { say(fill); return }
        val y = if (page == name) outScroll.scrollY else 0
        say { it.addView(row("< $from") { back() }); fill(it) }
        page = name; up = back; showing = "options"; outScroll.scrollTo(0, y)
    }

    private fun options(page: String = "") {
        if (floating) { goHome("options $page".trim()); return }
        when (page) {
            "palace" -> palace("backup"); "look" -> look(); "home" -> homeOptions(); "panel" -> choosePages(); "buttons" -> buttonOptions(); "front" -> chooseWhich(frontSlots); "tiles" -> chooseWhich(tileSlots)
            "apps" -> beyond(); "menus" -> menus(); "watch" -> watch(); "notes" -> notesFile(); "check" -> morning(); "backup" -> backupPanel(); "routines" -> routines(); "lists" -> lists(); "licences" -> licences()
            else -> {
                say {
                    it.addView(text("options, version ${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}", DIM))
                    if (missing().isNotEmpty()) it.addView(row("setup", "tap to finish") { setup() }.apply { for (i in 0 until childCount) (getChildAt(i) as? TextView)?.setTextColor(WARN) })
                    it.addView(row("look", Background.names[store.background] + ", icons " + ICONS[store.icons]) { look() })
                    it.addView(row("home screen", store.pages.joinToString(", ")) { homeOptions() })
                    it.addView(row("buttons", "home, front screen, tiles") { buttonOptions() })
                    it.addView(row("other apps", "assistant, menus, wallpaper") { beyond() })
                    it.addView(row("watch", if (store.watch.isEmpty()) "off" else "on") { watch() })
                    it.addView(row("notes + backup", store.syncName.ifEmpty { "off" }) { saving() })
                    it.addView(row("routines", store.routines.keys.sorted().joinToString(", ").ifEmpty { "none" }) { routines() })
                    it.addView(row("lists", store.lists.keys.sorted().joinToString(", ").ifEmpty { "none" }) { lists() })
                    it.addView(row("licences", "this app and its parts") { licences() })
                }
                up = { say {} }; showing = "options"
            }
        }
    }

    /** Every part and its terms. The words are the files in licences/, with the lines joined to fit any width. */
    private fun licences(): Unit = sheet("licences", "options", { options() }) { o ->
        fun part(name: String, terms: String, file: String, who: String = "") = o.addView(row(name, terms) {
            val words = assets.open(file).bufferedReader().use { it.readText() }.trim().split(Regex("\\n\\s*\\n")).joinToString("\n\n") { p -> p.lines().joinToString(" ") { it.trim() }.trimStart('#', ' ') }
            sheet("licence", "licences", { licences() }) { it.addView(text("$name, $terms")); it.addView(text(listOf(who, words).filter { w -> w.isNotEmpty() }.joinToString("\n\n"), DIM, 12f)) }
        })
        part("CLI Launcher", "MIT", "MIT.md", "Copyright (c) 2026 plulse")
        part("Hack font", "MIT, Bitstream Vera", "Hack.md")
        part("Shizuku API", "MIT", "MIT.md", "Copyright (c) Rikka, https://github.com/RikkaW")
        part("Android and Kotlin libraries", "Apache 2.0", "Apache-2.0.md", "Copyright (c) The Android Open Source Project, JetBrains and the libraries' other authors")
        part("PebbleKit 2", "Apache 2.0", "Apache-2.0.md", "Copyright (c) Rebble, https://github.com/pebble-dev/PebbleKitAndroid2")
        part("Kermit", "Apache 2.0", "Apache-2.0.md", "Copyright (c) Touchlab, https://github.com/touchlab/Kermit")
    }

    private fun look(): Unit = sheet("look", "options", { options() }) {
        val mode = store.background
        it.addView(text("background", DIM))
        it.addView(choices(*Background.names.mapIndexed { i, n -> Triple(n, mode == i) { setBackground(i); if (store.background == i) look() } }.toTypedArray()))
        if (mode != Background.BLACK) {
            it.addView(row("change picture") { pickImage() })
            fun percent(title: String, less: String, more: String, now: Int, set: (Int) -> Unit) {
                fun by(n: Int) { set(now + n); showBackground(); look() }
                it.addView(text(title, DIM)); it.addView(choices(Triple(less, false) { by(-10) }, Triple("$now%", false) {}, Triple(more, false) { by(10) }))
            }
            percent("picture brightness", "darker", "lighter", store.brightness) { n -> store.brightness = n }
            percent("box transparency", "less", "more", store.transparency) { n -> store.transparency = n }
            percent("sidebar transparency", "less", "more", store.sideTransparency) { n -> store.sideTransparency = n }
        }
        it.addView(row("app icons", ICONS[store.icons]) { store.icons = (store.icons + 1) % 3; look() })
    }

    private fun homeOptions(): Unit = sheet("home", "options", { options() }) {
        it.addView(row("home panel", store.pages.joinToString(", ")) { choosePages() })
        it.addView(row("favourites", "how to change") { favouritesHelp() })
        it.addView(row("task colours", if (store.taskColours) "red overdue, yellow today" else "off") { store.taskColours = !store.taskColours; homeOptions() })
        it.addView(row("quiet apps", store.quiet.size.let { n -> if (n == 0) "none" else "$n" }) { quietApps() })
        it.addView(row("bluetooth batteries", if (!store.gear) "off" else if (Gears.allowed(this)) "on" else "tap to allow") { if (store.gear && !Gears.allowed(this)) askGear { homeOptions() } else { store.gear = !store.gear; gears.look(); homeOptions() } })
        if ("anki" in store.pages) {
            it.addView(row("anki deck", "change") { say {}; store.page = "anki"; pages.refresh(); anki.pick() })
            it.addView(row("deck images", if (store.deckImages) "on" else "off") { store.deckImages = !store.deckImages; anki.refresh(); homeOptions() })
            it.addView(row("deck sounds", if (store.deckSounds) "play by themselves" else "on tap") { store.deckSounds = !store.deckSounds; homeOptions() })
        }
    }

    private fun buttonOptions(): Unit = sheet("buttons", "options", { options() }) {
        it.addView(row("home buttons", store.buttons.joinToString(", ")) { chooseWhich(middleSlots) })
        it.addView(row("front screen", store.frontButtons.joinToString(", ")) { chooseWhich(frontSlots) })
        it.addView(row("pull-down tiles", store.tiles.joinToString(", ")) { chooseWhich(tileSlots) })
    }

    private fun saving(): Unit = sheet("saving", "options", { options() }) {
        it.addView(row("notes file", store.syncName.ifEmpty { "off" }) { notesFile() })
        it.addView(row("palace file", store.palaceName.takeIf { store.palaceFile.isNotEmpty() } ?: "off") { palace("backup") })
        it.addView(row("settings backup", "save or restore") { backupPanel() })
        it.addView(row("tasks due", if (store.dueAlerts) "notify on this phone" else "no notification") { alertDues(!store.dueAlerts); saving() })
        it.addView(row("morning check", Check.words(store.checkAt)) { morning() })
    }

    /** When to ask each day for the task list to be looked through. */
    private fun morning(): Unit = sheet("morning check", "notes + backup", { saving() }) { o ->
        o.addView(text("a notification every day to check the task list. It stays until you mark it as checked", DIM))
        fun pick(l: List<Int>) = choices(*l.map { m -> Triple(Check.words(m), store.checkAt == m) { checkAt(m); morning() } }.toTypedArray())
        val usual = listOf(300, 330, 360, 390, 420, 450, 480, -1); usual.chunked(4).forEach { o.addView(pick(it)) }
        o.addView(row("another time", if (store.checkAt in usual) "type check 6:45" else Check.words(store.checkAt)) { fill("check ") })
        if (Check.waiting(this)) o.addView(row("[ ] the list is checked", "tap when done") { Check.mark(this); morning() })
    }
    private fun checkAt(minute: Int) { Check.set(this, minute); if (minute >= 0) askToNotify() }

    /** What came due while it was off stays quiet. */
    private fun alertDues(on: Boolean) { if (on) store.dueSeen = System.currentTimeMillis(); store.dueAlerts = on; Reminders.schedule(this); Dues.schedule(this); if (on) askToNotify() }

    private fun choosePages(): Unit = sheet("panel", "home screen", { homeOptions() }) { o ->
        o.addView(text("last box on the home screen. With more than one, swipe on the box to change it", DIM))
        val l = store.pages
        Pages.ALL.forEach { n -> o.addView(row("${if (n in l) "[x]" else "[ ]"} $n") {
            if (l == listOf(n)) { tell("One has to stay on.", WARN); return@row }
            store.pages = if (n in l) l - n else l + n
            if (n !in l) store.page = n
            pages.refresh(); choosePages()
        }) }
    }

    /** Where the notes are kept besides this phone. The system's own file picker offers the cloud drives that are installed. */
    private fun notesFile() {
        sheet("notes file", "notes + backup", { saving() }) { o ->
            val s = Sync.status(this)
            o.addView(text(s ?: "Keep notes and tasks in a file too, such as in a Filen folder. In the next screen, pick the cloud drive from its menu.", if (store.syncError.isEmpty()) DIM else WARN))
            o.addView(row("new file") { pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "cli-notes.json"), NEW_FILE) })
            o.addView(row("use one I already have") { pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), OLD_FILE) })
            if (s != null) { o.addView(row("check now") { Sync.check(this) }); o.addView(row("stop using it", "keeps both copies") { Sync.forget(this); notesFile() }) }
        }
    }

    private fun favouritesHelp() = tell("To add: long press an app in the drawer, or type fav <app>.\nTo move or remove: long press it in favourites, or type unfav <app>.")

    private fun openSide(s: Side) { if (floating) { goHome(if (s === notesSide) "tasks" else "widgets"); return }; showDrawer(false); if (showing != null) say {}; if (sides.open === s) s.refresh(); sides.show(s) }

    private fun timers() = say { o ->
        o.addView(choices(*listOf(1, 5, 10, 15, 30).map { m -> Triple("$m", false) { setTimer(m.toDouble()) } }.toTypedArray(), Triple("off", false) { run("timer off") }))
        o.addView(text("minutes, or type timer 45", DIM))
    }

    fun showKeyboard(v: View) { v.requestFocus(); getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }

    private fun arrange(x: App) = say { o ->
        fun move(by: Int) {
            val l = store.favourites.toMutableList(); val i = l.indexOf(x.key); val to = i + by
            if (i >= 0 && to in l.indices) { l.add(to, l.removeAt(i)); store.favourites = l; showFavourites() }
        }
        o.addView(text(x.label, DIM))
        o.addView(choices(Triple("earlier", false) { move(-1) }, Triple("later", false) { move(1) }, Triple("remove", false) { favourite(x, false) }))
    }

    private fun favourite(x: App, on: Boolean) {
        store.favourites = if (on) (store.favourites + x.key).distinct() else store.favourites - x.key
        showFavourites(); tell("${x.label} ${if (on) "added to" else "removed from"} favourites")
    }

    private fun setTimer(minutes: Double) {
        Timer.set(this, System.currentTimeMillis() + (minutes * 60_000).toLong()); tickNow()
        tell("timer set for ${"%.2f".format(Locale.ROOT, minutes).trimEnd('0').trimEnd('.')} min")
        askToNotify()
    }

    /** Swiping up on the home panels brings up the keyboard, ready to type. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (floating) return super.dispatchTouchEvent(e)
        // Below the panels is the prompt, where a sideways drag moves the cursor.
        val top = IntArray(2).also { lower.getLocationInWindow(it) }[1]
        if (sides.touch(e, e.y < top) { swipeFrom = -1f; super.dispatchTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }) }) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val p = IntArray(2).also { home.getLocationInWindow(it) }
                swipeFrom = if (!drawerOpen && !deskOpen && sides.open == null && e.y < p[1] + home.height && !home.canScrollVertically(1)) e.y else -1f
            }
            MotionEvent.ACTION_UP -> if (swipeFrom >= 0 && swipeFrom - e.y > dp(70)) {
                swipeFrom = -1f
                super.dispatchTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                showKeyboard(prompt); return true
            }
        }
        return super.dispatchTouchEvent(e)
    }

    fun showDrawer(on: Boolean) {
        if (on == drawerOpen) return
        if (floating) { goHome("apps"); return }
        if (on) { stopReply(); drawer.reset(); drawer.refresh(); hits.removeAllViews(); if (showing != null) say {} }
        drawer.visibility = if (on) View.VISIBLE else View.GONE
        sides.ready = !on
        showDesk()
        appsButton.text = if (on) "close" else "apps"
    }

    private fun showBattery(i: Intent) {
        val pc = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0; stayOn()
        battery.text = if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) "$pc% charging" else "$pc%"
        bar.part = pc / 100f
    }

    private fun barSize() = LinearLayout.LayoutParams(MATCH, dp(8)).apply { topMargin = dp(4); bottomMargin = dp(4) }

    /** Connected Bluetooth devices take the place of the phone's own battery, which Android's status bar shows anyway. */
    private fun showGear(all: List<Gear>) {
        val l = if (store.gear) all else emptyList()
        phonePower.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE; gearPower.visibility = if (l.isEmpty()) View.GONE else View.VISIBLE
        gearPower.removeAllViews()
        // Two go side by side, and the timer gives up the room it doesn't need. More would leave no room for their names, so they start a new line.
        l.chunked(2).forEach { two ->
            gearPower.addView(LinearLayout(this).apply {
                two.forEachIndexed { i, g -> addView(gear(g), LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) marginStart = dp(12) }) }
                if (l.size > 1 && two.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(12) })
            })
        }
        timerBox.layoutParams = (timerBox.layoutParams as LinearLayout.LayoutParams).apply {
            weight = if (l.size > 1) 0f else 1f
            width = if (l.size > 1) timer.paint.measureText("00:00:00").toInt() + 1 + timerBox.paddingLeft + timerBox.paddingRight else 0
        }
    }
    private fun gear(g: Gear) = column().apply {
        addView(LinearLayout(context).apply {
            addView(text(g.name).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(text("${g.level}%", if (g.level <= LOW) WARN else FG).apply { setPadding(dp(8), 0, 0, 0) })
        })
        addView(Bar(context).apply { part = g.level / 100f; if (g.level <= LOW) colour = WARN }, barSize())
    }
    private fun askGear(then: () -> Unit = {}) = ask(Manifest.permission.BLUETOOTH_CONNECT, "nearby devices, to read their batteries") { gears.look(); then() }

    fun showFavourites() {
        CoverWidget.update(this)
        favourites.removeAllViews()
        val hidden = store.hidden
        val l = store.favourites.mapNotNull { apps.byKey(it) }.filter { it.key !in hidden }
        if (l.isEmpty()) favourites.addView(text("Long press an app in the drawer to add it here.", DIM))
        l.chunked(2).forEach { p ->
            favourites.addView(LinearLayout(this).apply {
                p.forEach { x -> addView(row(x.label) { open(x) }.apply { setOnLongClickListener { arrange(x); true } }, LinearLayout.LayoutParams(0, WRAP, 1f)) }
                if (p.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            })
        }
    }

    private fun showNotes() {
        notes.removeAllViews(); deskNotes.removeAllViews()
        if (!notesAllowed()) { notes.addView(row("tap to allow notifications") { askNotes() }); return }
        val (g, quiet) = NoteFeed.split(store)
        if (g.isEmpty() && quiet.isEmpty()) notes.addView(text("none", DIM))
        fun show(n: NoteGroup, desk: Boolean) {
            val name = named(n)
            fun line() = row(name + if (n.items.size > 1) " ${n.items.size}" else "", n.items[0].title.replace('\n', ' ')) {
                if (!NoteFeed.open(this, n)) apps.byPackage(n.pkg, n.user)?.let { open(it) }
            }.apply { setOnLongClickListener { NoteFeed.dismiss(n.items); true } }
            // The row still opens the app. The button beside it answers from here.
            val asks = n.items.filter { it.reply != null }
            val key = if (n.items.any { it.check }) button("checked") { Check.mark(this) } else if (asks.isNotEmpty()) button("reply") { chooseReply(name, asks) } else null
            notes.addView(if (key == null) line() else LinearLayout(this).apply { addView(line(), LinearLayout.LayoutParams(0, WRAP, 1f)); addView(key.apply { setTextColor(DIM) }) }); if (desk) deskNotes.addView(line())
        }
        g.take(5).forEachIndexed { i, n -> show(n, i < 3) }
        if (g.size > 5) notes.addView(text("and ${g.size - 5} more", DIM))
        // One line for all the quiet apps. Tapping it shows them until it is tapped again.
        if (quiet.isEmpty()) quietOpen = false else notes.addView(row(if (quietOpen) "- quiet" else "+ quiet", quiet.joinToString(", ") { named(it) + if (it.items.size > 1) " ${it.items.size}" else "" }) { quietOpen = !quietOpen; showNotes() }
            .apply { for (i in 0 until childCount) (getChildAt(i) as? TextView)?.setTextColor(DIM) })
        if (quietOpen) quiet.forEach { show(it, false) }
    }

    private var quietOpen = false
    private fun named(n: NoteGroup) = apps.byPackage(n.pkg, n.user)?.label ?: CoverWidget.label(this, n.pkg)

    private fun quiet(q: String, on: Boolean) {
        // Some notifications come from parts of Android that are not in the list of apps.
        val x = apps.find(q).firstOrNull()?.let { NoteFeed.name(it.pkg, it.user) to it.label } ?: NoteFeed.groups.firstOrNull { named(it).startsWith(q.lowercase()) }?.let { NoteFeed.name(it.pkg, it.user) to named(it) }
        if (x == null) { tell("Not found: $q. Try help.", WARN); return }
        val (key, name) = x
        if (!on && key !in store.quiet) { tell("$name is not quiet."); return }
        setQuiet(key, on); tell(if (on) "$name is quiet: its notifications fold into one line. Type loud $name to bring them back." else "$name is loud again")
    }
    private fun setQuiet(key: String, on: Boolean) { store.quiet = if (on) store.quiet + key else store.quiet - key; if (!floating) showNotes(); CoverWidget.update(this) }

    private fun quietApps(): Unit = sheet("quiet", "home screen", { homeOptions() }) { o ->
        val l = store.quiet.map { k -> k to (apps.all.firstOrNull { NoteFeed.name(it.pkg, it.user) == k }?.label ?: CoverWidget.label(this, k.substringBefore('#'))) }.sortedBy { it.second }
        o.addView(text(if (l.isEmpty()) "No quiet apps. Type quiet <app> to fold its notifications into one line." else "their notifications fold into one line. Tap one to bring it back", DIM))
        l.forEach { (k, n) -> o.addView(row(n, "quiet") { setQuiet(k, false); quietApps() }) }
        o.addView(row("add one") { fill("quiet ") })
    }

    // ---- answering a message

    /** The message being answered. While it is set, what is typed goes to that person and is never read as a command. */
    private var replying: Note? = null

    private fun chooseReply(app: String, l: List<Note>) {
        if (l.size == 1) { reply(app, l[0]); return }
        say { o -> o.addView(text("reply to which?", DIM)); l.take(5).forEach { n -> o.addView(row(n.title.replace('\n', ' '), n.text.replace('\n', ' ')) { reply(app, n) }) } }
    }

    private fun reply(app: String, n: Note) {
        showDrawer(false); stopReply()
        say { o -> o.addView(text("${n.title.ifEmpty { app }}, in $app", DIM)); if (n.text.isNotEmpty()) o.addView(text(n.text)) }
        replying = n; prompt.setText("")
        mark.text = "reply> "; mark.setTextColor(WARN); prompt.hint = "message"
        prompt.imeOptions = EditorInfo.IME_ACTION_SEND or QUIET
        prompt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        wipe.visibility = View.VISIBLE; showKeyboard(prompt)
    }

    /** Goes back to commands. An unsent answer is thrown away, so that it can't be run as one. */
    private fun stopReply() {
        if (replying == null) return
        replying = null; prompt.setText("")
        mark.text = "> "; mark.setTextColor(FG); prompt.hint = "app or command"
        prompt.imeOptions = EditorInfo.IME_ACTION_GO or QUIET; prompt.inputType = COMMAND
        wipe.visibility = View.GONE
    }

    private fun sendReply(n: Note, words: String) {
        val app = apps.byPackage(n.pkg, n.user)?.label ?: CoverWidget.label(this, n.pkg)
        if (!Reply.send(this, n.reply!!, words)) { tell("$app no longer takes that reply. Open it to answer there.", WARN); return }
        stopReply(); hideKeyboard()
        say { o -> o.addView(text("passed to $app for ${n.title.ifEmpty { "sending" }}", DIM)); o.addView(text(words)) }
    }

    // ---- routines: one word that runs several commands

    private val steps = ArrayDeque<String>()
    /** Answers are added below each other instead of replacing the last. */
    private var gathering = false
    /** Goes up each time the answers start afresh, so that a late one knows whether its routine is still showing. */
    private var turn = 0
    /** Android is asking for a permission, and can only ask for one at a time. */
    private var asking = false

    private fun gather(f: () -> Unit) { val was = gathering; gathering = true; try { f() } finally { gathering = was } }
    /** For answers that come later: the same place they would have gone now. */
    private fun place(): (() -> Unit) -> Unit { val was = gathering; val t = turn; return { f -> if (was && t == turn) gather(f) else f() } }

    private fun runRoutine(word: String) {
        val l = store.routines[word]?.lines() ?: return
        tell(word, DIM); steps.clear(); steps += l; nextStep()
    }

    private fun nextStep() { while (steps.isNotEmpty() && !asking) { val q = steps.removeFirst(); gather { if (understand(q) is Cmd.RunRoutine) tell("$q is a routine, so it was left out.", WARN) else run(q) } } }

    /** Checks each command now, while the user can still fix it. */
    private fun newRoutine(word: String, l: List<String>) {
        if (taken(word) || word in store.lists) { tell("$word already does something. Pick another word.", WARN); return }
        for (q in l) {
            val c = understand(q)
            val wrong = when {
                q.lowercase() == word || c is Cmd.RunRoutine || c is Cmd.NewRoutine || c is Cmd.DeleteRoutine || c is Cmd.ShowRoutine -> "A routine can't use another routine: $q"
                c is Cmd.Usage -> "$q needs more. Use: ${c.text}"
                c is Cmd.Open && apps.find(c.query).isEmpty() && apps.findShortcut(c.query) == null -> "Not found: $q. If a command has a comma in it, put ; between the commands."
                else -> null
            }
            if (wrong != null) { tell(wrong, WARN); return }
        }
        store.routines = store.routines + (word to l.joinToString("\n")); tell("$word runs: ${l.joinToString(", ")}")
    }

    private fun taken(word: String) = Cmd.parse(word) !is Cmd.Open || apps.all.any { it.label == word }

    private fun joined(word: String, of: Map<String, String> = store.routines) = of[word].orEmpty().lines().let { l -> l.joinToString(if (l.any { ',' in it }) "; " else ", ") }

    private fun routines(): Unit = sheet("routines", "options", { options() }) { o ->
        val all = store.routines.toSortedMap()
        o.addView(text(if (all.isEmpty()) "No routines yet. One word can run several commands:\nroutine <word> = <command>, <command>" else "routines", DIM))
        all.keys.forEach { w -> o.addView(row(w, joined(w)) { showRoutine(w) }) }
        o.addView(row("new routine") { fill("routine ") })
    }

    // ---- lists: one word that adds several tasks

    private fun newList(word: String, l: List<String>) {
        if (taken(word) || word in store.routines) { tell("$word already does something. Pick another word.", WARN); return }
        store.lists = store.lists + (word to l.joinToString("\n")); tell("$word adds: ${l.joinToString(", ")}")
    }

    /** Leaves out what is still on the list from last time. */
    private fun runList(word: String) {
        val (ids, said) = Lists.add(store, word)
        if (ids.isEmpty()) tell(said) else say { o -> o.addView(row(said, "undo") { Notebook(store).delete(ids); tell("$word taken off again") }) }
        if (store.dueAlerts && Notebook(store).tasks.any { it.id in ids && it.due?.timed == true }) askToNotify()
    }

    private fun lists(): Unit = sheet("lists", "options", { options() }) { o ->
        val all = store.lists.toSortedMap()
        o.addView(text(if (all.isEmpty()) "No lists yet. One word can add several tasks:\nlist site = tape, camera, ppe" else "lists", DIM))
        all.keys.forEach { w -> o.addView(row(w, joined(w, all)) { showList(w) }) }
        o.addView(row("new list") { fill("list ") })
    }

    private fun showList(w: String) {
        if (w !in store.lists) { tell("There is no list $w. Use: ${Cmd.LIST}", WARN); return }
        say { o ->
            o.addView(text(w, DIM)); store.lists.getValue(w).lines().forEach { o.addView(text(it)) }
            o.addView(choices(Triple("add tasks", false) { run(w) }, Triple("change", false) { fill("list $w = ${joined(w, store.lists)}") }, Triple("delete", false) { run("list del $w") }))
        }
    }

    // ---- what was done, and what went wrong

    private fun doneTasks(which: String) {
        val today = LocalDate.now(); val monday = today.with(java.time.DayOfWeek.MONDAY)
        val (from, to) = when (which) { "yesterday" -> today.minusDays(1).let { it to it }; "week" -> monday to today; "last week" -> monday.minusDays(7) to monday.minusDays(1); "month" -> today.withDayOfMonth(1) to today; else -> today to today }
        val all = Notebook(store).done(from, to); val day = DateTimeFormatter.ofPattern("EEE d MMM")
        if (all.isEmpty()) tell("Nothing ticked ${if (which == "week" || which == "month") "this $which" else which}.") else say { o ->
            all.forEach { (d, l) -> o.addView(text(d.format(day).lowercase(), DIM)); l.forEach { o.addView(text("[x] $it")) } }
            o.addView(row("copy") { copy(all.entries.joinToString("\n") { (d, l) -> d.format(day) + "\n" + l.joinToString("\n") { "- $it" } }) })
        }
        keepFresh({ Notebook(store).done(from, to) }, all) { doneTasks(which) }
    }

    /** How often a repeating task was done in a row. With more than one to choose from, each is a row to tap. */
    private fun streaks(words: String) {
        val today = LocalDate.now(); val all = Notebook(store).tasks.filter { !it.done }
        val named = all.filter { Notebook.matches(it.text, words) }.let { l -> l.filter { it.text.equals(words, true) }.ifEmpty { l } }
        val l = named.mapNotNull { i -> Streak.of(i, today)?.let { i to it } }
        if (l.size == 1) streak(l[0].first, l[0].second, today)
        else if (l.isNotEmpty()) say { o -> l.forEach { (i, s) -> o.addView(row(i.text, s.short) { streak(i, s, today) }) } }
        else tell(if (named.isNotEmpty() && words.isNotEmpty()) "${named[0].text} doesn't repeat, so it has no streak." else if (words.isEmpty() || all.none { it.repeat != null }) "No task repeats yet. Type task <what> every mon wed fri." else "No repeating task has $words.")
        keepFresh({ Notebook(store).tasks }, Notebook(store).tasks) { streaks(words) }
    }

    private fun streak(i: Item, s: Streak, today: LocalDate) = say { o ->
        o.addView(text("${i.text}, ${i.repeat!!.words}", DIM)); o.addView(text(s.words))
        if (!s.none) {
            val day = DateTimeFormatter.ofPattern("d MMM")
            o.addView(text(" ".repeat(8) + "m t w t f s s", DIM)); o.addView(text(s.grid(today).joinToString("\n") { (d, l) -> d.format(day).lowercase().padStart(6) + "  " + l })); o.addView(text(if (i.repeat!!.target > 0) "x done" else "x done, - missed, o still to do", DIM))
        }
    }

    /** Marks what was done on an earlier day and forgotten. Without a day it asks which, and without a task it lists them all. */
    private fun did(words: String) {
        val today = LocalDate.now(); val (what, said) = Past.split(words, today); val book = Notebook(store); val all = book.tasks
        if (what.isEmpty()) { didOn(said ?: today.minusDays(1)); return }
        // One that was ticked for good is only looked for if nothing else fits.
        fun named(l: List<Item>) = l.filter { Notebook.matches(it.text, what) }.let { f -> f.filter { it.text.equals(what, true) }.ifEmpty { f } }
        val l = named(all.filter { !it.done }).ifEmpty { named(all) }
        if (l.isEmpty()) tell("No task has $what.") else if (l.size > 1) say { o -> l.forEach { i -> o.addView(row(i.text, said?.let { Past.words(it, today) } ?: "which day?") { did(i, said) }) } } else did(l[0], said)
    }

    private fun did(i: Item, day: LocalDate?) {
        val today = LocalDate.now(); val book = Notebook(store)
        if (day == null) { say { o ->
            o.addView(text("${i.text}, done on", DIM)); val now = book.tasks.firstOrNull { it.id == i.id } ?: return@say
            for (n in 1L..7L) today.minusDays(n).let { d -> o.addView(row((if (d in now.days) "[x] " else "[ ] ") + Past.words(d, today)) { book.mark(i.id, d); did(i, null) }) }
        }; return }
        val on = Past.words(day, today)
        if (day in i.days || day == today && i.ticked(today)) { tell("${i.text} is already marked as done $on."); return }
        if (day == today) book.tick(i.id) else book.mark(i.id, day)
        say { o -> o.addView(row("${i.text} done $on" + (book.tasks.firstOrNull { it.id == i.id }?.reached(today)?.let { ", $it" } ?: ""), "undo") { book.restore(listOf(i)); tell("${i.text} put back") }) }
    }

    /** What was done on [day], and what else could have been. */
    private fun didOn(day: LocalDate) {
        val today = LocalDate.now(); val book = Notebook(store); val l = book.tasks.filter { !it.done || day in it.days }
        if (l.isEmpty()) tell("No tasks to mark.") else say { o ->
            o.addView(text("done ${Past.words(day, today)}? Tap to mark.", DIM))
            l.forEach { i -> val done = day in i.days; o.addView(row((if (done) "[x] " else "[ ] ") + i.short(today)) { if (day == today) book.tick(i.id) else book.mark(i.id, day); didOn(day) }.paint(if (done) DIM else 0)) }
        }
        keepFresh({ Notebook(store).tasks }, book.tasks) { didOn(day) }
    }

    /** The weekly review. */
    private fun review() {
        val now = LocalDateTime.now(); val w = Week(Notebook(store).items, now)
        say { o ->
            fun part(title: String, l: List<View>, colour: Int = DIM) { o.addView(text(title, colour)); l.ifEmpty { listOf(text("nothing")) }.forEach { o.addView(it) } }
            fun open(l: List<Item>) = l.map { t -> row("[ ] " + t.text, Week.whenDue(t, now)) { openSide(notesSide) }.paint(store.colour(t, now)) }
            part(Week.DONE, w.done.map { text("[x] " + Week.said(it)) }); part(Week.OVERDUE, open(w.overdue), if (w.overdue.isEmpty()) DIM else if (store.taskColours) TONES[1] else HI); part(Week.NEXT, open(w.next))
            o.addView(row("copy") { copy(w.text(now)) })
        }
        keepFresh({ Week(Notebook(store).items, now).text(now) }, w.text(now)) { review() }
    }

    private fun copy(s: String) { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("CLI Launcher", s)); tell("copied") }

    private fun log(): Unit = say { o ->
        val all = Faults.all(this); val at = java.text.SimpleDateFormat("EEE d MMM HH:mm", java.util.Locale.getDefault())
        if (all.isEmpty()) o.addView(text("Nothing has gone wrong.")) else {
            all.forEach { f -> val day = at.format(java.util.Date(f.at)).lowercase(); o.addView(row(day, f.what) { say { d ->
                d.addView(row("< log") { log() }); d.addView(row("copy", "to paste into a chat") { copy("$day, ${f.what}\n${f.detail}") }); d.addView(text(f.detail, DIM, 12f))
            } }) }
            o.addView(text("Kept on this phone only. log clear empties it.", DIM))
        }
    }

    /** Draws the answer that is showing again, if a change from the computer arrives while it is still there. */
    private var fresh: (() -> Unit)? = null
    private fun <T> keepFresh(now: () -> T, was: T, again: () -> Unit) {
        if (gathering) return
        fresh = { if (now() != was) { val s = showing; again(); showing = s } }
        Sync.look(this)
    }

    private fun showRoutine(w: String) {
        if (w !in store.routines) { tell("There is no routine $w. Use: ${Cmd.ROUTINE}", WARN); return }
        say { o ->
            o.addView(text(w, DIM)); store.routines.getValue(w).lines().forEach { o.addView(text(it)) }
            o.addView(choices(Triple("run", false) { run(w) }, Triple("change", false) { fill("routine $w = ${joined(w)}") }, Triple("delete", false) { run("routine del $w") }))
        }
    }

    /** Puts a command in the prompt to be finished by the user. */
    private fun fill(q: String) { stopReply(); showDrawer(false); prompt.setText(q); prompt.setSelection(prompt.length()); showKeyboard(prompt) }

    // ---- settings backup

    private var backup: Backup.Read? = null

    private fun pick(i: Intent, code: Int) { @Suppress("DEPRECATION") try { startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code) } catch (e: Exception) { tell("Could not open the file picker.", WARN) } }

    private fun backupPanel(): Unit = sheet("backup", "notes + backup", { saving() }) { o ->
        o.addView(text("Favourites, folders, aliases, buttons, routines, widgets and the rest of the options. Notes, tasks, reminders, the mind palace and the background picture are not included.", DIM))
        o.addView(row("save to a file") { pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "cli-settings.json"), SAVE_SETTINGS) })
        o.addView(row("restore from a file") { pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), READ_SETTINGS) })
    }

    /** The letters of this screen fall, and become the palace. */
    private fun palace(page: String? = null) {
        stopReply(); prompt.setText(""); hideKeyboard(); say {}; showDrawer(false); sides.show(null)
        // Once the keyboard and the panel are gone, so that every letter is where it is seen.
        home.postDelayed({ if (!isDestroyed) { Letters.last = if (deskOpen) null else Letters.of(this); startActivity(Intent(this, PalaceActivity::class.java).putExtra(PalaceActivity.PAGE, page)) } }, 60)
    }

    private fun saveSettings(to: Uri) {
        val all = Backup.write(this, store, System.currentTimeMillis())
        thread {
            val ok = runCatching { contentResolver.openOutputStream(to, "wt")!!.use { it.write(all.toByteArray()) } }.isSuccess
            main.post { if (!isDestroyed) if (ok) tell("settings saved") else tell("The settings could not be saved there. Try another place.", WARN) }
        }
    }

    private fun readSettings(from: Uri) {
        thread {
            val r = runCatching { contentResolver.openInputStream(from)!!.use { it.readNBytes(Backup.BIGGEST + 1) }.takeIf { it.size <= Backup.BIGGEST }?.let { Backup.read(String(it)) } }.getOrNull()
            main.post {
                if (isDestroyed) return@post
                if (r == null) { tell("That is not a settings file this version can read. Nothing was changed.", WARN); return@post }
                backup = r
                say { o ->
                    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(r.saved), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy HH:mm")).lowercase()
                    o.addView(text("Replace your settings with the ones saved $at by version ${r.from}?"))
                    o.addView(choices(Triple("replace", false) { restore() }, Triple("cancel", false) { backup = null; tell("Nothing was changed.", DIM) }))
                }
            }
        }
    }

    /** Everything on the screen depends on the settings, so the screen is built again. */
    private fun restore() {
        val gone = Backup.put(this, store, backup ?: return); backup = null
        greeting = "settings restored" + if (gone.isEmpty()) "" else "\nAndroid needs you to add these widgets again: ${gone.joinToString(", ")}"
        recreate()
    }

    // ---- prompt

    private fun typed(s: String) {
        wipe.visibility = if (s.isEmpty() && replying == null) View.GONE else View.VISIBLE
        if (replying != null) return
        if (drawerOpen) { drawer.query = s; drawer.refresh(); return }
        hits.removeAllViews()
        if (s.isBlank()) return
        // Only mark an app as what Enter will open when that is true.
        val c = understand(s); val opens = c is Cmd.Open; val name = (c as? Cmd.Open)?.query ?: s
        val cut = if (opens) apps.findShortcut(name) else null
        store.routines.keys.sorted().filter { it.startsWith(s.trim().lowercase()) }.take(2).forEach { w -> val first = c == Cmd.RunRoutine(w); hits.addView(row(w, if (first) "enter" else "routine", first) { finish { run(w) } }) }
        if (cut != null) hits.addView(row(cut.first.label + " " + apps.name(cut.second).lowercase(), "enter", true) { finish { openShortcut(cut.first, cut.second) } })
        store.lists.keys.sorted().filter { it.startsWith(s.trim().lowercase()) }.take(2).forEach { w -> val first = c == Cmd.RunList(w); hits.addView(row(w, if (first) "enter" else "list", first) { finish { run(w) } }) }
        val found = apps.find(name).take(3)
        found.forEachIndexed { i, x -> val first = i == 0 && opens && cut == null; hits.addView(row(x.label, if (first) "enter" else "", first) { open(x) }) }
        if (opens && s.trim().length > 2) wanted(name).take(3).forEachIndexed { i, t -> val first = i == 0 && found.isEmpty() && cut == null; hits.addView(row(t.text.replace('\n', ' '), if (first) "enter" else if (t.note) "note" else "task", first) { finish { run("search $name") } }) }
    }

    /** Open tasks, notes, then ticked tasks that have every word. */
    private fun wanted(q: String) = Notebook(store).items.let { l -> (Notebook.live(l, false) + Notebook.live(l, true)).filter { Notebook.matches(it.text, q) }.sortedBy { if (it.note) 1 else if (it.ticked(LocalDate.now())) 2 else 0 } }

    private fun finish(then: () -> Unit) { prompt.setText(""); then() }

    private fun enter() {
        val q = prompt.text.toString().trim()
        if (q.isEmpty()) return
        replying?.let { sendReply(it, q); return }
        history += q; at = history.size
        val inDrawer = drawerOpen
        prompt.setText("")
        run(q, inDrawer)
    }

    private fun say(fill: (LinearLayout) -> Unit) {
        if (gathering) { fill(out); return }
        turn++; fresh = null; setupShowing = false; showing = null; page = null; up = null; out.removeAllViews(); fill(out); outScroll.scrollTo(0, 0)
    }
    fun tell(s: String, colour: Int = FG) = say { it.addView(text(s, colour)) }

    /** What the prompt last answered. */
    val answer: String get() = (0 until out.childCount).mapNotNull { (out.getChildAt(it) as? TextView)?.text }.joinToString("\n")

    fun run(q: String, inDrawer: Boolean = false) {
        val c = understand(q)
        if (floating && !gathering && needsHome(c)) { goHome(q); return }
        if (inDrawer && c !is Cmd.Apps && c !is Cmd.Icons) showDrawer(false)
        when (c) {
            Cmd.Help -> tell(HELP)
            Cmd.Apps -> showDrawer(true)
            Cmd.Icons -> { store.icons = if (store.icons == 0) 1 else 0; showDrawer(true); drawer.refresh(); tell(if (store.icons == 0) "icons off" else "icons on") }
            Cmd.Unhide -> { store.hidden = emptySet(); showFavourites(); tell("all apps shown") }
            Cmd.Torch -> torch()
            Cmd.Clear -> if (notesAllowed()) { NoteFeed.dismiss(NoteFeed.groups.flatMap { it.items }); tell("notifications cleared") } else tell("Notification access is off. Type setup.", WARN)
            Cmd.Notes -> tell(Notebook(store).notes.mapIndexed { i, n -> "${i + 1}. ${n.text}" }.joinToString("\n").ifEmpty { "No notes yet. Type note <text>." })
            Cmd.Setup -> setup()
            Cmd.Version -> tell("CLI Launcher ${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}")
            is Cmd.Options -> options(c.page)
            Cmd.Tasks -> openSide(notesSide)
            Cmd.Widgets -> openSide(widgetSide)
            is Cmd.Key -> (if (c.front) frontSlots else middleSlots).let { if (c.command.isEmpty()) chooseWhich(it) else set(it, c.number - 1, c.command) }
            is Cmd.Watch -> set(watchSlots, c.number - 1, c.command)
            is Cmd.Tile -> if (c.command.isEmpty()) chooseWhich(tileSlots) else set(tileSlots, c.number - 1, c.command)
            is Cmd.NewTask -> { val now = LocalDateTime.now(); val p = Plan.split(c.text, now); Notebook(store).add(false, p.text, p.due, p.repeat); tell("task added: ${p.text}" + if (p.due == null) "" else ", " + p.words(now)); if (p.due?.timed == true && store.dueAlerts) askToNotify() }
            is Cmd.Transparency -> { if (c.sides) store.sideTransparency = c.percent else store.transparency = c.percent; showBackground(); tell("${if (c.sides) "sidebars" else "boxes"} ${c.percent}% see-through" + if (store.background == Background.BLACK) ", once you have a picture background" else "") }
            is Cmd.Say -> tell(c.text)
            is Cmd.Agenda -> agenda(c.tomorrow)
            Cmd.Reminders -> reminders()
            is Cmd.Remind -> remind(c.what)
            is Cmd.Alarm -> alarm(c.time)
            is Cmd.Event -> event(c.what)
            Cmd.Routines -> routines()
            is Cmd.ShowRoutine -> showRoutine(c.word)
            is Cmd.NewRoutine -> newRoutine(c.word, c.steps)
            is Cmd.DeleteRoutine -> if (c.word in store.routines) { store.routines = store.routines - c.word; tell("deleted routine ${c.word}") } else tell("There is no routine ${c.word}.", WARN)
            is Cmd.RunRoutine -> runRoutine(c.word)
            Cmd.Lists -> lists()
            is Cmd.ShowList -> showList(c.word)
            is Cmd.NewList -> newList(c.word, c.items)
            is Cmd.DeleteList -> if (c.word in store.lists) { store.lists = store.lists - c.word; tell("deleted list ${c.word}") } else tell("There is no list ${c.word}.", WARN)
            is Cmd.RunList -> runList(c.word)
            is Cmd.Search -> if (wanted(c.words).isEmpty()) tell("No note or task has ${c.words}.") else { openSide(notesSide); notesSide.search(c.words) }
            is Cmd.Dict -> if (!start(Intent(Intent.ACTION_SEARCH).setComponent(ComponentName("local.clidictionary", "local.clidictionary.Main")).putExtra(SearchManager.QUERY, c.words).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), quiet = true))
                say { it.addView(text("CLI Dictionary is not on this phone.", WARN)); it.addView(row("where to get it", "opens the browser") { start(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/plulse/cli-dictionary/releases"))) }) }
            is Cmd.Done -> doneTasks(c.which)
            Cmd.Checked -> { Check.mark(this); tell("task list checked") }
            is Cmd.Check -> { checkAt(c.minute); if (c.minute < 0) tell("No morning check any more.") else tell("morning check at ${Check.words(c.minute)} each day") }
            is Cmd.Streaks -> streaks(c.words)
            is Cmd.Did -> did(c.words)
            Cmd.Review -> review()
            Cmd.Palace -> palace()
            is Cmd.Quiet -> if (c.app.isEmpty()) quietApps() else quiet(c.app, c.on)
            is Cmd.Log -> if (c.clear) { Faults.clear(this); tell("log cleared") } else log()
            is Cmd.Text -> person(c.who, "text ${c.who} ${c.message}") { start(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", it, null)).putExtra("sms_body", c.message)) }
            is Cmd.Navigate -> if (!start(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(c.place))), quiet = true)) start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(c.place))))
            is Cmd.Find -> findFile(c.file)
            is Cmd.Switch -> switch(c.what, c.on)
            is Cmd.Kill -> withApp(c.app) { kill(it) }
            Cmd.Desk -> { deskByHand = !deskByHand; showDesk(); tell(if (deskByHand) "desk mode on" else "desk mode off") }
            is Cmd.Media -> { music.press(when (c.key) { "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; else -> KeyEvent.KEYCODE_MEDIA_PLAY }); tell("music: ${c.key}", DIM) }
            is Cmd.Background -> if (c.mode == "image") pickImage() else { tell("background ${c.mode}"); setBackground(Background.names.indexOf(c.mode)) }
            is Cmd.Favourite -> withApp(c.app) { favourite(it, c.on) }
            Cmd.TimerOff -> { Timer.set(this, 0); tickNow(); tell("timer off") }
            is Cmd.Timer -> setTimer(c.minutes)
            is Cmd.Note -> { Notebook(store).add(true, c.text); tell("saved: ${c.text}") }
            is Cmd.NoteDelete -> Notebook(store).let { b -> val n = b.notes; if (c.number in 1..n.size) { b.delete(listOf(n[c.number - 1].id)); tell("deleted: ${n[c.number - 1].text}") } else tell("There is no note ${c.number}.", WARN) }
            is Cmd.Call -> person(c.who, "call ${c.who}") { start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", it, null))) }
            is Cmd.Web -> if (!start(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, c.query), quiet = true)) start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(c.query))))
            is Cmd.Alias -> withApp(c.app) { store.aliases = store.aliases + (c.word to it.key); tell("${c.word} now finds ${it.label}") }
            is Cmd.Unalias -> if (c.word in store.aliases) { store.aliases = store.aliases - c.word; tell("removed ${c.word}") } else tell("There is no alias ${c.word}.", WARN)
            is Cmd.Move -> withApp(c.app) { store.folders = store.folders + (it.key to c.folder); tell("${it.label} is now in ${c.folder}/"); reload() }
            is Cmd.Hide -> withApp(c.app) { store.hidden = store.hidden + it.key; showFavourites(); tell("${it.label} hidden. Type unhide to show all apps.") }
            is Cmd.Sum -> if (c.answer != null) tell("= ${c.answer}") else tell("That sum is not complete.", WARN)
            is Cmd.Usage -> tell("Use: ${c.text}", WARN)
            is Cmd.Open -> apps.findShortcut(c.query)?.let { openShortcut(it.first, it.second) } ?: if (apps.find(c.query).isEmpty() && wanted(c.query).isNotEmpty()) run("search ${c.query}") else withApp(c.query) { open(it) }
        }
    }

    /** An app's full name wins over a command, so "find my device" opens the app if there is one called that. */
    private fun understand(q: String) = if (q.trim().lowercase() in store.routines) Cmd.RunRoutine(q.trim().lowercase()) else if (q.trim().lowercase() in store.lists) Cmd.RunList(q.trim().lowercase()) else Cmd.parse(q).let { c -> if (c !is Cmd.Open && ' ' in q.trim() && apps.all.any { it.label == q.trim().lowercase() }) Cmd.Open(q.trim()) else c }

    private fun withApp(q: String, f: (App) -> Unit) { apps.find(q).firstOrNull()?.let(f) ?: tell("Not found: $q. Try help.", WARN) }
    private fun tickNow() { main.removeCallbacks(tick); tick.run() }

    // ---- actions

    private fun start(i: Intent, quiet: Boolean = false): Boolean = try { startActivity(i); done(); true } catch (e: Exception) { if (!quiet) tell("Nothing on this phone can do that.", WARN); false }
    private fun attempt(what: String, f: () -> Unit) = try { f() } catch (e: Exception) { tell("Could not open $what.", WARN) }

    fun open(x: App) { stopReply(); prompt.setText(""); hideKeyboard(); showDrawer(false); tell("opening ${x.label}", DIM); attempt(x.label) { apps.open(x); done() } }
    fun openShortcut(x: App, s: ShortcutInfo) { hideKeyboard(); showDrawer(false); tell("opening ${x.label} ${apps.name(s).lowercase()}", DIM); attempt(x.label) { apps.open(s); done() } }
    fun details(x: App) = attempt("app info") { apps.details(x) }
    fun uninstall(x: App) { start(Intent(Intent.ACTION_DELETE, Uri.parse("package:${x.pkg}")).putExtra(Intent.EXTRA_USER, x.user)) }
    fun hideKeyboard() { currentFocus?.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(prompt.windowToken, 0) }

    private fun torch() = when (Torch.flip(this)) { true -> tell("torch on"); false -> tell("torch off"); null -> tell("The torch is not available right now.", WARN) }

    private var without = ""
    private var answers: (() -> Unit) -> Unit = { it() }
    private fun allowed(p: String, again: String): Boolean {
        if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return true
        ask(p, if (p == Manifest.permission.READ_CALENDAR) "your calendar" else "contacts. You can still type a number") { run(again) }; return false
    }
    /** Asks for a permission, then goes on, or says it needs [what]. */
    fun ask(p: String, what: String, then: () -> Unit) { without = what; afterPermission = then; answers = place(); asking = true; requestPermissions(arrayOf(p), 2) }

    /** Finds a number and hands it on. The dialler or message app opens filled in, and pressing send or call is left to the user. */
    private fun person(who: String, command: String, use: (String) -> Unit) {
        if (who.matches(Regex("[+\\d\\s()*#-]+"))) { use(who); return }
        if (!allowed(Manifest.permission.READ_CONTACTS, command)) return
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(who))
        val found = LinkedHashMap<String, String>()
        runCatching {
            contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use {
                while (it.moveToNext() && found.size < 5) found.putIfAbsent(it.getString(1).replace(" ", ""), it.getString(0))
            }
        }
        when (found.size) {
            0 -> tell("No contact matches $who.", WARN)
            1 -> { tell("${found.values.first().lowercase()} ${found.keys.first()}", DIM); use(found.keys.first()) }
            else -> say { o -> found.forEach { (n, name) -> o.addView(row(name.lowercase(), n) { use(n) }) } }
        }
    }

    private fun agenda(tomorrow: Boolean) {
        val word = if (tomorrow) "tomorrow" else "today"
        if (!allowed(Manifest.permission.READ_CALENDAR, word)) return
        val found = Agenda.read(this, LocalDate.now().plusDays(if (tomorrow) 1 else 0))
        if (found == null) { tell("The calendar could not be read.", WARN); return }
        val due = Agenda.due(this, tomorrow); val now = LocalDateTime.now()
        if (found.isEmpty() && due.isEmpty()) tell("Nothing on $word.") else say { o ->
            o.addView(text(word, DIM))
            found.forEach { e -> o.addView(row(e.time + " " + e.title) { start(Intent(Intent.ACTION_VIEW, e.uri)) }) }
            due.forEach { t -> val d = t.due(now.toLocalDate())!!; o.addView(row("[ ] " + t.short(now.toLocalDate()), if (d.late(now)) "overdue" else if (d.timed) d.at.format(DateTimeFormatter.ofPattern("HH:mm")) else "due") { openSide(notesSide) }.paint(store.colour(t, now))) }
        }
        keepFresh({ Agenda.due(this, tomorrow) }, due) { agenda(tomorrow) }
    }

    private fun alarm(s: String) {
        val t = When.read(s, LocalDateTime.now())
        if (t == null || t.second.isNotEmpty()) { tell("Use: ${Cmd.ALARM}", WARN); return }
        val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, t.first.hour).putExtra(AlarmClock.EXTRA_MINUTES, t.first.minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (start(i)) tell("alarm sent to the clock app for ${"%02d:%02d".format(t.first.hour, t.first.minute)}")
    }

    /** The calendar opens with everything filled in, and saving is left to the user. */
    private fun event(s: String) {
        val e = Booking.read(s, LocalDateTime.now())
        if (e == null) { tell("Use: ${Cmd.EVENT}", WARN); return }
        val day = e.start.format(DateTimeFormatter.ofPattern("EEE d MMM")).lowercase(); val clock = DateTimeFormatter.ofPattern("HH:mm")
        if (start(Agenda.create(e, e.what))) tell("$day, ${if (e.end == null) "all day" else "${e.start.format(clock)} to ${e.end.format(clock)}"}: ${e.what}\nSave it in the calendar.")
    }

    private fun remind(s: String) {
        val t = When.read(s, LocalDateTime.now())
        if (t == null || t.second.isBlank()) { tell("Use: ${Cmd.REMIND}", WARN); return }
        val at = Due.minute(t.first); Notebook(store).add(false, t.second, at); val said = "${stamp(at.at)}: ${t.second}"
        if (store.dueAlerts) { tell(said); askToNotify() }
        else say { o -> o.addView(text(said)); o.addView(text("It won't ring, because notifications for tasks are off.", WARN)); o.addView(row("turn them on") { alertDues(true); tell(said) }) }
    }

    private fun stamp(t: LocalDateTime) = t.format(DateTimeFormatter.ofPattern("EEE HH:mm")).lowercase()

    /** Tasks with a time, soonest first. */
    private fun reminders(undo: Pair<String, () -> Unit>? = null) {
        val l = Reminders.coming(this); val now = LocalDateTime.now()
        say { o ->
            undo?.let { (what, f) -> o.addView(row("done: $what", "undo") { f(); reminders() }) }
            if (l.isEmpty()) o.addView(text("No reminders. Type remind 3pm <what>.", DIM))
            l.forEach { r -> o.addView(row((if (r.at.toLocalDate().isAfter(now.toLocalDate().plusDays(6))) r.at.format(DateTimeFormatter.ofPattern("d MMM HH:mm")).lowercase() else stamp(r.at)) + " " + r.what, if (r.at.isBefore(now)) "overdue, done" else "done") { reminders(r.what to r.done()) }.paint(if (!store.taskColours) 0 else if (r.at.isBefore(now)) TONES[1] else if (r.at.toLocalDate() == now.toLocalDate()) TONES[2] else 0)) }
        }
        keepFresh({ Reminders.coming(this).map { it.at to it.what } }, l.map { it.at to it.what }) { reminders() }
    }

    fun askToNotify() { if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !asking) { answers = place(); asking = true; requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) } }

    private fun findFile(q: String) {
        if (!Environment.isExternalStorageManager(Environment.getExternalStorageDirectory())) {
            say {
                it.addView(text("Finding files needs All files access.", WARN))
                it.addView(row("tap to allow") { if (!start(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")), quiet = true)) start(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) })
            }
            return
        }
        tell("Looking for $q...", DIM)
        val here = place()
        thread {
            val base = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            val found = ArrayList<Triple<File, String?, Uri>>()
            val ok = runCatching {
                contentResolver.query(base, arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.MIME_TYPE),
                    "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? ESCAPE '\\'", arrayOf(like), "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")?.use {
                    while (it.moveToNext() && found.size < 20) { val f = File(it.getString(1) ?: continue); if (f.isFile) found += Triple(f, it.getString(2), ContentUris.withAppendedId(base, it.getLong(0))) }
                }
            }.isSuccess
            main.post {
                if (isDestroyed) return@post
                here { if (!ok) tell("Files could not be searched.", WARN) else if (found.isEmpty()) tell("No file name contains $q.", WARN) else say { o -> found.forEach { (f, type, uri) -> o.addView(row(f.name, f.parentFile?.name.orEmpty()) { start(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }) } } }
            }
        }
    }

    // ---- commands that need Shizuku. Without it they open the right settings page.

    private fun switch(what: String, on: Boolean) {
        val word = if (on) "on" else "off"
        shell(listOf("svc", what, if (on) "enable" else "disable"), "$what $word") {
            start(Intent(when (what) { "wifi" -> Settings.Panel.ACTION_WIFI; "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS; else -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY }))
        }
    }

    private fun kill(x: App) = shell(listOf("am", "force-stop", "--user", x.user.hashCode().toString(), x.pkg), "${x.label} stopped") { details(x) }

    private fun shell(command: List<String>, done: String, otherwise: () -> Unit) { val here = place(); Shell.run(this, command) { r ->
        if (!isDestroyed) here { when (r) {
            Shell.OK -> tell(done)
            Shell.NOT_RUNNING -> { otherwise(); tell("Shizuku is not running, so here is the settings page instead.", WARN) }
            Shell.REFUSED -> tell("Allow CLI Launcher in the Shizuku app, then try again.", WARN)
            else -> tell("That did not work: $r", WARN)
        } }
    } }

    /** Asks Shizuku for permission by running a command that does nothing. */
    fun allowShell(then: () -> Unit) = Shell.run(this, listOf("true")) { r ->
        if (isDestroyed) return@run
        when (r) { Shell.OK -> then(); Shell.NOT_RUNNING -> tell("Start Shizuku first. AnkiDroid keeps its pictures and sounds where other apps can't read them.", WARN); Shell.REFUSED -> tell("Allow CLI Launcher in the Shizuku app, then try again.", WARN); else -> tell("That did not work: $r", WARN) }
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        val ok = r.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (code == 1 || code == 2) asking = false
        answers {
            if (code == 1 && !ok) tell("Without notifications, timers and reminders can't alert you.", WARN)
            if (code == 2) afterPermission?.let { afterPermission = null; if (ok) it() else tell("That needs permission for $without.", WARN) }
        }
        nextStep()
    }

    // ---- setup

    private var setupShowing = false
    private fun notesAllowed() = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    private fun isHome() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
    private fun missing() = buildList { if (!isHome()) add("home"); if (!notesAllowed()) add("notes") }
    private fun askNotes() = start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, NoteListener::class.java).flattenToString()))

    private fun setup() {
        say {
            it.addView(text("Setup. Type help for commands.", DIM))
            it.addView(row("home app", if (isHome()) "on" else "tap to set") { askHome(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME)) })
            it.addView(row("notifications", if (notesAllowed()) "on" else "tap to allow") { askNotes() })
        }
        setupShowing = true
    }

    /** Android only accepts the home app request from startActivityForResult. */
    @Suppress("DEPRECATION")
    private fun askHome(i: Intent) { try { startActivityForResult(i, 3) } catch (e: Exception) { start(Intent(Settings.ACTION_HOME_SETTINGS)) } }

    companion object {
        const val TASKS = "tasks"
        private const val NEW_FILE = 7
        private const val SAVE_SETTINGS = 9
        private const val READ_SETTINGS = 10
        /** The percentage from which a device's battery is shown as low. */
        private const val LOW = 20
        private const val QUIET = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        private const val COMMAND = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        /** A command from the floating prompt for the home screen to run. */
        private var next: String? = null
        /** What to say once the screen has been built again. */
        private var greeting: String? = null
        private const val OLD_FILE = 8
        private val ICONS = listOf("off", "colour", "green")
        val HELP = """
            <app>                open it
            <app> <shortcut>     such as outlook new
            2400/3               work out a sum
            25.4mm in            convert units
            weight 2400x1200x6   plate, in mm
            310ub40.4 6m x4      steel by the metre: ub, uc, pfc
            100x50x3 rhs 6m      also shs, chs, ea, ua, flat
            tap m12, bolt m12    drill, spanner and hole
            tap 1/2 unc          or unf, and bolt 1/2
            timer 10, timer off
            alarm 6:30
            remind 3pm <what>    adds a task that rings
            reminders            tasks with a time
            today, tomorrow
            event fri 2pm <what>
            note <text>, notes, note del 1
            task <text>, tasks
            task <text> fri 2pm  with when it is due
            task <text> every fri 2pm  to repeat it
            task <text> every mon wed fri
            task <text> 5 times a week   on any days
            search <words>       notes and tasks
            done, done week      what you ticked
            did gym yesterday    if you forgot to tick it, also did gym fri
            did, did gym         choose what, or which day
            checked              marks the list as checked today
            check 7am, check off when to ask for that
            week                 weekly review: done, overdue, next
            palace               the mind palace, or hold the >
            streak, streak gym   how many in a row
            list <word> = <task>, <task>
            lists, list del <word>
            widgets
            call <name or number>
            text <name> <message>
            nav <address>
            web <search>
            dict <word>          in CLI Dictionary
            find <file>
            wifi on, bluetooth off, data off
            kill <app>
            torch
            clear                notifications
            quiet <app>, loud <app>  fold its notifications
            apps, icons          the drawer
            fav <app>, unfav <app>
            play, pause, next, prev
            background black, green, colour or image
            transparency 50      boxes over a picture
            transparency sidebars 30
            desk                 desk mode
            alias <word> = <app>, unalias <word>
            move <app> <folder>
            hide <app>, unhide
            routine <word> = <command>, <command>
            routines, routine del <word>
            button 1 <command>   choose what buttons 1 to 3 do
            front 1 <command>    the same for the front screen
            tile 1 <command>     the same for the pull-down panel
            watch 1 <command>    the same for a Pebble watch
            options, setup, version
            log                  what went wrong
            options look         straight to one page
        """.trimIndent()
    }
}
