package local.clilauncher

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Environment
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLooper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

/** Walks through the mind palace, builds in it, and saves and loads it. */
class PalaceTest : Screen() {
    private lateinit var at: ActivityController<PalaceActivity>
    private val p get() = at.get()
    private val v get() = p.view
    private val store by lazy { Store(app) }
    private val book get() = Notebook(store)
    private val world get() = v.area

    @Before fun clean() { ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(33)); android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java).invoke(null, 1f); Letters.last = null; PalaceFile.finish(); PalaceFile.folder(app).deleteRecursively() }

    private fun enter(page: String? = null) { at = Robolectric.buildActivity(PalaceActivity::class.java, Intent(app, PalaceActivity::class.java).putExtra(PalaceActivity.PAGE, page)).setup(); wait(1) }
    /** Lets the clock run, picture by picture. */
    private fun wait(s: Int) { repeat(s * 4) { ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS); Thread.sleep(4) } }
    private fun say(q: String, s: Int = 1): String { p.findViewById<EditText>(R.id.prompt).let { it.setText(q); it.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO) }; wait(s); return said() }
    private fun said() = texts(p.window.decorView).joinToString("\n")
    private fun press(s: String, t: Int = 1) { var x = find(s, p.window.decorView) ?: error("no '$s' in ${said()}"); while (!x.hasOnClickListeners()) x = x.parent as View; x.performClick(); wait(t) }
    private fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 15000; while (!ok()) { assertTrue("$what: ${said()}", System.currentTimeMillis() < end); wait(1) } }
    private fun until(s: String) = until("waiting for $s") { s in said() }
    private fun field(i: Int = 0): EditText { val l = ArrayList<EditText>(); fun look(x: View) { if (x is EditText && x.id != R.id.prompt) l += x; if (x is ViewGroup) for (k in 0 until x.childCount) look(x.getChildAt(k)) }; look(p.window.decorView); return l[i] }
    private fun pic(name: String) = shot("palace-$name", p.window.decorView)
    private fun touch(k: Int, x: Float, y: Float, t: Long) = v.dispatchTouchEvent(MotionEvent.obtain(0, t, k, x, y, 0))

    @Test fun roomsAndThings() {
        enter(); pic("workshop"); assertTrue(said(), "workshop: 2 things here. The gate marked files leads to your folders." in said())
        assertTrue(say("go library", 6), "library: 0 things here." in said()); assertEquals("library", v.plan.at(v.ex, v.ez)!!.room!!.name); pic("library")
        say("place anvil M12 coarse thread: drill 10.2 mm"); pic("placed"); assertTrue(said(), "anvil, faint #.." in said()); assertTrue("M12 coarse thread: drill 10.2 mm" in said())
        press("edit"); field().setText("M10 coarse thread: drill 8.5 mm"); press("save"); assertTrue(said(), "M10 coarse thread: drill 8.5 mm" in said())
        press("remove"); assertTrue(said(), "Removed the anvil." in said()); press("undo"); assertTrue("M10" in said())
        say("place"); press("word"); field().setText("\u68ee = mori, forest"); pic("placing"); press("put it here"); assertEquals("\u68ee", world.things.last().mark); pic("stone")
        say("place"); press("link"); field().setText("https://example.com a page"); press("put it here"); assertEquals("https://example.com", world.things.last().url)
        assertTrue(say("dig kitchen"), "Dug the kitchen" in said()); say("dig kitchen"); assertTrue("There is a kitchen already." in said()); wait(2); pic("dug")
        say("rename pantry"); say("go pantry"); assertTrue("You are in the pantry." in said())
        say("go garden", 14); pic("garden-now"); say("time 21"); pic("garden-night"); say("time 12"); pic("garden-day")
        say("map", 2); pic("map"); say("map", 2); assertFalse(v.map)
        say("list"); pic("list"); say("find mori", 14); assertTrue(said(), "mori" in said()); assertTrue(hypot(v.ex - world.things.first { it.mark == "\u68ee" }.x, v.ez - world.things.first { it.mark == "\u68ee" }.z) < 4)
        say("recall", 8); pic("recall"); press("show"); press("knew it", 8); press("show"); press("forgot", 8); assertTrue(said(), "of 3" in said())
        // Everything is still there after closing it.
        val n = world.things.map { it.id to it.text }; say("leave"); assertTrue(p.isFinishing); at.pause().stop().destroy(); PalaceFile.finish(); enter(); assertEquals(n, world.things.map { it.id to it.text }); assertEquals("pantry", world.room(world.rooms[1].id)!!.name)
    }

    @Test fun walkingByHand() {
        enter(); val z = v.ez
        // Drag to look, tap to walk.
        touch(MotionEvent.ACTION_DOWN, 500f, 900f, 0); for (i in 1..10) touch(MotionEvent.ACTION_MOVE, 500f + i * 20, 900f, i * 10L); touch(MotionEvent.ACTION_UP, 700f, 900f, 200); wait(1); assertTrue("${v.yaw}", v.yaw < -.2f)
        v.yaw = 0f; touch(MotionEvent.ACTION_DOWN, 540f, 1150f, 1000); touch(MotionEvent.ACTION_UP, 540f, 1150f, 1050); wait(3); assertTrue("$z to ${v.ez}", v.ez < z - .5f)
        // Walls stop you, and nothing moves once the stick is let go.
        v.steer(0f, 1f); wait(6); v.steer(0f, 0f); wait(1); assertTrue("${v.ez}", v.ez in 4f..4.7f); val k = v.pictures; wait(2); assertTrue("${v.pictures - k}", v.pictures - k <= 2)
        // Every room is reached through its doors.
        for (r in listOf("library", "garden", "workshop")) { say("go $r", 14); assertEquals(r, v.plan.at(v.ex, v.ez)!!.room!!.name) }
    }

    @Test fun picturesOnTheWall() {
        enter(); say("dig shed"); say("wall"); assertTrue(said(), "Pictures show in green" in said()); press("use the sample", 2); pic("wall-whole")
        press("smaller"); assertTrue(said(), "size 100%" in said()); press("smaller"); press("smaller", 2); pic("wall-smaller"); val r = v.plan.at(v.ex, v.ez)!!.room!!; val d = r.walls.keys.first(); val before = v.lies(r, d)!!
        press("left"); assertTrue(v.lies(r, d)!!.mid < before.mid); press("lighter"); assertEquals(60, r.walls[d]!!.b)
        // Drag it, by its middle.
        val q = v.lies(r, d)!!
        fun on(k: Float, y: Float) = v.onScreen(r.x + d.dx * Size.HALF - d.dz * k, y, r.z + d.dz * Size.HALF + d.dx * k)!!
        val a = on(q.mid, q.high); val b = on(q.mid + 1, q.high)
        touch(MotionEvent.ACTION_DOWN, a[0], a[1], 0); for (i in 1..10) touch(MotionEvent.ACTION_MOVE, a[0] + (b[0] - a[0]) * i / 10, a[1], i * 10L); touch(MotionEvent.ACTION_UP, b[0], b[1], 200); wait(1)
        assertEquals(q.mid + 1, v.lies(r, d)!!.mid, .06f); press("remove"); assertTrue(r.walls.isEmpty()); press("undo"); assertEquals(1, r.walls.size)
        // One from the phone, with its colour taken out.
        var got: Bitmap? = null; p.useImage(picture()) { got = it }; until("no picture") { got != null }; assertTrue(max(got!!) <= 800)
    }
    private fun max(b: Bitmap) = maxOf(b.width, b.height)

    @Test fun yourOwnTasks() {
        val now = LocalDate.now(); book.add(false, "order plate", Due(now.minusDays(2).atStartOfDay(), false)); book.add(false, "sharpen drills", Due(now.atStartOfDay(), false)); book.add(false, "plan job"); book.add(false, "stretch", Due(now.atStartOfDay(), false), Repeat(1, "day")); book.add(true, "gate code is on the beam")
        enter(); assertTrue(said(), "1 overdue, 2 due today" in said()); pic("tasks"); val plant = world.things.single { it.kind == "streak" }; assertEquals("garden", world.room(plant.room)!!.name); val small = plant.k
        say("find stretch", 14); assertTrue(said(), "stretch, 0 in a row" in said()); press("done"); assertTrue(said(), "stretch, 1 in a row" in said()); assertTrue(plant.k > small); pic("plant"); assertTrue(book.tasks.first { it.text == "stretch" }.ticked(now))
        say("go workshop", 10); say("go bench", 6); pic("bench"); assertTrue(said(), "bench: 3 open tasks" in said())
        find("order plate, overdue, " + Due(now.minusDays(2).atStartOfDay(), false).words(now.atTime(9, 0)).removePrefix("overdue, "), p.window.decorView)!!; say("task weld gate fri"); assertTrue(book.tasks.any { it.text == "weld gate" && it.due != null })
        // A note you have stands in the room, and changing it there changes the note.
        say("place"); press("mine"); pic("mine"); press("gate code is on the beam"); assertTrue(said(), "your note" in said()); press("edit"); field().setText("gate code is on the post"); press("save"); assertEquals("gate code is on the post", book.notes.single().text)
        press("remove"); assertTrue("still in your notes" in said()); assertEquals(1, book.notes.size); press("undo"); book.delete(listOf(book.notes.single().id)); at.pause().resume(); wait(1); say("look"); assertTrue(said(), "What it held was deleted" in said())
        // A plant that is taken away stays away.
        say("find stretch", 14); press("remove"); at.pause().resume(); wait(1); assertTrue(world.things.none { it.kind == "streak" })
    }

    @Test fun halfFolded() {
        enter(); val h = v.height; p.folded(android.graphics.Rect(0, h / 2, v.width, h / 2)); wait(1); assertEquals(h / 2, v.height); pic("folded"); say("list"); pic("folded-list"); p.folded(null); wait(1); assertEquals(h, v.height)
    }

    // ---- folders

    private fun allFiles(on: Boolean) = shadowOf(app.getSystemService(android.app.AppOpsManager::class.java)).setMode("android:manage_external_storage", android.os.Process.myUid(), app.packageName, if (on) 0 else 2)
    private fun folders() {
        val r = Environment.getExternalStorageDirectory(); r.deleteRecursively()
        fun f(s: String) = File(r, s).apply { parentFile!!.mkdirs(); writeText("made up") }
        for (i in 1..9) f("Documents/letter $i.pdf"); for (y in 2024..2026) f("Documents/Invoices/$y/january.pdf"); for (n in listOf("Brackets", "Frames/Old", "Gates", "Stairs", "Racks")) f("Documents/Drawings/$n/plan.pdf"); f("Music/Albums/Rain/one.mp3"); f("Music/scales.mp3"); f("Download/launcher.apk"); f(".hidden/secret.txt"); f("todo.txt"); File(r, "Empty").mkdirs()
        val b = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(0xFF4060A0.toInt()); drawCircle(150f, 90f, 60f, android.graphics.Paint().apply { color = -1 }) }; f("DCIM/Camera/lookout.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        allFiles(true)
    }
    @Test fun streetOfFolders() {
        folders(); enter(); say("files", 2); until("The street"); pic("street"); assertTrue(said(), "The street: 5 folders, 1 file." in said()); assertFalse(".hidden" in world.things.map { it.text })
        say("map", 2); pic("street-map"); say("map", 2); say("cd documents", 12); until("Documents: 2 folders, 9 files."); pic("ground"); assertEquals(6, world.things.count { it.kind == "file" }); say("ls"); assertTrue(said(), "letter 9.pdf" in said())
        say("cd drawings", 3); until("Drawings: 5 folders, 0 files."); pic("floor"); say("map", 2); pic("floor-map"); say("map", 2); assertTrue(world.rooms.any { it.name == "old" }); say("go old", 20); assertEquals("~/Documents/Drawings/Frames/Old", v.plan.at(v.ex, v.ez)!!.room!!.folder!!.path); pic("deep")
        say("cd ..", 8); until("Frames: 1 folder, 0 files."); say("cd ~/DCIM/Camera", 3); until("Camera: 0 folders, 1 file."); wait(2); pic("camera"); say("cd nowhere"); until("No folder nowhere in Camera.")
        say("palace", 3); assertEquals("workshop", v.plan.at(v.ex, v.ez)!!.room!!.name); allFiles(false); say("files"); assertTrue(said(), "need All files access" in said())
    }
    @Test fun manyFolders() {
        val r = Environment.getExternalStorageDirectory(); r.deleteRecursively(); for (i in 1..80) File(r, "Big/inside/f$i/g/h").mkdirs(); for (i in 1..90) File(r, "Top $i").mkdirs(); val root = Folder(r, null)
        val c = Folders.city(root); assertEquals(60, c.things.count { it.tower != null }); val b = root.dirs.first { it.name == "Big" }; val a = Folders.area(b.dirs[0]); assertTrue("${a.rooms.size}", a.rooms.size in Folders.ROOMS..Folders.ROOMS + 4); assertEquals(a.rooms.size, a.rooms.map { it.gx to it.gz }.toSet().size)
        // Each is reached, also the ones that were left out of the first floor plan.
        for (n in b.dirs[0].dirs + b.dirs[0].dirs.last().dirs) { val o = Folders.area(n); val room = o.rooms.first { it.folder == n && !it.landing }; assertTrue(n.path, Plan3(o).route(o.at.x, o.at.z, room.id) != null) }
    }

    // ---- the way in

    @Test fun fallThroughThePrompt() {
        book.add(false, "order plate"); type("palace"); ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS); val i = shadowOf(a).nextStartedActivity; assertEquals(PalaceActivity::class.java.name, i.component!!.className); val l = Letters.last!!; assertTrue("${l.chars.size}", l.chars.size > 100); assertTrue(l.boxes.size > 12)
        at = Robolectric.buildActivity(PalaceActivity::class.java, i).create().start().resume().visible(); ShadowLooper.idleMainLooper(30, TimeUnit.MILLISECONDS); shot("home-before"); for (k in 1..7) { pic("fall-$k"); ShadowLooper.idleMainLooper(480, TimeUnit.MILLISECONDS) }
        wait(1); assertTrue(said(), "workshop" in said()); say("leave", 0); assertFalse(p.isFinishing); wait(3); assertTrue(p.isFinishing)
    }

    // ---- its file

    /** Stands in for a cloud drive. */
    class Drive : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun query(u: android.net.Uri, q: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = android.database.MatrixCursor(q!!).apply { addRow(arrayOf("cli-palace.json")) }
        override fun getType(u: android.net.Uri) = "application/json"
        override fun insert(u: android.net.Uri, v: android.content.ContentValues?) = null
        override fun delete(u: android.net.Uri, s: String?, a: Array<out String>?) = 0
        override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
        override fun openFile(u: android.net.Uri, mode: String): android.os.ParcelFileDescriptor { if (offline) throw java.io.FileNotFoundException("offline"); if (mode != "r") writes++; return android.os.ParcelFileDescriptor.open(if (mode != "r" && lose) File(file.path + ".lost") else file, android.os.ParcelFileDescriptor.parseMode(mode)) }
        companion object { lateinit var file: File; var offline = false; var lose = false; var writes = 0 }
    }
    private val drive = android.net.Uri.parse("content://drive.test/document/1")
    private fun drive() { Drive.file = File.createTempFile("drive", ".json"); Drive.offline = false; Drive.lose = false; Drive.writes = 0; Robolectric.buildContentProvider(Drive::class.java).create("drive.test") }
    private fun inDrive() = Drive.file.inputStream().use { PalaceFile.import(app, it) }.palace

    @Test fun savesItself() {
        drive(); enter("backup"); pic("backup"); assertTrue(said(), "Keep a copy in a file" in said()); PalaceSync.use(app, drive); until("written to cli-palace.json"); wait(21); until("cli-palace.json saved, checked"); assertEquals(1, Drive.writes); assertEquals(3, inDrive().rooms.size); pic("backup-on")
        // Walking about is no reason to write. A change is, once you leave.
        say("go library", 8); at.pause().stop(); wait(2); assertEquals(1, Drive.writes); at.restart().resume(); say("place bell ring the supplier"); wait(3); assertEquals(1, Drive.writes); at.pause().stop(); wait(25); assertEquals(PalaceSync.status(app), 2, Drive.writes); assertTrue(inDrive().things.any { it.text == "ring the supplier" }); assertFalse(store.palaceDirty)
        // A drive that is out of reach, or that loses what it was given, is tried again later.
        at.restart().resume(); Drive.offline = true; say("place bell two"); at.pause().stop(); wait(3); assertTrue(PalaceSync.status(app)!!, "could not be reached" in PalaceSync.status(app)!!); Drive.offline = false; Drive.lose = true; PalaceSync.save(app); wait(130); assertTrue(PalaceSync.status(app)!!, "did not keep the palace" in PalaceSync.status(app)!!); assertEquals(5, Drive.writes)
        Drive.lose = false; var done = false; assertTrue(PalaceSync.quietly(app) { done = true }); wait(25); assertTrue(done); assertFalse(store.palaceDirty); assertTrue(inDrive().things.any { it.text == "two" })
        // Half a file is written again, but a palace from elsewhere is not touched until you say so.
        at.restart().resume(); Drive.file.writeText(Drive.file.readText().dropLast(300)); say("place bell three"); at.pause().stop(); wait(25); assertTrue(inDrive().things.any { it.text == "three" })
        val other = export(World.fresh().also { it.rooms[0].name = "elsewhere" }); Drive.file.writeBytes(other); at.restart().resume(); say("place bell four"); at.pause().stop(); wait(25); assertTrue(other.contentEquals(Drive.file.readBytes())); at.restart().resume(); say("backup"); assertTrue(said(), "holds a different palace" in said()); pic("backup-other")
        press("load that one", 2); until("Loading it replaces"); press("replace", 2); assertEquals("elsewhere", world.rooms[0].name); press("undo"); assertTrue("${world.things.map { it.text }}", world.things.any { it.text == "four" }); wait(1); at.pause().stop(); wait(50); assertTrue("${PalaceSync.status(app)} ${inDrive().write()}", inDrive().things.any { it.text == "four" })
        // Something else is never written over.
        Drive.file.writeText("my shopping"); at.restart().resume(); say("place bell five"); at.pause().stop(); wait(25); assertEquals("my shopping", Drive.file.readText()); assertTrue("left alone" in PalaceSync.status(app)!!)
        PalaceSync.forget(app); assertEquals(null, PalaceSync.status(app))
    }

    /** As big as a palace with sixty wall pictures. */
    @Test fun bigFile() {
        drive(); val w = World.fresh(); val r = java.util.Random(1)
        for (n in 1..60) { val b = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888); val px = IntArray(800 * 600) { val g = 100 + r.nextInt(60); -0x1000000 or g * 0x10101 }; b.setPixels(px, 0, 800, 0, 0, 800, 600); w.things += Thing("t$n", "r1", "frame", "photo", "made up $n", 0f, 0f, img = PalaceFile.add(app, b, true)) }
        PalaceFile.save(app, w); PalaceFile.finish(); val t0 = System.nanoTime(); PalaceSync.use(app, drive); wait(1); val end = System.currentTimeMillis() + 30000; while (Drive.writes == 0 || Drive.file.length() < 1000) { assertTrue(PalaceSync.status(app)!!, System.currentTimeMillis() < end); wait(1) }; wait(25); assertFalse(PalaceSync.status(app)!!, store.palaceDirty)
        val t1 = System.nanoTime(); val got = PalaceSync.read(app, drive); println("BIG ${Drive.file.length()} bytes, written and checked in ${(t1 - t0) / 1000000} ms, read in ${(System.nanoTime() - t1) / 1000000} ms"); assertTrue("${Drive.file.length()}", Drive.file.length() > 7_000_000); assertEquals(w.pictures, got.palace.pictures); PalaceSync.forget(app)
    }

    /** One that the browser's version saved, with its sample tasks. */
    @Test fun loadsTheBrowsersPalace() {
        val f = File("src/test/resources/browser-palace.json"); enter(); p.load(android.net.Uri.fromFile(f)); until("Loading it replaces"); pic("load"); assertTrue(said(), "sample tasks and plants are left out" in said()); press("replace", 2); pic("loaded")
        assertTrue(world.things.none { it.kind == "streak" || it.kind == "task" }); assertTrue(world.things.any { it.mark == "\u68ee" }); assertTrue(book.tasks.isEmpty()); val r = world.rooms.first { it.walls.isNotEmpty() }; assertTrue(r.walls.values.first().src.startsWith("pic:")); say("go library", 8); pic("loaded-library"); press2()
    }
    private fun press2() { say("undo"); assertTrue(world.things.none { it.shape == "anvil" }) }

    @Test fun damagedPalaceIsKept() {
        File(PalaceFile.folder(app), "palace.json").writeText("{\"rooms\":["); enter(); assertTrue(said(), "could not be read" in said()); say("place bell x"); at.pause().stop(); PalaceFile.finish(); assertEquals("{\"rooms\":[", File(PalaceFile.folder(app), "palace.json").readText())
        at.restart().resume(); say("help"); press("start again"); say("place bell x"); PalaceFile.finish(); assertTrue(PalaceFile.load(app)!!.things.any { it.text == "x" }); assertTrue(File(PalaceFile.folder(app), "palace.broken.json").exists())
    }

    @Test fun coloursOnTheHomeScreen() {
        val now = LocalDate.now(); book.add(false, "order plate", Due(now.minusDays(2).atStartOfDay(), false)); book.add(false, "sharpen drills", Due(now.atStartOfDay(), false)); book.add(false, "plan job", Due(now.plusDays(3).atStartOfDay(), false))
        fun colours() = listOf("order plate", "sharpen drills", "plan job").map { t -> (find("[ ] $t") as TextView).currentTextColor }
        type("week"); assertEquals(TONES.let { listOf(it[1], it[2], it[0]) }, colours()); wait(1); shot("task-colours"); type("tasks"); wait(1); shot("task-colours-side"); back(); type("options home"); tap("task colours"); type("week"); assertEquals(listOf(FG, FG, FG), colours()); wait(1); shot("task-colours-off"); type("tasks"); wait(1); assertEquals(listOf(FG, FG, FG), colours()); shot("task-colours-off-side"); back(); type("options palace"); wait(1); assertTrue(shadowOf(a).nextStartedActivity.component!!.className.endsWith("PalaceActivity"))
    }

    private fun export(w: World) = ByteArrayOutputStream().also { PalaceFile.export(app, w.write(), 5, it) }.toByteArray()
    @Test fun fileComesBackTheSame() {
        enter(); say("place lantern water the lemon tree"); say("dig shed"); say("wall"); press("use the sample"); press("smaller"); press("smaller"); press("right"); val w = world as World
        val src = PalaceFile.add(app, Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888), true); w.things.last().img = src; val b = export(w); assertTrue("data:image/jpeg;base64," in b.decodeToString().replace("\\/", "/")); assertFalse("pic:" in b.decodeToString()); java.io.File("build/launcher-palace.json").writeBytes(b)
        PalaceFile.picture(app, src).delete(); val r = PalaceFile.import(app, ByteArrayInputStream(b)); assertFalse(r.theirs); assertEquals(w.write().toString(), r.palace.write().toString()); assertTrue(PalaceFile.picture(app, src).exists())
        // Anything damaged is refused, and says so.
        val s = b.decodeToString(); for (bad in listOf("", "hello", "{}", s.dropLast(40), s.replace("\"beams\"", "\"moon\""), s.replace("\"cli-palace\"", "\"cli-notes\""), s.replaceFirst("\"doors\":[", "\"doors\":[\"s\","), s.replace(Regex("base64,.{40}"), "base64,"), "[".repeat(9000), s.replaceFirst("\"version\":1", "\"version\":2")))
            try { PalaceFile.import(app, ByteArrayInputStream(bad.toByteArray())); throw AssertionError("took ${bad.take(60)}") } catch (e: NotOurs) { }
        // What a newer version adds is kept.
        val n = JSONObject(w.write().toString()); n.put("weather", "rain"); n.getJSONArray("rooms").getJSONObject(0).put("smell", "oil"); World.read(n).write().let { assertEquals("rain", it.getString("weather")); assertEquals("oil", it.getJSONArray("rooms").getJSONObject(0).getString("smell")) }
    }
}
