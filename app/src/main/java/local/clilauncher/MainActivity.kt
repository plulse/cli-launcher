package local.clilauncher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var store: Store
    lateinit var apps: Apps private set
    private lateinit var drawer: Drawer
    private lateinit var home: ScrollView
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var battery: TextView
    private lateinit var bar: Bar
    private lateinit var timer: TextView
    private lateinit var notes: LinearLayout
    private lateinit var favourites: LinearLayout
    private lateinit var out: LinearLayout
    private lateinit var outScroll: ScrollView
    private lateinit var hits: LinearLayout
    private lateinit var prompt: EditText
    private lateinit var appsButton: TextView
    private val main = Handler(Looper.getMainLooper())
    private val history = ArrayList<String>()
    private var at = 0
    private var torch = false
    private var callAfterPermission: String? = null
    private var swipeFrom = -1f
    val drawerOpen get() = drawer.visibility == View.VISIBLE

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            clock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
            date.text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now)).lowercase()
            val end = store.timerEnd
            timer.text = Timer.text(end, now)
            timer.setTextColor(if (end in 1..now) WARN else FG)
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
        setContentView(build())
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        apps.watch(changes)
        Timer.schedule(this)
        say { it.addView(text("Loading apps...", DIM)) }
        reload(first = true)
    }

    override fun onDestroy() { apps.unwatch(changes); super.onDestroy() }

    override fun onResume() {
        super.onResume()
        NoteFeed.watchers += notesChanged
        registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { showBattery(it) }
        main.removeCallbacks(tick); tick.run()
        showNotes()
        if (setupShowing) setup()
    }

    override fun onPause() {
        super.onPause()
        NoteFeed.watchers -= notesChanged
        unregisterReceiver(power)
        main.removeCallbacks(tick)
    }

    /** The home button was pressed while already home. */
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.hasCategory(Intent.CATEGORY_HOME)) { prompt.setText(""); showDrawer(false); hideKeyboard(); home.scrollTo(0, 0) } }

    private fun back() { if (drawerOpen) { prompt.setText(""); showDrawer(false) } else prompt.setText("") ; hideKeyboard() }

    private fun reload(first: Boolean = false) {
        thread {
            val list = apps.load()
            main.post {
                if (isDestroyed) return@post
                apps.use(list); apps.forgetIcons()
                if (store.firstRun) store.favourites = apps.firstFavourites()
                showFavourites(); showNotes(); if (drawerOpen) drawer.refresh()
                if (first) if (missing().isEmpty()) tell("Type help for commands.", DIM) else setup()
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
            v.forEach { addView(it) }
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            addView(clock, LinearLayout.LayoutParams(0, WRAP, 1f)); addView(date)
            setOnClickListener { start(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        }
        val pair = LinearLayout(this).apply {
            val l = panel("battery", battery, bar.apply { layoutParams = LinearLayout.LayoutParams(MATCH, dp(8)).apply { topMargin = dp(4); bottomMargin = dp(4) } })
            val r = panel("timer", timer).apply { setOnClickListener { if (store.timerEnd in 1..System.currentTimeMillis()) { Timer.set(context, 0); tickNow() } } }
            addView(l, LinearLayout.LayoutParams(0, MATCH, 1f).apply { bottomMargin = dp(8); marginEnd = dp(5) })
            addView(r, LinearLayout.LayoutParams(0, MATCH, 1f).apply { bottomMargin = dp(8); marginStart = dp(5) })
        }
        home = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column().apply { addView(panel("clock", top)); addView(pair); if (BuildConfig.NOTES) addView(panel("notifications", notes)); addView(panel("favourites", favourites)) })
        }
        drawer = Drawer(this, apps, store).apply { visibility = View.GONE }
        val screens = FrameLayout(this).apply { addView(home, FrameLayout.LayoutParams(MATCH, MATCH)); addView(drawer, FrameLayout.LayoutParams(MATCH, MATCH)) }

        outScroll = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(dp(330), View.MeasureSpec.AT_MOST))
        }.apply { addView(out.apply { setPadding(0, dp(6), 0, dp(6)) }) }

        prompt = EditText(this).apply {
            id = R.id.prompt; typeface = hack; setTextColor(FG); setHintTextColor(DIM); hint = "app or command"; textSize = 16f; background = null; minHeight = dp(48)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setOnEditorActionListener { _, _, e -> if (e == null || e.action == KeyEvent.ACTION_DOWN) enter(); true }
            setOnKeyListener { _, k, e -> k == KeyEvent.KEYCODE_DPAD_UP && e.action == KeyEvent.ACTION_DOWN && at > 0 && run { setText(history[--at]); setSelection(length()); true } }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) = typed(s.toString())
                override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            })
        }
        appsButton = button("apps") { prompt.setText(""); showDrawer(!drawerOpen) }.apply { background = outline() }
        val line = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text("> ")); addView(prompt, LinearLayout.LayoutParams(0, WRAP, 1f)); addView(appsButton, LinearLayout.LayoutParams(WRAP, dp(44)).apply { topMargin = dp(6); bottomMargin = dp(2) })
        }
        return column().apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            isFocusableInTouchMode = true // stops the prompt taking focus, and the keyboard opening, on its own
            addView(screens, LinearLayout.LayoutParams(MATCH, 0, 1f)); addView(line()); addView(outScroll); addView(hits); addView(line()); addView(line)
            setOnApplyWindowInsetsListener { v, i ->
                val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(s.left + dp(14), s.top + dp(8), s.right + dp(14), s.bottom + dp(4))
                WindowInsets.CONSUMED
            }
        }
    }

    /** Swipe up from the bottom of the home panels opens the drawer. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val p = IntArray(2).also { home.getLocationInWindow(it) }
                swipeFrom = if (!drawerOpen && e.y < p[1] + home.height && !home.canScrollVertically(1)) e.y else -1f
            }
            MotionEvent.ACTION_UP -> if (swipeFrom >= 0 && swipeFrom - e.y > dp(70)) {
                swipeFrom = -1f
                super.dispatchTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                showDrawer(true); return true
            }
        }
        return super.dispatchTouchEvent(e)
    }

    fun showDrawer(on: Boolean) {
        if (on == drawerOpen) return
        if (on) { drawer.reset(); drawer.refresh(); hits.removeAllViews() }
        drawer.visibility = if (on) View.VISIBLE else View.GONE
        home.visibility = if (on) View.GONE else View.VISIBLE
        appsButton.text = if (on) "close" else "apps"
    }

    private fun showBattery(i: Intent) {
        val pc = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        battery.text = if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) "$pc% charging" else "$pc%"
        bar.part = pc / 100f
    }

    fun showFavourites() {
        favourites.removeAllViews()
        val hidden = store.hidden
        val l = store.favourites.mapNotNull { apps.byKey(it) }.filter { it.key !in hidden }
        if (l.isEmpty()) favourites.addView(text("Long press an app in the drawer to add it here.", DIM))
        l.chunked(2).forEach { p ->
            favourites.addView(LinearLayout(this).apply {
                p.forEach { x -> addView(row(x.label) { open(x) }, LinearLayout.LayoutParams(0, WRAP, 1f)) }
                if (p.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            })
        }
    }

    private fun showNotes() {
        if (!BuildConfig.NOTES) return
        notes.removeAllViews()
        if (!notesAllowed()) { notes.addView(row("tap to allow notifications") { askNotes() }); return }
        val g = NoteFeed.groups
        if (g.isEmpty()) notes.addView(text("none", DIM))
        g.take(5).forEach { n ->
            val name = apps.byPackage(n.pkg, n.user)?.label ?: CoverWidget.label(this, n.pkg)
            notes.addView(row(name + if (n.items.size > 1) " ${n.items.size}" else "", n.items[0].title.replace('\n', ' ')) {
                if (!NoteFeed.open(this, n)) apps.byPackage(n.pkg, n.user)?.let { open(it) }
            }.apply { setOnLongClickListener { NoteFeed.dismiss(n.items); true } })
        }
        if (g.size > 5) notes.addView(text("and ${g.size - 5} more", DIM))
    }

    // ---- prompt

    private fun typed(s: String) {
        if (drawerOpen) { drawer.query = s; drawer.refresh(); return }
        hits.removeAllViews()
        if (s.isBlank()) return
        // Only mark an app as what Enter will open when that is true.
        val opens = Cmd.parse(s) is Cmd.Open
        val cut = if (opens) apps.findShortcut(s) else null
        if (cut != null) hits.addView(row(cut.first.label + " " + apps.name(cut.second).lowercase(), "enter", true) { finish { openShortcut(cut.first, cut.second) } })
        apps.find(s).take(3).forEachIndexed { i, x -> val first = i == 0 && opens && cut == null; hits.addView(row(x.label, if (first) "enter" else "", first) { open(x) }) }
    }

    private fun finish(then: () -> Unit) { prompt.setText(""); then() }

    private fun enter() {
        val q = prompt.text.toString().trim()
        if (q.isEmpty()) return
        history += q; at = history.size
        val inDrawer = drawerOpen
        prompt.setText("")
        run(q, inDrawer)
    }

    private fun say(fill: (LinearLayout) -> Unit) { setupShowing = false; out.removeAllViews(); fill(out); outScroll.scrollTo(0, 0) }
    fun tell(s: String, colour: Int = FG) = say { it.addView(text(s, colour)) }

    /** What the prompt last answered. */
    val answer: String get() = (0 until out.childCount).mapNotNull { (out.getChildAt(it) as? TextView)?.text }.joinToString("\n")

    fun run(q: String, inDrawer: Boolean = false) {
        val c = Cmd.parse(q)
        if (inDrawer && c !is Cmd.Apps && c !is Cmd.Icons) showDrawer(false)
        when (c) {
            Cmd.Help -> tell(HELP)
            Cmd.Apps -> showDrawer(true)
            Cmd.Icons -> { store.icons = if (store.icons == 0) 1 else 0; showDrawer(true); drawer.refresh(); tell(if (store.icons == 0) "icons off" else "icons on") }
            Cmd.Unhide -> { store.hidden = emptySet(); showFavourites(); tell("all apps shown") }
            Cmd.Torch -> torch()
            Cmd.Clear -> if (!BuildConfig.NOTES) tell("This is the basic edition, which has no notifications.", WARN) else if (notesAllowed()) { NoteFeed.dismiss(NoteFeed.groups.flatMap { it.items }); tell("notifications cleared") } else tell("Notification access is off. Type setup.", WARN)
            Cmd.Notes -> tell(store.notes.mapIndexed { i, n -> "${i + 1}. $n" }.joinToString("\n").ifEmpty { "No notes yet. Type note <text>." })
            Cmd.Setup -> setup()
            Cmd.Version -> tell("CLI Launcher ${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}, ${BuildConfig.FLAVOR}")
            Cmd.TimerOff -> { Timer.set(this, 0); tickNow(); tell("timer off") }
            is Cmd.Timer -> {
                Timer.set(this, System.currentTimeMillis() + (c.minutes * 60_000).toLong()); tickNow()
                tell("timer set for ${"%.2f".format(Locale.ROOT, c.minutes).trimEnd('0').trimEnd('.')} min")
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
            is Cmd.Note -> { store.notes = store.notes + c.text; tell("saved: ${c.text}") }
            is Cmd.NoteDelete -> store.notes.let { n -> if (c.number in 1..n.size) { store.notes = n.filterIndexed { i, _ -> i != c.number - 1 }; tell("deleted: ${n[c.number - 1]}") } else tell("There is no note ${c.number}.", WARN) }
            is Cmd.Call -> call(c.who)
            is Cmd.Web -> if (!start(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, c.query), quiet = true)) start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(c.query))))
            is Cmd.Alias -> withApp(c.app) { store.aliases = store.aliases + (c.word to it.key); tell("${c.word} now finds ${it.label}") }
            is Cmd.Unalias -> if (c.word in store.aliases) { store.aliases = store.aliases - c.word; tell("removed ${c.word}") } else tell("There is no alias ${c.word}.", WARN)
            is Cmd.Move -> withApp(c.app) { store.folders = store.folders + (it.key to c.folder); tell("${it.label} is now in ${c.folder}/"); reload() }
            is Cmd.Hide -> withApp(c.app) { store.hidden = store.hidden + it.key; showFavourites(); tell("${it.label} hidden. Type unhide to show all apps.") }
            is Cmd.Sum -> if (c.answer != null) tell("= ${c.answer}") else tell("That sum is not complete.", WARN)
            is Cmd.Usage -> tell("Use: ${c.text}", WARN)
            is Cmd.Open -> apps.findShortcut(c.query)?.let { openShortcut(it.first, it.second) } ?: withApp(c.query) { open(it) }
        }
    }

    private fun withApp(q: String, f: (App) -> Unit) { apps.find(q).firstOrNull()?.let(f) ?: tell("Not found: $q. Try help.", WARN) }
    private fun tickNow() { main.removeCallbacks(tick); tick.run() }

    // ---- actions

    private fun start(i: Intent, quiet: Boolean = false): Boolean = try { startActivity(i); true } catch (e: Exception) { if (!quiet) tell("Nothing on this phone can do that.", WARN); false }
    private fun attempt(what: String, f: () -> Unit) = try { f() } catch (e: Exception) { tell("Could not open $what.", WARN) }

    fun open(x: App) { prompt.setText(""); hideKeyboard(); showDrawer(false); tell("opening ${x.label}", DIM); attempt(x.label) { apps.open(x) } }
    fun openShortcut(x: App, s: ShortcutInfo) { hideKeyboard(); showDrawer(false); tell("opening ${x.label} ${apps.name(s).lowercase()}", DIM); attempt(x.label) { apps.open(s) } }
    fun details(x: App) = attempt("app info") { apps.details(x) }
    fun uninstall(x: App) { start(Intent(Intent.ACTION_DELETE, Uri.parse("package:${x.pkg}")).putExtra(Intent.EXTRA_USER, x.user)) }
    private fun hideKeyboard() { prompt.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(prompt.windowToken, 0) }

    private fun torch() {
        val m = getSystemService(CameraManager::class.java)
        try {
            val id = m.cameraIdList.first { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            m.setTorchMode(id, !torch); torch = !torch; tell(if (torch) "torch on" else "torch off")
        } catch (e: Exception) { tell("The torch is not available right now.", WARN) }
    }

    /** Fills in the number and leaves pressing call to the user. */
    @SuppressLint("Range")
    private fun call(who: String) {
        if (who.matches(Regex("[+\\d\\s()*#-]+"))) { start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", who, null))); return }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) { callAfterPermission = who; requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 2); return }
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(who))
        val found = LinkedHashMap<String, String>()
        runCatching {
            contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use {
                while (it.moveToNext() && found.size < 5) found.putIfAbsent(it.getString(1).replace(" ", ""), it.getString(0))
            }
        }
        when (found.size) {
            0 -> tell("No contact matches $who.", WARN)
            1 -> start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", found.keys.first(), null)))
            else -> say { o -> found.forEach { (n, name) -> o.addView(row(name.lowercase(), n) { start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null))) }) } }
        }
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        val ok = r.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (code == 1 && !ok) tell("Without notifications the timer can't make a sound.", WARN)
        if (code == 2) callAfterPermission?.let { callAfterPermission = null; if (ok) call(it) else tell("Calling by name needs contacts. You can still type a number.", WARN) }
    }

    // ---- setup

    private var setupShowing = false
    private fun notesAllowed() = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    private fun isHome() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
    private fun missing() = buildList { if (!isHome()) add("home"); if (BuildConfig.NOTES && !notesAllowed()) add("notes") }
    private fun askNotes() = start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, NoteListener::class.java).flattenToString()))

    private fun setup() {
        say {
            it.addView(text("Setup. Type help for commands.", DIM))
            it.addView(row("home app", if (isHome()) "on" else "tap to set") { askHome(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME)) })
            if (BuildConfig.NOTES) it.addView(row("notifications", if (notesAllowed()) "on" else "tap to allow") { askNotes() })
        }
        setupShowing = true
    }

    /** Android only accepts the home app request from startActivityForResult. */
    @Suppress("DEPRECATION")
    private fun askHome(i: Intent) { try { startActivityForResult(i, 3) } catch (e: Exception) { start(Intent(Settings.ACTION_HOME_SETTINGS)) } }

    companion object {
        val HELP = """
            <app>                open it
            <app> <shortcut>     such as outlook new
            2400/3               work out a sum
            timer 10, timer off
            note <text>, notes, note del 1
            call <name or number>
            web <search>
            torch
            clear                notifications
            apps, icons          the drawer
            alias <word> = <app>, unalias <word>
            move <app> <folder>
            hide <app>, unhide
            setup, version
        """.trimIndent()
    }
}
