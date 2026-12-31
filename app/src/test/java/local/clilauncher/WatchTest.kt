package local.clilauncher

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import io.rebble.pebblekit2.client.PebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.TimelinePin
import io.rebble.pebblekit2.common.model.TimelineResult
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

/** A made-up Pebble app and watch on the other end. */
class WatchTest : Screen() {
    private val sent = ArrayList<Map<Int, Any>>()
    private val pins = LinkedHashMap<String, TimelinePin>()
    private var answer: TimelineResult = TimelineResult.Success
    private var inserts = 0
    private val store get() = Store(app)
    private val book get() = Notebook(store)

    private inner class Pebble : PebbleSender {
        private val w = WatchIdentifier("W")
        override suspend fun sendDataToPebble(watchappUUID: UUID, data: PebbleDictionary, watches: List<WatchIdentifier>?): Map<WatchIdentifier, TransmissionResult> { assertEquals(Watch.APP, watchappUUID); sent += data.map { it.key.toInt() to it.value.value }.toMap(); return mapOf(w to TransmissionResult.Success) }
        override suspend fun startAppOnTheWatch(watchappUUID: UUID, watches: List<WatchIdentifier>?) = mapOf(w to TransmissionResult.Success)
        override suspend fun stopAppOnTheWatch(watchappUUID: UUID, watches: List<WatchIdentifier>?) = mapOf(w to TransmissionResult.Success)
        override suspend fun insertTimelinePin(watchappUUID: UUID, timelinePin: TimelinePin): TimelineResult { inserts++; if (answer == TimelineResult.Success) pins[timelinePin.id] = timelinePin; return answer }
        override suspend fun deleteTimelinePin(watchappUUID: UUID, id: String): TimelineResult = if (pins.remove(id) == null) TimelineResult.FailedUnknownPin else TimelineResult.Success
        override fun close() {}
    }

    private fun pebbleApp() {
        val n = ComponentName("coredevices.coreapp", "coredevices.coreapp.Send"); val p = shadowOf(app.packageManager)
        install("Pebble", n.packageName); p.addOrUpdateService(ServiceInfo().apply { packageName = n.packageName; name = n.className; exported = true; applicationInfo = app.packageManager.getApplicationInfo(n.packageName, 0) })
        p.addIntentFilterForService(n, IntentFilter("io.rebble.pebblekit2.SEND_DATA_TO_WATCH").apply { addCategory(Intent.CATEGORY_DEFAULT) })
    }
    private fun number(n: Int) = PebbleDictionaryItem.UInt32(n.toUInt())
    private fun message(vararg m: Pair<Int, Any>) = Watch.receive(app, m.associate { (k, v) -> k.toUInt() to if (v is Int) number(v) else PebbleDictionaryItem.Text(v as String) })
    /** Moves the screen's clock on as well, because changes wait a moment before they are sent. */
    private fun later() { ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS); settle() }
    private fun wait(what: String, ok: () -> Boolean) = soon(what) { later(); ok() }
    private fun states() = sent.filter { it[WatchTalk.KIND] == 10u }
    private fun lines() = (states().last()[WatchTalk.LINES] as String).lines().filter { it.startsWith("T") }.map { it.split('\t') }
    private fun on() { type("options watch"); tap("turn on"); wait("on") { store.watch == "coredevices.coreapp" } }

    @Before fun pebble() { Watch.sender = { Pebble() } }
    @After fun off() { Watch.opened(app, false); store.watch = "" }

    @Test fun offUntilTheUserSaysSo() {
        type("task order plate tomorrow 2pm"); assertFalse(message(1 to 1, 2 to 1)); type("options watch"); assertTrue("The Pebble app is not on this phone." in texts())
        pebbleApp(); type("options"); tap("watch"); assertTrue("pebble" in texts()); shot("watch-off"); assertFalse("still off", message(1 to 1)); assertEquals(0, sent.size + inserts)
        tap("turn on"); wait("the pin") { pins.size == 1 }; settle(); assertTrue(texts().toString(), "on, with 1 task on the timeline" in texts()); shot("watch-on")
        assertEquals("order plate", pins.values.single().layout.title)
        tap("turn off"); wait("no pins") { pins.isEmpty() }; assertFalse(message(1 to 1)); assertTrue("turn on" in texts())
    }

    @Test fun tasksOnTheWatch() {
        pebbleApp(); on(); val today = LocalDate.now()
        val (a, b) = book.add(false, listOf(Plan("sweep", Due(today.atStartOfDay(), false), null), Plan("bins", Due(today.atStartOfDay(), false), Plan.split("bins every week", LocalDateTime.now()).repeat!!)))
        assertTrue(message(1 to 1, 2 to 1)); wait("the list") { states().isNotEmpty() && lines().size == 2 }; assertEquals(0u, states().last()[WatchTalk.TIMER]); assertEquals(1u, states().last()[WatchTalk.RULES])
        val one = lines().first { it[4] == "sweep" }[1]; val two = lines().first { it[4] == "bins" }[1]
        repeat(2) { assertTrue(message(1 to 2, 3 to one, 4 to 1)); assertTrue(message(1 to 2, 3 to two, 4 to 1)) }
        assertTrue(book.tasks.first { it.id == a }.done); val t = book.tasks.first { it.id == b }; assertTrue("moved on once", t.resting(today)); assertEquals(1, t.days.size)
        wait("ticked there") { lines().size == 2 && lines().all { it[2] == "d" } }
        assertTrue(message(1 to 2, 3 to one, 4 to 0)); assertFalse(book.tasks.first { it.id == a }.done)
        assertTrue(message(1 to 2, 3 to lines().first { it[4] == "bins" }[1], 4 to 0)); assertFalse(book.tasks.first { it.id == b }.ticked(today))
        val n = states().size; assertTrue("an unknown one is answered", message(1 to 2, 3 to "0", 4 to 1)); wait("an answer") { states().size > n }
        assertFalse(message(1 to 2, 4 to 1)); assertFalse(message(1 to 2, 3 to one, 4 to 5)); assertFalse(message(1 to 77)); assertFalse(message(3 to one))
        val m = states().size; type("task call site today"); wait("a change on the phone") { states().size > m && lines().any { it[4] == "call site" } }
        settle(); Watch.opened(app, false); val k = states().size; type("task more today"); later(); assertEquals("closed, so nothing is sent", k, states().size)
    }

    @Test fun timerAndCommands() {
        pebbleApp(); on(); assertTrue(message(1 to 3, 5 to 10)); assertTrue(store.timerEnd - System.currentTimeMillis() in 590_000..600_000); wait("the timer") { states().lastOrNull()?.get(WatchTalk.TIMER) == (store.timerEnd / 1000).toUInt() }
        assertTrue(message(1 to 3, 5 to 0)); assertEquals(0L, store.timerEnd); assertFalse(message(1 to 3, 5 to 1000))
        fun said(q: String): String { val n = sent.size; assertTrue(q, message(1 to 4, 7 to q)); wait("an answer to $q") { sent.drop(n).any { it[1] == 11u } }; return sent.last { it[1] == 11u }[WatchTalk.SAID] as String }
        assertFalse("not chosen", message(1 to 4, 7 to "note hello")); assertTrue(book.notes.isEmpty())
        val cam = ShadowCameraCharacteristics.newCameraCharacteristics(); shadowOf(cam).set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true); shadowOf(app.getSystemService(CameraManager::class.java)).addCamera("0", cam)
        assertEquals("torch on", said("torch")); assertEquals("torch off", said("torch")); assertEquals("timer set", said("timer 10")); assertEquals("music: play", said("play"))
        type("routine leave = timer 5, note left the site, wifi off"); assertEquals("watch 1: leave", type("watch 1 leave")); assertEquals("leave: timer set, note saved, Shizuku is not running", said("leave")); assertEquals("left the site", book.notes.single().text)
        type("list site = tape, camera"); type("watch 2 site"); assertEquals("site: 2 tasks added", said("site")); assertEquals("site: 0 tasks added, 2 already there", said("site"))
        type("routine leave = apps"); assertEquals("changed since", "leave needs the phone's screen", said("leave"))
        assertTrue(type("watch 3 outlook").contains("needs the phone's screen")); assertTrue(type("watch 3 note ${"x".repeat(40)}").contains("too long")); assertEquals(listOf("leave", "site", "play", "next", "prev", "clear"), store.watchCommands)
        type("options watch"); tap("commands"); shot("watch-commands"); tap("watch 3"); shot("watch-choose"); assertTrue("leave can't run there now", "site" in texts() && "leave" !in texts()); tap("bluetooth off"); assertEquals("bluetooth off", store.watchCommands[2])
    }

    @Test fun speaking() {
        pebbleApp(); assertFalse("still off", message(1 to 5, 3 to "a", 10 to "note hello")); on(); assertTrue(book.notes.isEmpty()); val today = LocalDate.now()
        fun heard(f: () -> Boolean): Map<Int, Any> { val n = sent.size; assertTrue(f()); wait("an answer") { sent.drop(n).any { it[1] == 12u } }; return sent.last { it[1] == 12u } }
        var k = 0
        fun say(q: String) = heard { message(1 to 5, 3 to "s${++k}", 10 to q) }
        fun Map<Int, Any>.words() = this[WatchTalk.WORDS] as String
        fun Map<Int, Any>.choices() = (this[WatchTalk.LINES] as String).lines().dropLast(1).map { it.split('\t') }.onEach { assertEquals("O", it[0]) }.associate { it[2] to it[1] }
        fun choose(id: String) = heard { message(1 to 6, 3 to id) }.words()
        assertFalse(message(1 to 5, 10 to "note hello")); assertFalse(message(1 to 5, 3 to "x", 10 to " ")); assertFalse(message(1 to 6))
        assertEquals("note saved: the gate is 2.4 m wide", say("Note the gate is 2.4 m wide.").words())
        repeat(2) { assertEquals("sent twice", "note saved: once", heard { message(1 to 5, 3 to "same", 10 to "note once") }.words()) }; assertEquals(listOf("the gate is 2.4 m wide", "once"), book.notes.map { it.text })
        assertEquals("task added: sweep the shop, due today", say("Add a task to sweep the shop today.").words()); assertEquals("12 * 3 = 36", say("What's 12 times 3?").words()); assertEquals("", say("What's 12 times 3?")[WatchTalk.LINES])
        wait("the new task") { states().isNotEmpty() && lines().any { it[4] == "sweep the shop" } }; assertTrue((states().last()[WatchTalk.LINES] as String).startsWith("S\n"))
        assertTrue(say("Set a timer for 10 minutes").words().startsWith("timer set, until ")); assertTrue(store.timerEnd - System.currentTimeMillis() in 590_000..600_000); assertEquals("timer off", say("Cancel the timer").words()); assertEquals(0L, store.timerEnd)
        // Nothing is ticked before one is chosen, and only once.
        book.add(false, "sweep the yard"); val which = say("Tick off sweep the shop"); assertEquals("Which one is done?", which.words()); assertEquals(listOf("sweep the shop", "sweep the yard"), which.choices().keys.toList()); assertTrue(book.tasks.none { it.done })
        val id = which.choices().getValue("sweep the shop"); repeat(2) { assertEquals("done: sweep the shop", choose(id)) }; assertEquals(listOf("sweep the shop"), book.tasks.filter { it.ticked(today) }.map { it.text })
        assertEquals("That was a while ago. Say it again.", choose(which.choices().getValue("sweep the yard")))
        // Anything else is offered, and never done.
        val s = say("Call Sam tomorrow"); assertEquals("I can't do that. Keep it?", s.words()); assertEquals("task added: Call Sam, due tomorrow", choose(s.choices().getValue("add as a task")))
        assertEquals("note saved: Delete all my notes.", choose(say("Delete all my notes.").choices().getValue("save as a note"))); assertEquals(3, book.notes.size)
        assertEquals("No open task has that. Keep it?", say("I finished the roof").words())
        // The owner's own words, if they are chosen for the watch and do nothing that can't be said.
        type("list site = tape, camera"); assertTrue(say("site").words().startsWith("I can't")); type("watch 2 site"); assertEquals("site: 2 tasks added", say("Run site.").words())
        type("routine leave = wifi off, note left"); type("watch 1 leave"); assertTrue("it changes a setting", say("leave").words().startsWith("I can't")); assertEquals("chosen, but not by voice", true, "clear" in store.watchCommands && say("clear").words().startsWith("I can't"))
        assertTrue(WatchTalk.bytes(say("note " + "鋼".repeat(400)).words()) <= 500); assertEquals("鋼".repeat(400), book.notes.last().text)
    }

    @Test fun timeline() {
        pebbleApp(); answer = TimelineResult.FailedNoPermissions; val at = LocalDateTime.now().plusDays(1).withNano(0).withSecond(0)
        val id = book.add(false, "order plate", Due(at, true)).single(); on(); wait("the reason") { "refused" in store.watchError }; type("options watch"); shot("watch-refused"); assertTrue(texts().any { "the Pebble app refused" in it })
        answer = TimelineResult.Success; Watch.changed(app); wait("tried again") { pins.keys == setOf(id) }; settle(); assertEquals("", store.watchError); val n = inserts
        Watch.changed(app); later(); assertEquals("nothing new, nothing sent", n, inserts)
        book.due(id, Due(at.plusHours(1), true)); wait("moved") { inserts == n + 1 }; assertEquals(at.plusHours(1).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), pins.getValue(id).startTime.toEpochMilliseconds())
        book.tick(id); wait("gone once ticked") { pins.isEmpty() }
    }

    @Test fun dictionary() {
        shadowOf(app).checkActivities(true); assertTrue(type("dict 食べる").contains("not on this phone")); shot("dict-missing"); shadowOf(app).checkActivities(false); tap("where to get it"); assertEquals("https://github.com/plulse/cli-dictionary/releases", started().dataString)
        type("dict 食べる 飲む"); val i = started()
        assertEquals(ComponentName("local.clidictionary", "local.clidictionary.Main"), i.component); assertEquals(Intent.ACTION_SEARCH, i.action); assertEquals("食べる 飲む", i.getStringExtra(SearchManager.QUERY))
    }
}
