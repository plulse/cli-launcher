package local.clilauncher

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit

/** Notes joined between two devices, and saved through a stand-in for a cloud drive that can fail or lose an upload. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SyncTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = Store(app)
    private val uri = Uri.parse("content://cloud.test/document/1")

    class Cloud : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = MatrixCursor(p!!).apply { addRow(arrayOf("cli-notes.json")) }
        override fun getType(u: Uri) = "application/json"
        override fun insert(u: Uri, v: ContentValues?) = null
        override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
        override fun openFile(u: Uri, mode: String): ParcelFileDescriptor {
            if (offline) throw FileNotFoundException("offline")
            if (mode != "r") writes++
            return ParcelFileDescriptor.open(if (mode != "r" && lose) File(file.path + ".lost") else file, ParcelFileDescriptor.parseMode(mode))
        }
        companion object { lateinit var file: File; var offline = false; var lose = false; var writes = 0 }
    }

    @Before fun start() {
        Cloud.file = File.createTempFile("cloud", ".json"); Cloud.offline = false; Cloud.lose = false; Cloud.writes = 0
        Robolectric.buildContentProvider(Cloud::class.java).create("cloud.test")
    }
    private fun settle(ms: Long = 2_000) { repeat(8) { Thread.sleep(15); ShadowLooper.idleMainLooper() }; ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); repeat(8) { Thread.sleep(15); ShadowLooper.idleMainLooper() } }
    private fun cloud() = Notebook.parse(Cloud.file.readText())
    private fun words(l: List<Item>) = l.filter { !it.gone }.map { it.text }
    private fun item(id: String, text: String, changed: Long, gone: Boolean = false, done: Boolean = false) = Item(id, false, text, done, 1, changed, gone)

    /** The same cases every app that shares the file has to pass. */
    @Test fun sharedCases() {
        val all = org.json.JSONArray(File("../notes-format/cases.json").readText()); assertTrue(all.length() > 5)
        fun items(o: org.json.JSONObject, k: String) = Notebook.parse("{\"app\":\"cli-notes\",\"version\":1,\"items\":${o.getJSONArray(k)}}")
        for (i in 0 until all.length()) all.getJSONObject(i).let { c ->
            val a = items(c, "a"); val b = items(c, "b"); val right = items(c, "merged")
            assertEquals(c.getString("name"), right, Notebook.merge(a, b, c.getLong("now"))); assertEquals(c.getString("name") + ", swapped", right, Notebook.merge(b, a, c.getLong("now")))
        }
    }

    @Test fun sharedOrder() {
        val all = org.json.JSONArray(File("../notes-format/shown.json").readText())
        for (i in 0 until all.length()) all.getJSONObject(i).let { c -> val want = c.getJSONArray("shown"); assertEquals(c.getString("name"), (0 until want.length()).map { want.getString(it) }, Notebook.live(Notebook.parse("{\"app\":\"cli-notes\",\"version\":1,\"items\":${c.getJSONArray("items")}}"), false).map { it.id }) }
    }

    @Test fun sharedMoves() {
        val all = org.json.JSONArray(File("../notes-format/moves.json").readText()); fun nums(a: org.json.JSONArray) = (0 until a.length()).map { a.getLong(it) }
        for (i in 0 until all.length()) all.getJSONObject(i).let { c ->
            val name = c.getString("name"); val was = nums(c.getJSONArray("places")).mapIndexed { k, p -> Item("$k", false, "$k", false, p, 1) }; val from = c.getInt("from"); val to = c.getInt("to")
            store.saveItems(was); Notebook(store).move(was, from, to); val now = Notebook(store).tasks
            assertEquals(name, nums(c.getJSONArray("result")), now.map { it.place }); assertEquals(name, was.map { it.id }.toMutableList().apply { add(to, removeAt(from)) }, now.map { it.id })
            now.forEach { n -> assertEquals("$name: only what moved counts as changed", n.place != was.first { it.id == n.id }.place, n.changed != 1L) }
        }
    }

    @Test fun sharedRepeats() {
        val all = org.json.JSONArray(File("../notes-format/repeats.json").readText())
        for (i in 0 until all.length()) all.getJSONObject(i).let { c -> fun d(k: String) = if (c.has(k)) Due.read(c.getString(k))!! else null
            val r = Repeat.read(c.getString("repeat"))!!; assertEquals(c.getString("repeat"), r.toString()); assertEquals(c.getString("name"), c.getString("next"), r.next(d("due")!!, d("slot"), java.time.LocalDateTime.parse(c.getString("now"))).toString()) }
        listOf("0 day", "01 week", "1 month", "1 month 32", "2 weekday", "1 year", "1000 day", "week").forEach { org.junit.Assert.assertNull(it, Repeat.read(it)) }
    }

    @Test fun sharedTicks() {
        val all = org.json.JSONArray(File("../notes-format/ticks.json").readText()); fun sorted(o: org.json.JSONObject) = org.json.JSONObject().apply { o.keys().asSequence().sorted().forEach { put(it, o.get(it)) } }.toString()
        for (i in 0 until all.length()) all.getJSONObject(i).let { c -> val name = c.getString("name"); val at = java.time.LocalDateTime.parse(c.getString("now"))
            store.saveItems(listOf(Item("a", false, "a", c.optBoolean("done"), 1, 1, false, sorted(c.getJSONObject("before"))))); Notebook(store).tick("a", at)
            val t = Notebook(store).tasks.single(); assertEquals(name, sorted(c.getJSONObject("after")).takeIf { it != "{}" }.orEmpty(), t.extra); assertEquals(name, c.getBoolean("ticked"), t.ticked(at.toLocalDate())); assertEquals(name, c.getBoolean("ticked") && !c.getJSONObject("before").has("repeat"), t.done) }
    }

    @Test fun sharedEarlierDays() {
        val all = org.json.JSONArray(File("../notes-format/earlier.json").readText())
        for (i in 0 until all.length()) all.getJSONObject(i).let { c ->
            fun read(k: String, done: Boolean) = Notebook.parse(org.json.JSONObject().put("app", "cli-notes").put("version", 1).put("items", org.json.JSONArray().put(org.json.JSONObject(c.getJSONObject(k).toString()).put("id", "a").put("kind", "task").put("text", "a").put("done", done).put("made", 1).put("changed", 5).put("deleted", false))).toString()).single()
            store.saveItems(listOf(read("before", c.optBoolean("done")))); Notebook(store).mark("a", java.time.LocalDate.parse(c.getString("day"))); assertEquals(c.getString("name"), read("after", c.optBoolean("ticked")), Notebook(store).items.single().copy(changed = 5)) }
    }

    @Test fun sharedClears() {
        val all = org.json.JSONArray(File("../notes-format/clears.json").readText())
        for (i in 0 until all.length()) all.getJSONObject(i).let { c ->
            fun read(k: String) = Notebook.parse("""{"app":"cli-notes","version":1,"items":[${c.getJSONObject(k).put("changed", 5)}]}""").single()
            store.saveItems(listOf(read("before"))); Notebook(store).clear(listOf("a")); assertEquals(c.getString("name"), read("after"), Notebook(store).items.single().copy(changed = 5)) }
    }

    @Test fun doneByDay() {
        val book = Notebook(store); val d = java.time.LocalDate.of(2027, 1, 4); fun at(n: Long) = d.plusDays(n).atTime(9, 0)
        book.add(false, listOf(Plan("once", null, null), Plan("sweep", Due(at(0), true), Repeat(1, "day")), Plan("oops", null, null))); val (once, sweep, oops) = book.tasks.map { it.id }
        book.tick(once, at(0)); book.tick(sweep, at(0)); book.tick(sweep, at(1)); book.tick(oops, at(1)); book.clear(listOf(once))
        assertEquals(mapOf(d to listOf("once", "sweep"), d.plusDays(1) to listOf("sweep", "oops")), book.done(d, d.plusDays(6))); assertEquals("cleared", listOf("sweep", "oops"), book.tasks.map { it.text })
        book.delete(listOf(oops)); book.tick(sweep, at(1)); assertEquals("deleting leaves nothing, and unticking takes it back", mapOf(d to listOf("once", "sweep")), book.done(d, d.plusDays(6))); assertFalse("oops" in store.items)
        store.saveItems(listOf(Item("x", false, "by an older app", true, 1, at(2).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()))); assertEquals(listOf("by an older app"), book.done(d, d.plusDays(6))[d.plusDays(2)])
    }

    @Test fun unknownDetailsSurviveThePhone() {
        val due = Item("a", false, "order plate", false, 1, 5, extra = """{"due":"2027-01-05","tags":["work",2]}""")
        Cloud.file.writeText(Notebook.write(listOf(due))); assertEquals("written and read the same", listOf(due), cloud())
        Sync.use(app, uri); settle(); val book = Notebook(store); assertEquals(due.extra, book.items.single().extra)
        book.tick("a"); settle(); assertTrue(cloud().single().done); val ticked = due.finished(java.time.LocalDate.now()).extra; assertEquals("after ticking", ticked, cloud().single().extra)
        book.edit("a", "order two plates"); settle(); assertEquals("after editing", ticked, cloud().single().extra)
        val old = book.items; book.delete(listOf("a")); settle(); assertEquals("a deletion keeps nothing", "", cloud().single().extra); assertFalse("2027" in Cloud.file.readText())
        book.restore(old); settle(); assertEquals("undo brings it back", ticked, cloud().single().extra)
    }

    @Test fun laterChangeWinsAndDeletionsStay() {
        val now = 1_000_000L
        val phone = listOf(item("a", "new words", 20), item("b", "", 30, gone = true), item("c", "phone only", 5))
        val desk = listOf(item("a", "old words", 10), item("b", "still here", 25), item("d", "desk only", 6))
        val one = Notebook.merge(phone, desk, now); val two = Notebook.merge(desk, phone, now)
        assertEquals("same on both devices", one, two); assertEquals(setOf("new words", "phone only", "desk only"), words(one).toSet())
        assertEquals("joining again changes nothing", one, Notebook.merge(one, phone, now))
        val tie = listOf(item("a", "x", 5), item("a", "y", 5)); assertEquals(Notebook.merge(tie, emptyList(), now), Notebook.merge(emptyList(), tie.reversed(), now))
        assertEquals("a very old deletion is dropped", 0, Notebook.merge(listOf(item("z", "", 5, gone = true)), emptyList(), 5 + 400L * 24 * 3600 * 1000).size)
    }

    @Test fun oldListsAreTakenInAndKeptReadable() {
        store.notes = listOf("one", "two"); store.tasks = listOf(Task(false, "a"), Task(true, "b"))
        val b = Notebook(store); assertEquals(listOf("one", "two"), b.notes.map { it.text }); assertTrue(b.tasks[1].done)
        val ids = b.items.map { it.id }; assertEquals("ids do not change", ids, b.items.map { it.id })
        b.add(true, "three"); b.tick(b.tasks[0].id); b.edit(b.notes[0].id, "ONE")
        assertEquals("1.6.0 can read them", listOf("ONE", "two", "three"), store.notes); assertEquals(listOf(Task(true, "a"), Task(true, "b")), store.tasks)
        // What 1.6.0 does after an undo: it rewrites only the plain lists.
        val two = b.notes[1].id; store.notes = listOf("ONE", "three", "four"); store.tasks = listOf(Task(false, "a"), Task(true, "b"))
        assertEquals(listOf("ONE", "three", "four"), b.notes.map { it.text }); assertFalse(b.tasks[0].done); assertEquals("same task", ids[2], b.tasks[0].id)
        assertTrue("id reused or marked deleted", b.items.first { it.id == two }.let { it.gone || it.text != "two" })
    }

    @Test fun deleteForgetsTheWordsAndUndoBringsThemBack() {
        val b = Notebook(store); b.add(false, "first"); b.add(false, "secret"); b.add(false, "last")
        val old = b.tasks[1]; b.delete(listOf(old.id)); assertFalse(store.items.contains("secret")); assertEquals(listOf("first", "last"), b.tasks.map { it.text })
        b.restore(listOf(old)); assertEquals("back in its place", listOf("first", "secret", "last"), b.tasks.map { it.text })
    }

    @Test fun savesAndConfirms() {
        val b = Notebook(store); b.add(true, "check welds"); assertNull(Sync.status(app))
        Sync.use(app, uri); settle(0)
        assertEquals(listOf("check welds"), words(cloud())); assertTrue("not yet seen back: ${Sync.status(app)}", Sync.status(app)!!.startsWith("saving"))
        settle(21_000); assertTrue(Sync.status(app)!!, Sync.status(app)!!.startsWith("cli-notes.json saved, checked"))
        b.add(false, "order plate"); b.add(false, "call"); val w = Cloud.writes; settle(); assertEquals("one save for both", w + 1, Cloud.writes); assertEquals(3, words(cloud()).size)
        settle(21_000); assertFalse(store.syncDirty)
        Cloud.offline = true; Sync.check(app); settle(0); assertTrue(Sync.status(app)!!, Sync.status(app)!!.startsWith("could not check")); Cloud.offline = false
        // Another device ticks one, deletes one and adds one.
        Cloud.file.writeText(Notebook.write(cloud().map { when (it.text) { "order plate" -> it.copy(done = true, changed = it.changed + 5000); "check welds" -> it.copy(text = "", gone = true, changed = it.changed + 5000); else -> it } } + item("desk", "from the desk", 9)))
        Sync.check(app); settle(0)
        assertTrue(store.notes.isEmpty()); assertTrue(b.tasks.first { it.text == "order plate" }.done); assertTrue(b.tasks.any { it.text == "from the desk" }); assertEquals("nothing to write back", w + 1, Cloud.writes)
    }

    @Test fun aLostUploadIsSentAgain() {
        Notebook(store).add(true, "important"); Cloud.lose = true; Sync.use(app, uri); settle(0)
        assertEquals("", Cloud.file.readText()); assertTrue(store.syncDirty)
        Cloud.lose = false; settle(21_000); assertEquals(listOf("important"), words(cloud())); settle(41_000); assertFalse(store.syncDirty)
        // If it is lost every time, that is said, and the note is still on the phone.
        Cloud.lose = true; Notebook(store).add(true, "two"); settle(); settle(21_000); settle(41_000); settle(61_000)
        assertTrue(Sync.status(app)!!, Sync.status(app)!!.startsWith("not saved")); assertEquals(2, store.notes.size)
    }

    @Test fun offlineAndWrongFilesAreSafe() {
        Notebook(store).add(true, "mine"); Cloud.offline = true; Sync.use(app, uri); settle(0)
        assertTrue(Sync.status(app)!!, "could not be reached" in Sync.status(app)!!); assertEquals(listOf("mine"), store.notes)
        Cloud.offline = false; Cloud.file.writeText("my shopping list"); Sync.check(app); settle(0)
        assertEquals("someone else's file is left alone", "my shopping list", Cloud.file.readText()); assertTrue("not a notes file" in Sync.status(app)!!)
        Cloud.file.writeText("{\"app\":\"cli-notes\",\"version\":2,\"items\":[]}"); Sync.check(app); settle(0); assertTrue("newer version" in Sync.status(app)!!); assertEquals(0, Cloud.writes)
        Cloud.file.writeText(Notebook.write(listOf(item("a", "x", 1))).dropLast(9)); Sync.check(app); settle(0); assertEquals("half a file is filled again", listOf("mine"), words(cloud()))
        Sync.forget(app); assertNull(Sync.status(app)); assertEquals(listOf("mine"), store.notes); assertTrue(Cloud.file.length() > 0)
    }
}
