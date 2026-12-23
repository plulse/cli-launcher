package local.clilauncher

import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fills the whole front screen. It opens from the clock on the widget, and also shows while locked. */
class CoverActivity : Activity() {
    private lateinit var store: Store
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var status: TextView
    private lateinit var notes: LinearLayout
    private lateinit var favourites: LinearLayout
    private lateinit var song: TextView
    private lateinit var play: TextView
    private lateinit var timer: TextView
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
            timer.text = if (end > 0) "stop" else "5 min"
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
        window.insetsController?.hide(WindowInsets.Type.statusBars())
    }

    override fun onStart() { super.onStart(); NoteFeed.watchers += changed; music.start(); showNotes(); showFavourites(); main.removeCallbacks(tick); tick.run() }
    override fun onStop() { super.onStop(); NoteFeed.watchers -= changed; music.stop(); main.removeCallbacks(tick) }

    /** Opening the phone can carry this over to the main screen, where the launcher already is. */
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); if (where() != screen) finish() }

    private fun where() = runCatching { display?.displayId }.getOrNull() ?: 0

    private fun build(): View {
        clock = text("", FG, 60f).apply { typeface = hackBold; includeFontPadding = false; maxLines = 1 }
        date = text(""); status = text("", DIM); song = text("", DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE }
        notes = column(); favourites = column()
        fun key(s: String, tap: () -> Unit) = button(s, tap = tap).apply { background = LayerDrawable(arrayOf(pressable(), outline())); setPadding(0, 0, 0, 0); textSize = 14f; maxLines = 1 }
        play = key("play") { music.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        timer = key("5 min") { Timer.set(this, if (store.timerEnd > 0) 0 else System.currentTimeMillis() + 5 * 60_000); main.removeCallbacks(tick); tick.run() }
        val keys = LinearLayout(this).apply {
            listOf(key("prev") { music.press(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }, play, key("next") { music.press(KeyEvent.KEYCODE_MEDIA_NEXT) }, timer, key("close") { finish() })
                .forEachIndexed { i, k -> addView(k, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(6) }) }
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(clock, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(column().apply { gravity = Gravity.END; addView(date, LinearLayout.LayoutParams(WRAP, WRAP)); addView(status, LinearLayout.LayoutParams(WRAP, WRAP)) })
        }
        return column().apply {
            setBackgroundColor(Color.BLACK)
            addView(top); addView(line())
            addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(column().apply { addView(notes); addView(line()); addView(favourites) }) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(song); addView(keys)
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
        if (!BuildConfig.NOTES) return
        val g = NoteFeed.groups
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

    private fun showMusic() {
        song.text = music.title ?: ""; song.setTextColor(DIM); song.visibility = if (music.title == null) View.GONE else View.VISIBLE
        play.text = if (music.playing) "pause" else "play"
    }
}
