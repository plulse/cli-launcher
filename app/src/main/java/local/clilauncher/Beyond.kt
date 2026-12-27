package local.clilauncher

import android.app.Activity
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.WallpaperColors
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.service.wallpaper.WallpaperService
import android.text.TextPaint
import android.text.TextUtils
import android.view.SurfaceHolder
import android.view.View
import android.widget.Toast
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.util.Date
import java.util.Locale

// The parts of the launcher that show up elsewhere on the phone.

/** The prompt on its own, over whatever app is open. Android opens it as the digital assistant. Other apps can open it too, so it takes nothing from them. */
open class PromptActivity : MainActivity() {
    override val floating get() = true
    override fun begin(i: Intent) = ready("", false)
}

/** The same, for the launcher's own tiles and menus, which can hand it something to run or show. Other apps can't open this one. */
class RunActivity : PromptActivity() {
    override fun begin(i: Intent) {
        i.getStringExtra(TEXT)?.let { ask(it); return }
        i.getStringArrayListExtra(SHOW)?.let { show(it) } ?: ready(i.getStringExtra(RUN).orEmpty(), true)
    }
    companion object {
        const val RUN = "run"
        const val SHOW = "show"
        const val TEXT = "text"
        fun intent(c: Context) = Intent(c, RunActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** Text that was selected or shared in another app. It is only ever kept or read for a date or size, never run as a command. */
class TextActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val text = listOfNotNull(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
            .joinToString(" ").replace(Regex("\\s+"), " ").trim().take(LONGEST)
        val what = componentName.className.substringAfterLast('.').removePrefix("Text").removePrefix("Share")
        if (text.isEmpty()) Menus.toast(this, "There is no text in that.")
        else if (what == "Any") startActivity(RunActivity.intent(this).putExtra(RunActivity.TEXT, text))
        else Menus.use(this, what, text)
        finish()
    }
    private companion object { const val LONGEST = 5000 }
}

/** The launcher's entries in other apps' text and share menus. Android remembers which are switched on. */
object Menus {
    val text = listOf("TextNote" to "save as note", "TextUnits" to "convert units", "TextEvent" to "add event", "TextAny" to "one entry, asks which")
    val share = listOf("ShareNote" to "note", "ShareTask" to "task", "ShareUnits" to "units", "ShareEvent" to "event", "ShareAny" to "one entry, asks which")
    private fun part(c: Context, name: String) = ComponentName(c.packageName, "local.clilauncher.$name")

    fun on(c: Context, name: String) = when (c.packageManager.getComponentEnabledSetting(part(c, name))) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> !name.endsWith("Any")
        else -> c.packageManager.getComponentEnabledSetting(part(c, name)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }
    fun set(c: Context, name: String, on: Boolean) = c.packageManager.setComponentEnabledSetting(part(c, name),
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)

    fun use(a: Activity, what: String, text: String) { when (what) {
        "Units" -> Units.common(text).let { l -> if (l.isEmpty()) toast(a, "No size with a unit in that, such as 25 mm.") else a.startActivity(RunActivity.intent(a).putStringArrayListExtra(RunActivity.SHOW, ArrayList(l))) }
        "Event" -> try { a.startActivity(Agenda.create(Booking.within(text, LocalDateTime.now()), text.take(120)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { toast(a, "No calendar app can do that.") }
        "Task" -> { val now = LocalDateTime.now(); val p = Plan.shared(text, now); Notebook(Store(a)).add(false, p.text, p.due, p.repeat); toast(a, if (p.due == null) "task added" else "task added, " + p.words(now)) }
        else -> { Notebook(Store(a)).add(true, text); toast(a, "note saved") }
    } }
    fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()
}

/** Buttons in the pull-down panel. Each runs a command the user chose. */
abstract class CliTile(private val n: Int) : TileService() {
    private val command get() = Store(this).tiles[n]

    override fun onStartListening() = show()
    override fun onTileAdded() = show()

    private fun show() {
        val t = qsTile ?: return; val q = command; val end = Store(this).timerEnd; val on = Cmd.parse(q) is Cmd.Timer && end > System.currentTimeMillis()
        t.label = q; t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.subtitle = if (on) "until " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(end)) else ""
        t.contentDescription = q; t.updateTile()
    }

    override fun onClick() {
        val q = command
        when (val c = Cmd.parse(q)) {
            is Cmd.Timer -> { Timer.set(this, if (Store(this).timerEnd > 0) 0 else System.currentTimeMillis() + (c.minutes * 60_000).toLong()); show() }
            Cmd.Torch -> Torch.flip(this)
            // Anything else can say private things, so a locked phone asks to be unlocked first.
            else -> unlockAndRun { open(q) }
        }
    }

    @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
    private fun open(q: String) {
        val i = RunActivity.intent(this).putExtra(RunActivity.RUN, q)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 100 + n, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) else startActivityAndCollapse(i)
    }

    companion object {
        val all = listOf(Tile1::class.java, Tile2::class.java, Tile3::class.java, Tile4::class.java)
        fun refresh(c: Context) = all.forEach { runCatching { requestListeningState(c, ComponentName(c, it)) } }
    }
}
class Tile1 : CliTile(0)
class Tile2 : CliTile(1)
class Tile3 : CliTile(2)
class Tile4 : CliTile(3)

/** What the live wallpaper and the screen saver draw. */
class Face(private val c: Context) {
    private val dp = c.resources.displayMetrics.density
    private val sp = c.resources.displayMetrics.scaledDensity
    private val edge = Paint().apply { color = DARK; style = Paint.Style.STROKE; strokeWidth = dp }
    private val fill = Paint()
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = c.hack }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = c.hackBold; color = FG }

    /** Anyone can pick up a locked phone, so then it only says how many tasks there are. */
    fun lines(locked: Boolean): List<String> {
        val l = Notebook(Store(c)).tasks.filter { !it.ticked(java.time.LocalDate.now()) }
        return if (l.isEmpty()) listOf("nothing to do") else if (locked) listOf("${l.size} to do") else l.take(5).map { "[ ] " + it.short(java.time.LocalDate.now()) } + if (l.size > 5) listOf("and ${l.size - 5} more") else emptyList()
    }

    /** [clock] is left out where the lock screen already has one. [y] is where the top goes. Gives back where it ends, and without a canvas only works that out. */
    fun draw(g: Canvas?, now: Long, clock: Boolean, locked: Boolean, x: Float, y: Float, wide: Float): Float {
        g?.drawColor(Color.BLACK); ink.textSize = 15 * sp
        val high = 22 * sp; var at = y
        fun box(title: String, inside: Float): Float {
            val top = at + ink.textSize * .4f; g?.drawRect(x, top, x + wide, top + inside + 24 * dp, edge)
            fill.color = Color.BLACK; g?.drawRect(x + 10 * dp, top - 2 * dp, x + 22 * dp + ink.measureText(title), top + 2 * dp, fill)
            ink.color = DIM; g?.drawText(title, x + 16 * dp, top + ink.textSize * .35f, ink); at = top + inside + 34 * dp; return top + 14 * dp
        }
        fun line(s: String, y: Float, colour: Int = FG) { ink.color = colour; g?.drawText(TextUtils.ellipsize(s, ink, wide - 24 * dp, TextUtils.TruncateAt.END).toString(), x + 12 * dp, y + 15 * sp, ink) }
        if (clock) {
            val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)); big.textSize = 100f; big.textSize = 100f * (wide - 24 * dp) / big.measureText(hm)
            val top = box("clock", big.textSize * .75f + high); g?.drawText(hm, x + 12 * dp, top + big.textSize * .75f, big); line(SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now)).lowercase(), top + big.textSize * .75f + 8 * dp)
        }
        val m = c.getSystemService(BatteryManager::class.java); val pc = m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        var top = box("battery", high + 10 * dp); line("$pc%" + if (m.isCharging) " charging" else "", top)
        fill.color = DARK; g?.drawRect(x + 12 * dp, top + high, x + wide - 12 * dp, top + high + 8 * dp, fill); fill.color = FG; g?.drawRect(x + 12 * dp, top + high, x + 12 * dp + (wide - 24 * dp) * pc / 100, top + high + 8 * dp, fill)
        val end = Store(c).timerEnd
        if (end > 0) { top = box("timer", high); line(Timer.text(end, now), top, if (end <= now) WARN else FG) }
        val l = lines(locked); top = box("tasks", high * l.size); l.forEachIndexed { i, s -> line(s, top + high * i) }
        return at - 10 * dp
    }

    fun next(now: Long) = if (Store(c).timerEnd > now) 1000 - now % 1000 else 60_000 - now % 60_000
}

class CliWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine = Screen()

    private inner class Screen : Engine() {
        private val main = Handler(Looper.getMainLooper())
        private val face = Face(this@CliWallpaper)
        private val tick = Runnable { draw() }
        private val changed = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = draw() }
        private var listening = false

        /** Nothing runs while it can't be seen, so it costs next to no battery. */
        override fun onVisibilityChanged(on: Boolean) {
            if (on == listening) { if (on) draw(); return }
            listening = on
            if (on) { registerReceiver(changed, IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_SCREEN_ON) }); draw() }
            else { unregisterReceiver(changed); main.removeCallbacks(tick) }
        }
        override fun onSurfaceRedrawNeeded(h: SurfaceHolder) = draw()
        override fun onSurfaceChanged(h: SurfaceHolder, f: Int, w: Int, t: Int) = draw()
        override fun onDestroy() { if (listening) unregisterReceiver(changed); listening = false; main.removeCallbacks(tick); super.onDestroy() }
        override fun onComputeColors() = WallpaperColors(Color.valueOf(FG), Color.valueOf(DARK), Color.valueOf(Color.BLACK))

        private fun draw() {
            main.removeCallbacks(tick)
            val now = System.currentTimeMillis(); val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
            val g = try { surfaceHolder.lockCanvas() } catch (e: Exception) { null }
            if (g != null) try {
                val edge = g.width * .08f
                // Samsung's clock and widgets fill the top of the lock screen.
                face.draw(g, now, !locked, locked, edge, g.height * if (locked) .42f else .12f, g.width - edge * 2)
            } finally { runCatching { surfaceHolder.unlockCanvasAndPost(g) } }
            if (isVisible) main.postDelayed(tick, face.next(now))
        }
    }
}

/** Shown while charging, if chosen as the screen saver. It drifts a little each minute so that nothing burns into the screen. */
class CliDream : DreamService() {
    private var view: FaceView? = null
    override fun onAttachedToWindow() { super.onAttachedToWindow(); isInteractive = false; isFullscreen = true; isScreenBright = false; view = FaceView(this).also { setContentView(it) } }
    override fun onDreamingStarted() { super.onDreamingStarted(); view?.on = true }
    override fun onDreamingStopped() { view?.on = false; super.onDreamingStopped() }
}

class FaceView(c: Context) : View(c) {
    private val face = Face(c)
    var on = false; set(v) { field = v; invalidate() }
    var now: () -> Long = System::currentTimeMillis
    override fun onDraw(g: Canvas) {
        val t = now(); val minute = t / 60_000
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val wide = minOf(width, height) * .8f; val high = face.draw(null, t, true, locked, 0f, 0f, wide)
        // On its side the phone is too short for all of it at full size.
        val k = minOf(1f, height * .84f / high)
        val left = width * .03f + (width * .94f - wide * k) * (minute % 7) / 6; val top = height * .05f + (height * .9f - high * k) * (minute % 11) / 10
        g.drawColor(Color.BLACK); g.save(); g.translate(left, top); g.scale(k, k); face.draw(g, t, true, locked, 0f, 0f, wide); g.restore()
        if (on) postInvalidateDelayed(face.next(t))
    }
}
