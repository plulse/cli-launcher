package local.clilauncher

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telecom.TelecomManager
import android.telephony.SmsManager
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSmsManager
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Without a phone network, Robolectric can't say how many texts a message takes. */
@Implements(SmsManager::class) class Sms : ShadowSmsManager() { @Implementation protected fun divideMessage(s: String): ArrayList<String> = ArrayList(s.chunked(160)) }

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
        val s = say("Open Sam tomorrow"); assertEquals("I can't do that. Keep it?", s.words()); assertEquals("task added: Open Sam, due tomorrow", choose(s.choices().getValue("add as a task")))
        assertEquals("note saved: Delete all my notes.", choose(say("Delete all my notes.").choices().getValue("save as a note"))); assertEquals(3, book.notes.size)
        assertEquals("No open task has that. Keep it?", say("I finished the roof").words())
        // The owner's own words, if they are chosen for the watch and do nothing that can't be said.
        type("list site = tape, camera"); assertTrue(say("site").words().startsWith("I can't")); type("watch 2 site"); assertEquals("site: 2 tasks added", say("Run site.").words())
        type("routine leave = wifi off, note left"); type("watch 1 leave"); assertTrue("it changes a setting", say("leave").words().startsWith("I can't")); assertEquals("chosen, but not by voice", true, "clear" in store.watchCommands && say("clear").words().startsWith("I can't"))
        assertTrue(WatchTalk.bytes(say("note " + "鋼".repeat(400)).words()) <= 500); assertEquals("鋼".repeat(400), book.notes.last().text)
    }

    @Config(shadows = [Sms::class]) @Test fun callsAndTexts() {
        pebbleApp(); on(); var k = 0; val sms = shadowOf(app.getSystemService(SmsManager::class.java)); val phone = shadowOf(app.getSystemService(TelecomManager::class.java))
        fun heard(vararg m: Pair<Int, Any>): Pair<String, List<String>> { val n = sent.size; assertTrue(message(*m)); wait("an answer") { sent.drop(n).any { it[1] == 12u } }; return sent.last { it[1] == 12u }.let { it[WatchTalk.WORDS] as String to (it[WatchTalk.LINES] as String).lines().dropLast(1).map { l -> l.split('\t')[2] } } }
        fun say(q: String) = heard(1 to 5, 3 to "s${++k}", 10 to q)
        fun choose(i: Int) = heard(1 to 6, 3 to "s$k.$i").first
        fun calls() = phone.allOutgoingCalls.size
        assertTrue(say("Call Sam").first.startsWith("Calls and texts are off")); assertEquals("task added: Call Sam", choose(0))
        type("options watch"); shot("watch-people-off"); assertTrue("off, press to allow" in texts()); shadowOf(app).grantPermissions(*People.needed.toTypedArray()); type("options watch"); shot("watch-people"); assertTrue("on" in texts())
        val rows = listOf<Array<Any?>>(arrayOf("Sam Sample", "07 5550 0100", Phone.TYPE_HOME, null), arrayOf("Sam Sample", "0491 570 006", Phone.TYPE_MOBILE, null), arrayOf("Samantha Test", "0491 570 156", Phone.TYPE_MOBILE, null), arrayOf("Help", "000", Phone.TYPE_OTHER, null))
        fake("com.android.contacts", *rows.toTypedArray())
        // Nothing happens before a person is picked, and then once.
        assertEquals("Call?" to listOf("Sam Sample mobile 0491 570 006", "Sam Sample home 07 5550 0100", "on speaker: Sam Sample mobile 0491 570 006", "on speaker: Sam Sample home 07 5550 0100"), say("Call Sam.")); assertEquals(0, calls())
        repeat(2) { assertEquals("calling Sam Sample, on the phone's speaker", choose(2)) }; assertEquals(1, calls()); val made = phone.lastOutgoingCall; assertEquals("0491 570 006", made.address.schemeSpecificPart); assertTrue(made.extras.getBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE))
        assertEquals(listOf("0491570110", "on speaker: 0491570110"), say("Call 0491 570 110").second)
        for (q in listOf("Call triple zero 000", "Call 000", "Dial 112")) say(q); assertEquals("The watch can't call for help. Use the phone." to emptyList<String>(), say("Call 000")); say("Call help"); assertEquals("The watch can't call for help. Use the phone.", choose(0)); assertEquals(1, calls())
        // An offer that was left open does nothing later.
        say("Call Sam"); ShadowLooper.idleMainLooper(3, TimeUnit.MINUTES); assertEquals("That was a while ago. Say it again.", choose(0)); assertEquals(1, calls())
        assertEquals("Send \"I'm late, sorry!\" to?" to listOf("Sam Sample mobile 0491 570 006", "Sam Sample home 07 5550 0100"), say("Text Sam I'm late, sorry!")); assertEquals(null, sms.lastSentMultipartTextMessageParams)
        fun answered(ok: Boolean, i: Int): String { val n = sent.size; assertTrue(message(1 to 6, 3 to "s$k.$i")); wait("the text") { sms.lastSentMultipartTextMessageParams != null }; later(); assertTrue("too early", sent.drop(n).none { it[1] == 12u })
            val p = sms.lastSentMultipartTextMessageParams; assertEquals("0491 570 006", p.destinationAddress); p.sentIntents.forEach { it.send(if (ok) android.app.Activity.RESULT_OK else 1) }; wait("what became of it") { sent.drop(n).any { it[1] == 12u } }; return sent.last { it[1] == 12u }[WatchTalk.WORDS] as String }
        assertEquals("sent to Sam Sample: I'm late, sorry!", answered(true, 0)); assertEquals(listOf("I'm late, sorry!"), sms.lastSentMultipartTextMessageParams.parts); sms.clearLastSentMultipartTextMessageParams()
        assertEquals("sent again, only answered again", "sent to Sam Sample: I'm late, sorry!", choose(0)); assertEquals(null, sms.lastSentMultipartTextMessageParams)
        say("Text Sam Sample saying the gate is shut"); assertEquals("NOT sent to Sam Sample. The phone could not send it.", answered(false, 0)); assertEquals(listOf("the gate is shut"), sms.lastSentMultipartTextMessageParams.parts)
        assertEquals("Say the message too, such as: text Sam I'm on my way.", say("Text Sam").first)
        assertTrue(WatchTalk.bytes(say("Text Sam " + "鋼".repeat(200)).first) <= 90)
        app.contentResolver; fake("com.android.contacts"); assertEquals("No contact matches Robin. Keep it?", say("Call Robin").first); assertEquals("No contact matches that. Keep it?", say("Text Robin I'm late").first)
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
