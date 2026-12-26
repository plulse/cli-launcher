package local.clilauncher

import android.Manifest
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color.BLACK
import android.provider.CalendarContract
import android.service.quicksettings.Tile
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowToast
import java.time.LocalDateTime

class BeyondTest : Screen() {
    private lateinit var homeScreen: ActivityController<MainActivity>
    private var away = false
    @Suppress("UNCHECKED_CAST")
    private fun over(c: Class<out MainActivity>, i: Intent = Intent(app, c)) { if (!away) { homeScreen = screen; homeScreen.pause(); away = true }; screen = Robolectric.buildActivity(c, i).setup() as ActivityController<MainActivity>; settle() }
    private fun run(q: String) = over(RunActivity::class.java, Intent(app, RunActivity::class.java).putExtra(RunActivity.RUN, q))
    private fun backHome(): MainActivity { assertTrue("the prompt closes", a.isFinishing); assertEquals(MainActivity::class.java.name, started().component?.className); screen.pause().stop().destroy(); screen = homeScreen; away = false; screen.resume(); settle(); return a }

    // ---- the prompt over other apps

    @Test fun promptOverApps() {
        over(PromptActivity::class.java); assertFalse("no home panels", "favourites" in texts() || "phone" in texts()); assertEquals("2 * 3 = 6 stays on show", "= 6", type("2*3")); shot("over-sum"); assertFalse(a.isFinishing)
        prompt.setText("spot"); settle(); assertTrue("spotify" in texts()); shot("over-typing"); type("spotify"); assertTrue("an app takes its place", a.isFinishing)
        over(PromptActivity::class.java); type("note from anywhere"); assertTrue("from anywhere" in Notebook(Store(app)).notes.map { it.text })
        fun close(x: View): View? { if (x.contentDescription == "close") return x; return (x as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { close(g.getChildAt(it)) } } }
        close(a.window.decorView)!!.performClick(); assertTrue("tapping outside closes it", a.isFinishing)
    }

    @Test fun otherAppsCannotMakeItRunThings() {
        over(PromptActivity::class.java, Intent(Intent.ACTION_ASSIST).putExtra(RunActivity.RUN, "note injected").putStringArrayListExtra(RunActivity.SHOW, arrayListOf("fake")))
        assertTrue(Notebook(Store(app)).notes.isEmpty()); assertFalse("fake" in texts()); assertEquals("", prompt.text.toString())
        val p = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_ACTIVITIES).activities!!.associate { it.name.substringAfterLast('.') to it.exported }
        assertEquals(listOf(true, false, false), listOf("PromptActivity", "RunActivity", "TextActivity").map { p[it] })
    }

    @Test fun homeThingsHappenAtHome() {
        over(PromptActivity::class.java); prompt.setText("tasks"); prompt.onEditorAction(2); settle(); assertEquals("notes", backHome().sideOpen)
        over(PromptActivity::class.java); tap("options"); backHome(); assertTrue("other apps" in texts()); over(PromptActivity::class.java); prompt.setText("options look"); prompt.onEditorAction(2); settle(); backHome(); assertTrue("background" in texts())
        over(PromptActivity::class.java); tap("apps"); assertTrue(backHome().drawerOpen); a.showDrawer(false)
        type("routine mix = 1+1, transparency 40"); over(PromptActivity::class.java); prompt.setText("mix"); prompt.onEditorAction(2); settle(); assertEquals(50, Store(app).transparency); backHome(); assertTrue(a.answer, a.answer.startsWith("mix\n= 2")); assertEquals(40, Store(app).transparency)
        screen.pause().resume(); settle(); assertEquals("only once", 40, Store(app).transparency)
    }

    @Test fun handedACommand() {
        run("1+1"); assertEquals("= 2", a.answer); run("note"); assertEquals("note ", prompt.text.toString()); run("event"); assertEquals("event ", prompt.text.toString())
    }

    // ---- tiles

    private fun tile(n: Int) = Robolectric.buildService(CliTile.all[n]).create().get()
    @Test fun tiles() {
        assertEquals(listOf("note", "timer 10", "desk", "tasks"), Store(app).tiles)
        val t = tile(1); t.onStartListening(); assertEquals("timer 10", t.qsTile.label); assertEquals(Tile.STATE_INACTIVE, t.qsTile.state)
        t.onClick(); assertTrue(Store(app).timerEnd > System.currentTimeMillis()); assertEquals(Tile.STATE_ACTIVE, t.qsTile.state); assertTrue(t.qsTile.subtitle!!.startsWith("until ")); t.onClick(); assertEquals(0L, Store(app).timerEnd)
        assertEquals("tile 3: work", type("tile 3 work")); tile(2).let { it.onStartListening(); assertEquals("work", it.qsTile.label) }
        type("options"); tap("other apps"); shot("beyond"); tap("< options"); tap("buttons"); tap("pull-down tiles"); tap("tile 1"); shot("tile-choose"); tap("today"); assertEquals("today", Store(app).tiles[0]); assertTrue(Cmd.parse("tile 5 x") is Cmd.Usage)
    }

    // ---- text from other apps

    private fun text(alias: String, key: String, s: String?): Intent? {
        val i = Intent().setComponent(ComponentName(app, "local.clilauncher.$alias")).putExtra(key, s)
        val c = Robolectric.buildActivity(TextActivity::class.java, i).create(); assertTrue(c.get().isFinishing); return shadowOf(c.get()).nextStartedActivity
    }
    @Test fun textFromOtherApps() {
        val book = { Notebook(Store(app)) }
        text("TextNote", Intent.EXTRA_PROCESS_TEXT, "check\n the  welds"); assertEquals(listOf("check the welds"), book().notes.map { it.text }); assertEquals("note saved", ShadowToast.getTextOfLatestToast())
        text("ShareTask", Intent.EXTRA_TEXT, "https://example.com/a"); assertEquals(listOf("https://example.com/a"), book().tasks.map { it.text })
        text("ShareTask", Intent.EXTRA_TEXT, "order plate tomorrow 2pm"); book().tasks[1].let { assertEquals("order plate", it.text); assertEquals("due tomorrow 14:00", it.due!!.words(LocalDateTime.now())) }; assertEquals("task added, due tomorrow 14:00", ShadowToast.getTextOfLatestToast())
        text("ShareTask", Intent.EXTRA_TEXT, "Can we meet tomorrow at 2pm, at the yard?"); book().tasks[2].let { assertEquals("Can we meet tomorrow at 2pm, at the yard?", it.text); assertTrue(it.due!!.timed) }
        text("ShareNote", Intent.EXTRA_TEXT, null); assertEquals("There is no text in that.", ShadowToast.getTextOfLatestToast()); assertEquals(1, book().notes.size)
        text("ShareNote", Intent.EXTRA_TEXT, "a".repeat(9000)); assertEquals(5000, book().notes[1].text.length)
        text("TextNote", Intent.EXTRA_PROCESS_TEXT, "clear"); assertEquals("kept, not run", "clear", book().notes[2].text)
        val u = text("TextUnits", Intent.EXTRA_PROCESS_TEXT, "Plate 2,400 mm long, 80 kg")!!; assertEquals(RunActivity::class.java.name, u.component!!.className); over(RunActivity::class.java, u); shot("over-units"); assertEquals("80 kg = 176.37 lb", texts().first { "80 kg" in it }); tap("80 kg = 176.37 lb")
        assertEquals("176.37 lb", app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text); assertTrue(a.isFinishing)
        assertNull(text("TextUnits", Intent.EXTRA_PROCESS_TEXT, "no sizes")); val e = text("TextEvent", Intent.EXTRA_PROCESS_TEXT, "Can we meet on 12 Jan 2pm, at the yard?")!!
        assertEquals("Can we meet on 12 Jan 2pm, at the yard?", e.getStringExtra(CalendarContract.Events.TITLE)); assertTrue(e.hasExtra(CalendarContract.EXTRA_EVENT_END_TIME)); assertFalse(text("TextEvent", Intent.EXTRA_PROCESS_TEXT, "site visit")!!.hasExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME))
    }
    @Test fun timesInSharedText() {
        val now = LocalDateTime.of(2026, 12, 25, 10, 0) // a Friday
        for ((q, want) in listOf(
            "order plate fri 2pm" to "order plate|2026-12-25T14:00", "order plate fri" to "order plate|2027-01-01", "timesheet every fri 3pm" to "timesheet|2026-12-25T15:00|1 week", "ring Sample at 3:30" to "ring Sample|2026-12-26T03:30",
            "The crane comes Monday at 2pm, ok?" to "The crane comes Monday at 2pm, ok?|2026-12-28T14:00", "Audit on 12 January 2027 at 9am in the shed" to "Audit on 12 January 2027 at 9am in the shed|2027-01-12T09:00",
            "On site Monday for the pour, then toolbox talk Tuesday 7am in the shed" to "On site Monday for the pour, then toolbox talk Tuesday 7am in the shed|2026-12-29T07:00", "Quote is due tomorrow for the client" to "Quote is due tomorrow for the client|2026-12-26",
            "Print the drawing at 1:50" to "Print the drawing|2026-12-26T01:50", "drawing 12, scale 1:50" to "drawing 12, scale 1:50", "scale 1:50 on A3" to "scale 1:50 on A3", "scale 1:50 on A3, by Monday please" to "scale 1:50 on A3, by Monday please|2026-12-28",
            "he sat down with them" to "he sat down with them", "4/5 of the plates are cut" to "4/5 of the plates are cut", "bolts at 12.50 each" to "bolts at 12.50 each", "you may 5 or 6 times" to "you may 5 or 6 times|2027-05-05",
            "Invoice from 12 December is still open" to "Invoice from 12 December is still open", "sent 3/11/2026 9am from site" to "sent 3/11/2026 9am from site", "https://example.com/a" to "https://example.com/a", "12 bolts" to "12 bolts",
        )) assertEquals(q, want, Plan.shared(q, now).let { listOfNotNull(it.text, it.due, it.repeat).joinToString("|") })
    }
    private fun offered(action: String) = app.packageManager.queryIntentActivities(Intent(action).setType("text/plain"), 0).filter { it.activityInfo.packageName == app.packageName }.map { it.activityInfo.name.substringAfterLast('.') }.toSet()
    @Test fun menusCanBeShortened() {
        assertEquals(setOf("TextNote", "TextUnits", "TextEvent"), offered(Intent.ACTION_PROCESS_TEXT)); assertEquals(setOf("ShareNote", "ShareTask", "ShareUnits", "ShareEvent"), offered(Intent.ACTION_SEND))
        type("options"); tap("other apps"); tap("text and share menus"); shot("menus"); listOf("save as note", "convert units", "add event", "one entry, asks which").forEach { tap(it) }
        assertEquals(setOf("TextAny"), offered(Intent.ACTION_PROCESS_TEXT)); assertEquals("sharing is as it was", 4, offered(Intent.ACTION_SEND).size); tap("add event"); assertEquals(setOf("TextAny", "TextEvent"), offered(Intent.ACTION_PROCESS_TEXT))
        assertTrue(text("ShareUnits", Intent.EXTRA_TEXT, "80 kg")!!.hasExtra(RunActivity.SHOW)); assertTrue(text("ShareEvent", Intent.EXTRA_TEXT, "lunch tomorrow 1pm")!!.hasExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME))
        val i = text("TextAny", Intent.EXTRA_PROCESS_TEXT, "80 kg of plate")!!; assertTrue("asks first", Notebook(Store(app)).let { it.notes.isEmpty() && it.tasks.isEmpty() })
        over(RunActivity::class.java, i); shot("menu-ask"); tap("convert units"); assertTrue("80 kg = 176.37 lb" in texts()); assertFalse(a.isFinishing)
        over(RunActivity::class.java, Intent(i)); tap("save as task"); assertEquals(listOf("80 kg of plate"), Notebook(Store(app)).tasks.map { it.text }); assertTrue(a.isFinishing)
        over(PromptActivity::class.java, Intent(Intent.ACTION_ASSIST).putExtra(RunActivity.TEXT, "from outside")); assertFalse("from outside" in texts())
    }
    @Test fun sizesAndDaysInText() {
        assertEquals(listOf("2400 mm = 94.488 in", "6 mm = 0.23622 in"), Units.common("2400mm x 6 mm")); assertEquals(listOf("20 c = 68 f"), Units.common("20°C")); assertTrue(Units.common("room 12, 3 people").isEmpty())
        val now = LocalDateTime.of(2026, 12, 25, 10, 0); assertEquals("2026-12-28T14:00", Booking.within("the crane comes Monday at 2pm, ok?", now)!!.start.toString()); assertNull(Booking.within("nothing here", now))
    }

    // ---- wallpaper and screen saver

    private fun drawn(name: String, f: (Canvas) -> Unit) { val b = Bitmap.createBitmap(1080, 2520, Bitmap.Config.ARGB_8888); f(Canvas(b)); java.io.File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    @Test fun faces() {
        val book = Notebook(Store(app)); listOf("order 6 mm plate", "a long task that will not fit on one line of the screen", "ring Sample").forEach { book.add(false, it) }; Timer.set(app, System.currentTimeMillis() + 300_000)
        val f = Face(a); assertEquals(listOf("3 to do"), f.lines(true)); assertEquals("[ ] order 6 mm plate", f.lines(false)[0])
        drawn("wall-home") { f.draw(it, System.currentTimeMillis(), true, false, 86f, 300f, 908f) }; drawn("wall-locked") { f.draw(it, System.currentTimeMillis(), false, true, 86f, 1058f, 908f) }
        val v = FaceView(a); listOf(1080 to 2520, 2520 to 1080).forEach { (w, h) -> v.layout(0, 0, w, h); val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            for (m in 0..76) { v.now = { m * 60_000L }; b.eraseColor(0); v.draw(Canvas(b)); val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }; assertTrue("minute $m at $w x $h stays inside", (0 until w).all { px[it] == BLACK && px[(h - 1) * w + it] == BLACK } && (0 until h).all { px[it * w] == BLACK && px[it * w + w - 1] == BLACK }) }
            java.io.File("build/shots/saver-$w.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true); val e = Robolectric.buildService(CliWallpaper::class.java).create().get().onCreateEngine(); assertTrue(e != null)
    }
}
