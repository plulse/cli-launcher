package local.clilauncher

import android.app.Activity
import android.app.ActivityOptions
import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.LayerDrawable
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Fills the whole front screen. It opens from the clock on the widget, and also shows while locked. */
class CoverActivity : Activity() {
    private lateinit var store: Store
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var status: TextView
    private lateinit var notes: LinearLayout
    private lateinit var favourites: LinearLayout
    private lateinit var song: TextView
    private lateinit var keys: List<TextView>
    private lateinit var body: LinearLayout
    private lateinit var extra: LinearLayout
    private lateinit var shut: TextView
    private lateinit var scroll: ScrollView
    private lateinit var music: Music
    private val main = Handler(Looper.getMainLooper())
    private var screen = 0
    private val changed: () -> Unit = { showNotes() }
    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val end = store.timerEnd
            clock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
            date.text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now)).lowercase()
            val charge = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            status.text = listOfNotNull(if (charge in 0..100) "$charge%" else null, if (end > 0) "timer ${Timer.text(end, now)}" else null).joinToString(", ")
            nameKeys()
            main.postDelayed(this, if (end > now) 1000 - now % 1000 else 60_000 - now % 60_000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this)
        screen = where()
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        music = Music(this) { showMusic() }
        setContentView(build())
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        window.insetsController?.hide(WindowInsets.Type.statusBars())
    }

    override fun onStart() { super.onStart(); NoteFeed.watchers += changed; music.start(); showNotes(); showFavourites(); main.removeCallbacks(tick); tick.run() }
    override fun onStop() { super.onStop(); home(); NoteFeed.watchers -= changed; music.stop(); main.removeCallbacks(tick) }

    /** Opening the phone can carry this over to the main screen, where the launcher already is. */
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); if (where() != screen) finish() }

    private fun where() = runCatching { display?.displayId }.getOrNull() ?: 0

    private fun build(): View {
        clock = text("", FG, 60f).apply { typeface = hackBold; includeFontPadding = false; maxLines = 1 }
        date = text(""); status = text("", DIM); song = text("", DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE }
        notes = column(); favourites = column()
        fun key(s: String, tap: () -> Unit) = button(s, tap = tap).apply { background = LayerDrawable(arrayOf(pressable(), outline())); setPadding(0, 0, 0, 0); textSize = 14f; maxLines = 1 }
        keys = store.frontButtons.indices.map { i -> key("") { press(store.frontButtons[i]) }.apply { ellipsize = android.text.TextUtils.TruncateAt.END; setOnLongClickListener { unlocked { choose(i) }; true } } }
        shut = key("close") { back() }
        val bottom = LinearLayout(this).apply { (keys + shut).forEachIndexed { i, k -> addView(k, LinearLayout.LayoutParams(0, dp(44), 5f).apply { if (i > 0) marginStart = dp(6) }) } }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(clock, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(column().apply { gravity = Gravity.END; addView(date, LinearLayout.LayoutParams(WRAP, WRAP)); addView(status, LinearLayout.LayoutParams(WRAP, WRAP)) })
        }
        return column().apply {
            setBackgroundColor(Color.BLACK)
            addView(top); addView(line())
            body = column().apply { addView(notes); addView(line()); addView(favourites) }
            extra = column().apply { visibility = View.GONE }
            scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(column().apply { addView(body); addView(extra) }) }
            addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(song); addView(bottom)
            setOnApplyWindowInsetsListener { v, i -> v.setPadding(dp(20), dp(16), dp(20), clear(i) + dp(8)); WindowInsets.CONSUMED }
        }
    }

    /** How much to leave empty at the bottom, where the front cameras are. */
    private fun clear(i: WindowInsets): Int {
        val high = resources.displayMetrics.heightPixels
        val cameras = i.displayCutout?.boundingRects.orEmpty().filter { it.top > high / 2 }
        val bars = i.getInsets(WindowInsets.Type.navigationBars()).bottom
        // If the phone doesn't say where they are, leave the share of the screen they take up on a Flip 7.
        return maxOf(bars, if (cameras.isNotEmpty()) high - cameras.minOf { it.top } else if (screen != 0) high * 19 / 100 else 0)
    }

    private fun options() = ActivityOptions.makeBasic().setLaunchDisplayId(screen)

    /** Asks for the fingerprint or PIN first if the phone is locked. */
    private fun unlocked(then: () -> Unit) {
        val k = getSystemService(KeyguardManager::class.java)
        if (!k.isKeyguardLocked) { then(); return }
        k.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() { override fun onDismissSucceeded() { showNotes(); then() } })
    }

    private fun showNotes() {
        notes.removeAllViews()
        val g = NoteFeed.inOrder(this)
        if (g.isEmpty()) notes.addView(text(if (NoteFeed.service == null) "notifications not connected" else "no notifications", DIM).apply { setPadding(0, dp(10), 0, dp(10)) })
        // Anyone can pick up a locked phone, so it only shows how many there are.
        val private = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        g.take(3).forEach { n -> notes.addView(row(CoverWidget.label(this, n.pkg), if (private) "${n.items.size}" else n.items[0].title.replace('\n', ' '), indent = 0) { unlocked { NoteFeed.open(this, n, screen) } }) }
        if (g.size > 3) notes.addView(text("and ${g.size - 3} more", DIM))
    }

    private fun showFavourites() {
        favourites.removeAllViews()
        CoverWidget.favourites(this).take(8).chunked(2).forEach { p ->
            favourites.addView(LinearLayout(this).apply {
                p.forEach { (name, i) -> addView(row(name, indent = 0) { unlocked { open(name, i) } }, LinearLayout.LayoutParams(0, WRAP, 1f)) }
                if (p.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            })
        }
    }

    private fun open(name: String, i: Intent) {
        try { startActivity(i, options().toBundle()) } catch (e: Exception) { song.visibility = View.VISIBLE; song.text = "$name can't open here"; song.setTextColor(WARN) }
    }

    // ---- the buttons along the bottom

    private fun nameKeys() = keys.zip(store.frontButtons).forEach { (b, q) ->
        val c = Cmd.parse(q)
        b.text = if (q == "play") (if (music.playing) "pause" else "play") else if (c is Cmd.Timer) (if (store.timerEnd > 0) "stop" else q.substringAfter(' ') + " min") else q.substringBefore(' ')
        b.layoutParams = (b.layoutParams as LinearLayout.LayoutParams).apply { weight = b.text.length.coerceIn(5, 9).toFloat() }
    }

    /** Shows something in place of the notifications and favourites, until back is pressed. */
    private fun instead(title: String, fill: (LinearLayout) -> Unit) {
        extra.removeAllViews(); extra.addView(text(title, DIM).apply { setPadding(0, dp(6), 0, dp(4)) }); fill(extra)
        extra.visibility = View.VISIBLE; body.visibility = View.GONE; shut.text = "back"; scroll.scrollTo(0, 0)
    }
    private fun home() { extra.removeAllViews(); extra.visibility = View.GONE; body.visibility = View.VISIBLE; shut.text = "close" }
    private fun back() { if (extra.visibility == View.VISIBLE) home() else finish() }
    private fun say(s: String) = instead(s) {}

    private fun press(q: String) {
        when (val c = Cmd.parse(q)) {
            is Cmd.Media -> music.press(when (c.key) { "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE })
            is Cmd.Timer -> { Timer.set(this, if (store.timerEnd > 0) 0 else System.currentTimeMillis() + (c.minutes * 60_000).toLong()); main.removeCallbacks(tick); tick.run() }
            Cmd.TimerOff -> { Timer.set(this, 0); main.removeCallbacks(tick); tick.run() }
            Cmd.Torch -> if (Torch.flip(this) == null) say("The torch is not available right now.")
            Cmd.Clear -> NoteFeed.dismiss(NoteFeed.groups.flatMap { it.items })
            // These say private things, so they wait for the phone to be unlocked.
            is Cmd.Agenda -> unlocked { agenda(c.tomorrow) }
            Cmd.Tasks -> unlocked { tasks() }
            Cmd.Reminders -> unlocked { instead("reminders") { o -> Reminders.coming(this).ifEmpty { o.addView(text("none")); emptyList() }.forEach { r -> o.addView(row(r.at.format(DateTimeFormatter.ofPattern("EEE HH:mm")).lowercase() + " " + r.what, indent = 0) {}) } } }
            Cmd.Checked -> { Check.mark(this); say("task list checked") }
            is Cmd.Open -> unlocked { app(c.query) }
            else -> say("$q does not work on the front screen.")
        }
    }

    private fun agenda(tomorrow: Boolean) {
        val word = if (tomorrow) "tomorrow" else "today"
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) { say("Type today on the main screen first, to allow the calendar."); return }
        val l = Agenda.read(this, LocalDate.now().plusDays(if (tomorrow) 1 else 0))
        if (l == null) { say("The calendar could not be read."); return }
        val due = Agenda.due(this, tomorrow)
        instead(word) { o -> if (l.isEmpty() && due.isEmpty()) o.addView(text("nothing on")); l.forEach { e -> o.addView(row(e.time + " " + e.title, indent = 0) { open("calendar", Intent(Intent.ACTION_VIEW, e.uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) }
            due.forEach { t -> o.addView(row("[ ] " + t.short(LocalDate.now()), indent = 0) { if (t.resting(LocalDate.now())) say("That one is already done today.") else { Notebook(store).tick(t.id); agenda(tomorrow) } }) } }
    }

    private fun tasks(title: String = "tasks"): Unit = instead(title) { o ->
        val book = Notebook(store); val l = book.tasks
        if (l.isEmpty()) o.addView(text("nothing to do"))
        val today = LocalDate.now()
        if (Check.waiting(this)) o.addView(row("morning check", "mark as checked", indent = 0) { Check.mark(this); tasks() })
        l.sortedBy { it.ticked(today) }.forEach { t -> o.addView(row((if (t.ticked(today)) "[x] " else "[ ] ") + t.short(today), indent = 0) { val next = book.tick(t.id); if (next == null) tasks() else tasks("done, $next") }) }
    }

    /** Finding an app by name means reading the whole list, so it is done off the main thread. */
    private fun app(q: String) = thread {
        val a = Apps(this, store).apply { use(load()) }
        val x = a.find(q).firstOrNull()
        main.post { if (!isDestroyed) try { if (x == null) say("Not found: $q") else a.open(x, options().toBundle()) } catch (e: Exception) { say("$q can't open here") } }
    }.let {}

    private fun choose(i: Int) = instead("button ${i + 1}. For an app, type front ${i + 1} <app> on the main screen") { o ->
        Front.choices.chunked(3).forEach { l ->
            o.addView(LinearLayout(this).apply {
                l.forEach { q -> addView(button(q, store.frontButtons[i] == q) { store.frontButtons = store.frontButtons.mapIndexed { k, x -> if (k == i) q else x }; nameKeys(); home() }, LinearLayout.LayoutParams(0, WRAP, 1f)) }
            })
        }
    }

    private fun showMusic() {
        song.text = music.title ?: ""; song.setTextColor(DIM); song.visibility = if (music.title == null) View.GONE else View.VISIBLE
        nameKeys()
    }
}
