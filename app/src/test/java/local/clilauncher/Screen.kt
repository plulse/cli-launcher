package local.clilauncher

import android.app.AlarmManager
import android.app.Notification
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs the real screens on Android 17 at the Flip 7's size, and saves pictures to app/build/shots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h960dp-420dpi")
abstract class Screen {
    protected val app = RuntimeEnvironment.getApplication()
    protected val me = Process.myUserHandle()
    protected lateinit var screen: ActivityController<MainActivity>
    protected val a get() = screen.get()
    protected val prompt get() = a.findViewById<EditText>(R.id.prompt)

    protected fun install(label: String, pkg: String, cat: Int = -1) {
        val ai = ApplicationInfo().apply { packageName = pkg; name = label; nonLocalizedLabel = label; category = cat }
        val act = ActivityInfo().apply { packageName = pkg; name = "$pkg.Main"; nonLocalizedLabel = label; applicationInfo = ai; exported = true }
        val inner = Class.forName("android.content.pm.LauncherActivityInfoInternal").declaredConstructors.maxBy { it.parameterCount }.apply { isAccessible = true }
        val made = inner.newInstance(*inner.parameterTypes.map { t -> when (t) { ActivityInfo::class.java -> act; android.os.UserHandle::class.java -> me; Boolean::class.java -> false
            else -> if (t.simpleName == "IncrementalStatesInfo") t.declaredConstructors.first { it.parameterCount > 1 }.apply { isAccessible = true }.let { k -> k.newInstance(*k.parameterTypes.map { p -> when (p) { Boolean::class.java -> false as Any; Float::class.java -> 1f; else -> 0L } }.toTypedArray()) } else null } }.toTypedArray())
        val outer = LauncherActivityInfo::class.java.declaredConstructors.first { it.parameterTypes.contains(inner.declaringClass) }.apply { isAccessible = true }
        val info = outer.newInstance(*outer.parameterTypes.map { t -> when { t == inner.declaringClass -> made; t == android.content.Context::class.java -> app; t == android.os.UserHandle::class.java -> me; else -> null } }.toTypedArray()) as LauncherActivityInfo
        shadow().addActivity(me, info)
        shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply { packageName = pkg; applicationInfo = ai; activities = arrayOf(act) })
    }
    protected fun shadow() = Shadow.extract<ShadowLauncherApps>(app.getSystemService(LauncherApps::class.java))

    @Before fun start() {
        listOf("Phone" to "com.samsung.android.dialer", "Messages" to "com.google.android.apps.messaging", "TDV" to "com.tefco.tdv", "Outlook" to "com.microsoft.office.outlook",
            "Teams" to "com.microsoft.teams", "Camera" to "com.sec.android.app.camera", "Chrome" to "com.android.chrome", "Maps" to "com.google.android.apps.maps",
            "Spotify" to "com.spotify.music", "Calculator" to "com.sec.android.app.popupcalculator", "Calendar" to "com.samsung.android.calendar", "Settings" to "com.android.settings",
            "Gallery" to "com.sec.android.gallery3d", "My Files" to "com.sec.android.app.myfiles", "YouTube" to "com.google.android.youtube").forEach { install(it.first, it.second) }
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", ComponentName(app, NoteListener::class.java).flattenToString())
        shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_HOME)
        NoteFeed.set(listOf(note("com.microsoft.office.outlook", "Sample: site drawings", 1), note("com.microsoft.office.outlook", "Sample: quote", 2), note("com.google.android.apps.messaging", "Sample: running late", 3)))
        open()
    }
    @After fun stop() { NoteFeed.set(emptyList()) }

    protected fun open() { screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup(); settle() }
    protected fun settle() { repeat(10) { Thread.sleep(20); ShadowLooper.idleMainLooper() } }
    /** Waits for something that is worked out in the background, however busy this computer is. */
    protected fun soon(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 8000; while (!ok()) { assertTrue("$what: ${texts()}", System.currentTimeMillis() < end); settle() } }
    protected fun soon(s: String) = soon("waiting for $s") { s in texts() }
    /** The alarms that are set, without the one for every morning unless [receiver] asks for it. */
    protected fun alarms(receiver: String = ""): List<org.robolectric.shadows.ShadowAlarmManager.ScheduledAlarm> = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.filter { a ->
        val name = shadowOf(a.operation).savedIntent.component?.className.orEmpty(); if (receiver.isEmpty()) !name.endsWith("CheckReceiver") else name.endsWith(receiver) }
    protected fun note(pkg: String, t: String, at: Long) = Note("$pkg$at", pkg, me, t, at, null)
    protected fun type(s: String): String { prompt.setText(s); prompt.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO); settle(); return a.answer }
    protected fun texts(v: View = a.window.decorView): List<String> = if (!v.isShown) emptyList() else when (v) { is TextView -> listOf(v.text.toString()); is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }; else -> emptyList() }
    protected fun find(s: String, v: View = a.window.decorView): View? = if (!v.isShown) null else if (v is TextView && v.text.toString() == s) v else if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { find(s, v.getChildAt(it)) } else null
    protected fun target(s: String): View { var v = find(s) ?: error("no '$s' in ${texts()}"); while (!v.hasOnClickListeners()) v = v.parent as View; return v }
    protected fun tap(s: String) { target(s).performClick(); settle() }
    protected fun shot(name: String, v: View = a.window.decorView) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }


    protected fun picture(): android.net.Uri {
        val b = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 1200f, 1600f, intArrayOf(0xFF2060FF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF7020.toInt()), null, android.graphics.Shader.TileMode.CLAMP) })
        c.drawCircle(600f, 500f, 260f, android.graphics.Paint().apply { color = 0xFFFFE040.toInt() })
        val f = File(app.cacheDir, "pic.png"); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return android.net.Uri.fromFile(f)
    }

    /** Stands in for the phone's contacts, calendar and files. */
    class Fake : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun query(u: android.net.Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = android.database.MatrixCursor(p!!).apply {
            asked = s to a?.toList(); rows.forEach { addRow(it) }
        }
        override fun getType(u: android.net.Uri): String? = null
        override fun insert(u: android.net.Uri, v: android.content.ContentValues?) = null
        override fun delete(u: android.net.Uri, s: String?, a: Array<out String>?) = 0
        override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
        companion object { var rows: List<Array<Any?>> = emptyList(); var asked: Pair<String?, List<String>?>? = null }
    }
    protected fun fake(authority: String, vararg rows: Array<Any?>) { Fake.rows = rows.toList(); Robolectric.buildContentProvider(Fake::class.java).create(authority) }
    protected fun started(): Intent { var last: Intent? = null; while (true) last = shadowOf(a).nextStartedActivity ?: break; return last ?: error("nothing opened") }

    protected fun back() { a.window.decorView.dispatchKeyEvent(android.view.KeyEvent(0, 4)); if (a.sideOpen != null) { MainActivity::class.java.getDeclaredMethod("back").apply { isAccessible = true }.invoke(a) }; settle() }
    /** A slow pull across the screen, ending with a pause so that only the distance counts. */
    protected fun pull(from: Float, to: Float, y: Float = .3f, end: Int = MotionEvent.ACTION_UP) {
        val v = a.window.decorView; val t0 = android.os.SystemClock.uptimeMillis()
        fun at(k: Int, p: Float, t: Long) = a.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + t, k, v.width * p, v.height * y, 0))
        at(MotionEvent.ACTION_DOWN, from, 0); for (i in 1..10) at(MotionEvent.ACTION_MOVE, from + (to - from) * i / 10, i * 60L)
        for (i in 1..5) at(MotionEvent.ACTION_MOVE, to, 600 + i * 60L); if (y == .31f) { settle(); shot("pulling") }; at(end, to, 960); settle(); ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS); settle()
    }

    /** Stands in for AnkiDroid: two decks, and cards that move on when graded. */
    class FakeAnki : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun query(u: android.net.Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = android.database.MatrixCursor(p!!).apply {
            when (u.pathSegments[0]) {
                "decks" -> { addRow(arrayOf<Any>(1L, "Default", "[0,0,0]")); addRow(arrayOf<Any>(7L, deck, counts ?: "[1,4,${cards.size}]")) }
                "schedule" -> { asked = a!!.toList(); if (a[1] == "7") cards.firstOrNull()?.let { addRow(arrayOf<Any>(it.first, 0, "[\"<\u20681\u2069m\",\"<10m\",\"1d\",\"4d\"]")) } }
                "models" -> addRow(arrayOf<Any>(if (u.pathSegments[1] == "77") css else error("no such model")))
                else -> if (u.pathSegments.size == 2) addRow(arrayOf<Any>(77L)) else cards.first { "${it.first}" == u.pathSegments[1] }.let { addRow(arrayOf<Any>(it.second, it.third)) }
            }
        }
        override fun getType(u: android.net.Uri): String? = null
        override fun insert(u: android.net.Uri, v: android.content.ContentValues?) = null
        override fun delete(u: android.net.Uri, s: String?, a: Array<out String>?) = 0
        override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?): Int { graded += v!!.getAsLong("note_id") to v.getAsInteger("answer_ease"); cards = cards.drop(1); return 1 }
        companion object { var css = ""; var deck = "Work::Steel"; var counts: String? = null; var cards: List<Triple<Long, String, String>> = emptyList(); var graded = ArrayList<Pair<Long, Int>>(); var asked: List<String> = emptyList() }
    }
    protected fun anki(vararg c: Triple<Long, String, String>) { FakeAnki.cards = c.toList(); FakeAnki.graded.clear(); install("AnkiDroid", Anki.PKG); Robolectric.buildContentProvider(FakeAnki::class.java).create("com.ichi2.anki.flashcards") }
    protected val q1 = "<style>.card{color:black;background:white}</style><div>Yield strength of <b>Grade 350</b>?</div>"
    protected val q2 = "Density of steel is <span class=\"cloze\" data-ordinal=\"1\">[...]</span><br><img src=\"beam%20one.png\">"

    /** One finger moving sideways over the last box on the home screen. */
    protected fun flick(from: Float, to: Float) {
        fun box(v: View): Pages? = if (v is Pages) v else if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { box(v.getChildAt(it)) } else null
        val b = box(a.window.decorView)!!; val p = IntArray(2).also { b.getLocationInWindow(it) }; pull(from, to, (p[1] + b.height * .5f) / a.window.decorView.height)
    }
}
