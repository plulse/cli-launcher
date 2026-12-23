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
class ScreenTest {
    private val app = RuntimeEnvironment.getApplication()
    private val me = Process.myUserHandle()
    private lateinit var screen: ActivityController<MainActivity>
    private val a get() = screen.get()
    private val prompt get() = a.findViewById<EditText>(R.id.prompt)

    private fun install(label: String, pkg: String, cat: Int = -1) {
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
    private fun shadow() = Shadow.extract<ShadowLauncherApps>(app.getSystemService(LauncherApps::class.java))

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

    private fun open() { screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup(); settle() }
    private fun settle() { repeat(10) { Thread.sleep(20); ShadowLooper.idleMainLooper() } }
    private fun note(pkg: String, t: String, at: Long) = Note("$pkg$at", pkg, me, t, at, null)
    private fun type(s: String): String { prompt.setText(s); prompt.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO); settle(); return a.answer }
    private fun texts(v: View = a.window.decorView): List<String> = if (!v.isShown) emptyList() else when (v) { is TextView -> listOf(v.text.toString()); is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }; else -> emptyList() }
    private fun find(s: String, v: View = a.window.decorView): View? = if (!v.isShown) null else if (v is TextView && v.text.toString() == s) v else if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { find(s, v.getChildAt(it)) } else null
    private fun target(s: String): View { var v = find(s) ?: error("no '$s' in ${texts()}"); while (!v.hasOnClickListeners()) v = v.parent as View; return v }
    private fun tap(s: String) { target(s).performClick(); settle() }
    private fun shot(name: String, v: View = a.window.decorView) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun fullOnly() = org.junit.Assume.assumeTrue(BuildConfig.NOTES)

    @Test fun basicNeverMentionsNotifications() {
        org.junit.Assume.assumeFalse(BuildConfig.NOTES)
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "")
        open(); shot("basic")
        val t = texts()
        assertTrue("$t", "Type help for commands." in t && "phone" in t && t.none { "notification" in it || "Sample" in it })
        val services = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_SERVICES).services
        assertTrue(services.isNullOrEmpty())
    }

    @Test fun homeShowsPanels() {
        fullOnly()
        val t = texts()
        shot("home")
        for (s in listOf("outlook 2", "Sample: quote", "messages", "phone", "tdv", "spotify", "off", "Type help for commands.")) assertTrue("$s in $t", s in t)
        assertEquals(8, Store(app).favourites.size)
    }

    @Test fun promptAnswers() {
        assertEquals("= 800", type("2400/3"))
        assertEquals("saved: check welds", type("note check welds"))
        assertEquals("1. check welds", type("notes"))
        assertEquals("deleted: check welds", type("note del 1"))
        assertTrue(type("zzz").startsWith("Not found: zzz"))
        assertTrue(type("version").startsWith("CLI Launcher ${BuildConfig.VERSION_NAME}"))
        type("help"); shot("help")
        assertEquals("", prompt.text.toString())
    }

    @Test fun opensTheAppItSaysItWill() {
        prompt.setText("ca"); settle(); shot("typing")
        val first = texts().let { it[it.indexOf("enter") - 1] }
        assertEquals("opening $first", type("ca"))
        assertEquals("opening spotify", type("music"))
        // A command that is also part of an app name must not be marked as opening the app.
        prompt.setText("apps"); assertFalse("enter" in texts())
    }

    @Test fun aliasAndMoveAreRemembered() {
        assertEquals("welding now finds my files", type("alias welding = my files"))
        assertEquals("opening my files", type("welding"))
        type("move tdv drawings")
        open(); type("apps"); tap("folders")
        assertTrue("- drawings/" in texts()); shot("folders")
        assertEquals("opening my files", type("welding"))
    }

    @Test fun timerSetsAnAlarmAndRings() {
        assertEquals("timer set for 10 min", type("timer 10"))
        val am = shadowOf(app.getSystemService(AlarmManager::class.java))
        assertEquals(1, am.scheduledAlarms.size)
        assertTrue(texts().any { it.matches(Regex("(10:00|9:\\d\\d)")) })
        TimerReceiver().onReceive(app, Intent())
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        assertEquals("Timer done", nm.allNotifications.single().extras.getString(Notification.EXTRA_TITLE))
        assertEquals("timer off", type("timer off")); assertEquals(0, am.scheduledAlarms.size)
    }

    @Test fun drawerListsHidesAndFavourites() {
        tap("apps"); assertTrue(a.drawerOpen); assertTrue("15 apps" in texts()); shot("drawer")
        target("calculator").performLongClick(); settle(); shot("held")
        tap("+ favourite"); assertEquals(9, Store(app).favourites.size)
        target("calculator").performLongClick(); settle(); tap("hide")
        assertTrue("14 apps, 1 hidden" in texts())
        prompt.setText("zzz"); settle(); assertTrue("0 apps, 1 hidden" in texts())
        type("unhide"); assertFalse(a.drawerOpen); tap("apps"); assertTrue("15 apps" in texts())
        screen.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); assertFalse(a.drawerOpen)
    }

    @Test fun iconsToggle() {
        type("icons"); settle(); shot("icons"); assertEquals(1, Store(app).icons); assertTrue(a.drawerOpen)
        tap("colour"); settle(); assertEquals(2, Store(app).icons); shot("green")
        tap("green"); assertEquals(0, Store(app).icons)
    }

    @Test fun swipeUpOpensTheDrawer() {
        val v = a.window.decorView; val x = v.width / 2f; val y = v.height * .6f
        fun touch(k: Int, y: Float) = a.dispatchTouchEvent(MotionEvent.obtain(0, 0, k, x, y, 0))
        touch(MotionEvent.ACTION_DOWN, y); touch(MotionEvent.ACTION_MOVE, y - 200); touch(MotionEvent.ACTION_UP, y - 400); settle()
        assertTrue(a.drawerOpen)
    }

    @Test fun setupAppearsWhenAccessIsMissing() {
        fullOnly()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "")
        open(); shot("setup")
        assertTrue("tap to allow notifications" in texts()); assertTrue("tap to allow" in texts())
    }

    @Test fun groupSummariesAreNotCountedTwice() {
        fun sbn(id: Int, summary: Boolean): StatusBarNotification {
            val n = Notification.Builder(app, "c").setSmallIcon(R.drawable.ic_fg).setContentTitle("n$id").setGroup("g").setGroupSummary(summary).build()
            return StatusBarNotification("p", "p", id, null, 1, 1, 0, n, me, id.toLong())
        }
        assertEquals(listOf("n1", "n2"), NoteListener.pick(listOf(sbn(0, true), sbn(1, false), sbn(2, false))).map { it.title })
        assertEquals(listOf("n0"), NoteListener.pick(listOf(sbn(0, true))).map { it.title })
    }

    @Test fun buttonsUnderThePrompt() {
        val t = texts(); assertTrue("$t", t.containsAll(listOf("apps", "notes", "timer", "torch", "options")))
        type("note check welds"); tap("notes"); assertTrue("1. check welds" in texts())
        tap("notes"); assertFalse("a second tap closes it", "1. check welds" in texts())
        tap("timer"); shot("timers"); tap("15"); assertEquals("timer set for 15 min", a.answer)
        tap("notes"); tap("+ new note"); assertEquals("note ", prompt.text.toString())
        val low = a.window.decorView.height - IntArray(2).also { prompt.getLocationInWindow(it) }[1] - prompt.height
        assertTrue("the prompt sits above the buttons", low >= 44 * a.resources.displayMetrics.density)
    }

    @Test fun favouritesCanBeChanged() {
        assertEquals("calculator added to favourites", type("fav calculator"))
        val k = Store(app).favourites.last()
        target("calculator").performLongClick(); settle(); shot("arrange"); tap("earlier")
        assertEquals(k, Store(app).favourites.let { it[it.size - 2] })
        tap("remove"); assertFalse(k in Store(app).favourites)
        type("fav calculator"); type("unfav calculator"); assertFalse(k in Store(app).favourites)
    }

    private fun picture(): android.net.Uri {
        val b = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 1200f, 1600f, intArrayOf(0xFF2060FF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF7020.toInt()), null, android.graphics.Shader.TileMode.CLAMP) })
        c.drawCircle(600f, 500f, 260f, android.graphics.Paint().apply { color = 0xFFFFE040.toInt() })
        val f = File(app.cacheDir, "pic.png"); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return android.net.Uri.fromFile(f)
    }

    @Test fun backgrounds() {
        fun corner(): Int { val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); return b.getPixel(3, v.height / 2) }
        assertEquals(android.graphics.Color.BLACK, corner())
        a.useImage(picture()); settle(); settle()
        assertEquals(Background.GREEN, Store(app).background); shot("bg-green")
        corner().let { assertTrue("green shades only, got ${Integer.toHexString(it)}", android.graphics.Color.red(it) == 0 && android.graphics.Color.green(it) > 40) }
        val before = android.graphics.Color.green(corner()); tap("lighter"); assertTrue(android.graphics.Color.green(corner()) > before)
        tap("colour"); settle(); shot("bg-colour"); assertTrue(android.graphics.Color.red(corner()) > 0)
        type("apps"); assertFalse("options closes when the drawer opens", "change picture" in texts()); shot("bg-drawer"); type("version")
        open(); settle(); assertTrue("remembered after a restart", corner() != android.graphics.Color.BLACK)
        assertEquals("background black", type("background black")); assertEquals(android.graphics.Color.BLACK, corner())
        a.useImage(android.net.Uri.fromFile(File("missing"))); settle(); assertEquals("That picture could not be read.", a.answer)
    }

    @Test fun deskModeFollowsTheFold() {
        type("timer 10"); val h = a.window.decorView.height
        val crease = android.graphics.Rect(0, h / 2, a.window.decorView.width, h / 2)
        a.folded(crease); settle(); shot("desk")
        val t = texts(); assertTrue("$t", t.containsAll(listOf("prev", "next", "play", "5 min"))); assertFalse("spotify" in t)
        fun top(s: String) = IntArray(2).also { find(s)!!.getLocationInWindow(it) }[1]
        assertTrue(top("prev") >= h / 2)
        val timer = texts().first { it.startsWith("timer 1") || it.startsWith("timer 9") }; assertTrue(top(timer) + find(timer)!!.height <= h / 2)
        tap("apps"); assertTrue(a.drawerOpen); assertFalse("prev" in texts()); tap("close"); assertTrue("prev" in texts())
        a.folded(null); settle(); assertTrue("spotify" in texts()); assertFalse("prev" in texts())
        type("desk"); assertTrue("prev" in texts()); type("desk"); assertFalse("prev" in texts())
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
    private fun fake(authority: String, vararg rows: Array<Any?>) { Fake.rows = rows.toList(); Robolectric.buildContentProvider(Fake::class.java).create(authority) }
    private fun started(): Intent { var last: Intent? = null; while (true) last = shadowOf(a).nextStartedActivity ?: break; return last ?: error("nothing opened") }

    @Test fun textAndCallFillInButNeverSend() {
        fake("com.android.contacts", arrayOf("Sam Sample", "0491 570 006")); shadowOf(app).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        type("text sam running late"); started().let { assertEquals(Intent.ACTION_SENDTO, it.action); assertEquals("smsto:0491570006", android.net.Uri.decode(it.data.toString())); assertEquals("running late", it.getStringExtra("sms_body")) }
        type("call sam"); assertEquals(Intent.ACTION_DIAL, started().action)
        fake("com.android.contacts", arrayOf("Sam Sample", "1"), arrayOf("Sam Other", "2")); type("call sam"); assertTrue("sam other" in texts())
    }

    @Test fun todayListsAppointmentsInOrder() {
        val day = java.time.LocalDate.now(); val j = day.toEpochDay() + 2440588
        fun at(h: Int) = day.atTime(h, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        fake("com.android.calendar", arrayOf(1L, "Afternoon", at(14), 0, j, j), arrayOf(2L, "Morning", at(9), 0, j, j), arrayOf(3L, "Holiday", at(0), 1, j, j), arrayOf(4L, "Yesterday only", at(0), 1, j - 1, j - 1))
        type("today"); shot("today")
        assertEquals(listOf("all day Holiday", "09:00 Morning", "14:00 Afternoon"), texts().filter { x -> listOf("Holiday", "Morning", "Afternoon", "Yesterday").any { it in x } })
        fake("com.android.calendar"); assertEquals("Nothing on today.", type("today"))
    }

    @Test fun remindersRingOnceAndCanBeDeleted() {
        assertTrue(type("remind 20m check oven").endsWith(": check oven")); type("remind tomorrow 9am call supplier")
        val am = shadowOf(app.getSystemService(AlarmManager::class.java)); assertEquals(2, am.scheduledAlarms.size)
        type("reminders"); shot("reminders"); assertEquals(2, texts().count { it == "delete" })
        val first = Reminders.all(app).first(); assertEquals("check oven", first.what)
        ReminderReceiver().onReceive(app, Intent().putExtra("id", first.id))
        assertEquals("check oven", shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).allNotifications.single().extras.getString(Notification.EXTRA_TITLE))
        assertEquals(1, Reminders.all(app).size); type("reminders"); tap("delete"); assertEquals(0, Reminders.all(app).size); assertEquals(0, am.scheduledAlarms.size)
        assertTrue(type("remind 6 x").startsWith("Use: remind"))
    }

    @Test fun alarmNavAndSwitches() {
        type("alarm 6:30"); started().let { assertEquals("android.intent.action.SET_ALARM", it.action); assertEquals(6, it.getIntExtra("android.intent.extra.alarm.HOUR", 0)); assertEquals(30, it.getIntExtra("android.intent.extra.alarm.MINUTES", 0)) }
        type("nav 1 Example St"); assertEquals("google.navigation:q=1%20Example%20St", started().data.toString())
        assertTrue(type("wifi off").startsWith("Shizuku is not running")); assertEquals(Settings.Panel.ACTION_WIFI, started().action)
        assertTrue(type("kill spotify").startsWith("Shizuku is not running"))
        shadowOf(app.getSystemService(android.app.AppOpsManager::class.java)).setMode("android:manage_external_storage", Process.myUid(), app.packageName, android.app.AppOpsManager.MODE_ERRORED)
        type("find drawing"); assertTrue("${texts()}", "Finding files needs All files access." in texts()); shot("find-allow")
    }

    @Test fun findListsFiles() {
        shadowOf(app.getSystemService(android.app.AppOpsManager::class.java)).setMode("android:manage_external_storage", Process.myUid(), app.packageName, android.app.AppOpsManager.MODE_ALLOWED)
        val f = File(app.cacheDir, "100%_plan.pdf").apply { writeText("x") }
        fake("media", arrayOf(7L, f.path, "application/pdf"), arrayOf(8L, "/gone.pdf", null)); type("find 100%_"); settle(); shot("find")
        assertEquals("wildcards are taken literally", "%100\\%\\_%", Fake.asked!!.second!!.single())
        assertFalse("gone.pdf" in texts()); tap("100%_plan.pdf"); assertEquals("application/pdf", started().type)
    }

    @Test fun fullAppNameBeatsACommand() { install("Find My Device", "x.find"); open(); assertEquals("opening find my device", type("find my device")) }

    @Test fun optionsPanel() { tap("options"); shot("options"); tap("app icons"); assertEquals(1, Store(app).icons) }

    @Test fun coverWidgetDraws() {
        type("timer 10")
        val v = CoverWidget.views(app).apply(app, FrameLayout(app))
        val w = 948; val h = 1048
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); v.layout(0, 0, w, h)
        shot("cover", v)
        assertEquals("2", v.findViewById<TextView>(R.id.count2).text.toString())
        // The widget is not on a screen here, so look at every text it holds.
        fun held(x: View): List<String> = when (x) { is TextView -> listOf(x.text.toString()); is ViewGroup -> (0 until x.childCount).flatMap { held(x.getChildAt(it)) }; else -> emptyList() }
        val t = held(v)
        assertTrue("$t", t.containsAll(listOf("phone", "tdv", "outlook")))
        assertFalse("private text must stay off the front screen: $t", t.any { "Sample" in it })
    }

    @Test fun smallerScreenStillFits() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-420dpi"); open(); type("apps"); shot("small")
        val edge = a.window.decorView.width
        fun walk(v: View) { val p = IntArray(2).also { v.getLocationInWindow(it) }; if (v.isShown) assertTrue("$v", p[0] + v.width <= edge); if (v is ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it)) } }
        walk(a.window.decorView)
    }
}
