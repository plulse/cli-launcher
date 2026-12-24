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

class ScreenMoreTest : Screen() {
    @Test fun favouritesCanBeChanged() {
        assertEquals("calculator added to favourites", type("fav calculator"))
        val k = Store(app).favourites.last()
        target("calculator").performLongClick(); settle(); shot("arrange"); tap("earlier")
        assertEquals(k, Store(app).favourites.let { it[it.size - 2] })
        tap("remove"); assertFalse(k in Store(app).favourites)
        type("fav calculator"); type("unfav calculator"); assertFalse(k in Store(app).favourites)
    }

    @Test fun backgrounds() {
        fun corner(): Int { val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); return b.getPixel(3, v.height - 3) }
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

    @Test fun sidesFollowThePull() {
        pull(.2f, .9f, .31f); assertEquals("notes", a.sideOpen)
        pull(.4f, .9f); assertEquals("pulling further changes nothing", "notes", a.sideOpen)
        pull(.8f, .1f); assertEquals(null, a.sideOpen); assertFalse("tasks" in texts())
        pull(.8f, .1f); assertEquals("widgets", a.sideOpen); shot("widgets-empty")
        pull(.2f, .9f); assertEquals(null, a.sideOpen)
        pull(.2f, .45f); assertEquals("a short pull springs back", null, a.sideOpen); assertFalse("tasks" in texts())
        pull(.2f, .9f, end = MotionEvent.ACTION_CANCEL); assertEquals(null, a.sideOpen)
        pull(.2f, .9f, .95f); assertEquals("not from the prompt", null, a.sideOpen)
        type("apps"); pull(.2f, .9f); assertEquals("not over the drawer", null, a.sideOpen); type("version")
        assertEquals("opening spotify", run { pull(.2f, .9f); back(); tap("spotify"); a.answer })
    }

    @Test fun tasksAndNotes() {
        assertEquals("task added: order plate", type("task order plate")); type("note gate code is by the door, ask for the site office key when you arrive")
        type("tasks"); assertEquals("notes", a.sideOpen)
        val box = a.findViewById<EditText>(R.id.jot)
        fun put(s: String) { box.setText(s); box.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE); settle() }
        put("call supplier"); tap("note"); put("6mm plate"); shot("notes-side")
        assertEquals(listOf(Task(false, "order plate"), Task(false, "call supplier")), Store(app).tasks); assertEquals("6mm plate", Store(app).notes.last())
        tap("[ ] order plate"); assertTrue(Store(app).tasks[0].done); assertTrue("ticked goes last", texts().indexOf("[x] order plate") > texts().indexOf("[ ] call supplier"))
        tap("clear ticked"); assertEquals(1, Store(app).tasks.size); tap("undo"); assertEquals(2, Store(app).tasks.size)
        tap("2. 6mm plate"); assertEquals("6mm plate", box.text.toString()); box.setText("8mm plate"); tap("save"); assertEquals("8mm plate", Store(app).notes[1])
        target("[ ] call supplier").performLongClick(); settle(); put("call new supplier"); assertEquals("call new supplier", Store(app).tasks[1].text)
        tap("x"); assertEquals("order plate", Store(app).tasks.single().text)
        a.useImage(picture()); settle(); settle(); type("tasks"); shot("notes-side-picture")
    }

    @Test fun sidebarTransparencyIsSeparate() {
        fun side(): Int { type("tasks"); val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); back(); return android.graphics.Color.green(b.getPixel(v.width / 2, v.height * 6 / 10)) }
        type("transparency sidebars 60"); assertEquals("nothing to see through to yet", 0, side())
        type("transparency sidebars 0"); a.useImage(picture()); settle(); settle(); assertEquals("solid until asked", 0, side()); shot("options-side")
        type("transparency 100"); assertEquals("the boxes setting leaves it alone", 0, side())
        type("transparency sidebars 60"); assertTrue(side() > 0); assertEquals(100, Store(app).transparency); type("note call the site office before friday"); type("task order plate"); type("tasks"); shot("side60")
    }

    @Test fun boxTransparency() {
        fun box(): Int { val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); val p = IntArray(2).also { find("favourites", v); a.showFavourites(); find("spotify")!!.getLocationInWindow(it) }; return android.graphics.Color.green(b.getPixel(p[0] + find("spotify")!!.width + 60, p[1])) }
        a.useImage(picture()); settle(); settle(); val half = box()
        tap("more"); tap("more"); assertEquals(70, Store(app).transparency); shot("clear70"); assertTrue(box() > half)
        type("transparency 0"); assertEquals(0, box()); type("transparency 100"); shot("clear100"); assertTrue(box() > half)
    }
}
