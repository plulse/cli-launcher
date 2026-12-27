package local.clilauncher

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.ClipboardManager
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** What 1.15.0 added to the prompt: search, lists, done and the log, and reminders as tasks. */
class PromptTest : Screen() {
    private val store get() = Store(app)
    private val book get() = Notebook(store)
    private val zone = TimeZone.getDefault()
    @After fun putZoneBack() = TimeZone.setDefault(zone)

    @Test fun commands() {
        assertEquals(Cmd.Search("ring sample"), Cmd.parse("search ring sample")); assertEquals(Cmd.Done("today"), Cmd.parse("done")); assertEquals(Cmd.Done("week"), Cmd.parse("Done this week")); assertEquals(Cmd.Done("last week"), Cmd.parse("done last week")); assertTrue(Cmd.parse("done oven") is Cmd.Usage)
        assertEquals(Cmd.NewList("site", listOf("tape", "camera", "ppe")), Cmd.parse("list Site = tape, camera, ppe")); assertEquals(Cmd.NewList("a", listOf("b, c", "d")), Cmd.parse("list a = b, c; d")); assertEquals(Cmd.ShowList("site"), Cmd.parse("list site")); assertEquals(Cmd.DeleteList("site"), Cmd.parse("list del site")); assertTrue(Cmd.parse("list a b = c") is Cmd.Usage); assertEquals(Cmd.Lists, Cmd.parse("lists"))
        assertEquals(Cmd.Log(false), Cmd.parse("log")); assertEquals(Cmd.Log(true), Cmd.parse("log clear")); assertEquals(Cmd.NewRoutine("a", listOf("torch", "desk")), Cmd.parse("routine a = torch, desk"))
    }

    @Test fun searchFindsNotesAndTasks() {
        book.add(false, "Order 6 mm plate #work"); book.add(false, "sweep"); book.add(true, "plate prices\nper sheet"); book.add(false, "old plate"); book.tick(book.tasks.last().id)
        prompt.setText("plat"); settle(); shot("search-typing"); assertEquals("${texts()}", listOf("Order 6 mm plate #work", "plate prices per sheet", "old plate"), texts().filter { "plate" in it }); assertTrue("enter" in texts())
        prompt.setText("pl"); settle(); assertFalse("too short", texts().any { "plate" in it })
        type("plate"); shot("search"); assertTrue("${texts()}", "search: plate" in texts()); assertTrue("[ ] Order 6 mm plate #work" in texts()); assertTrue("1. plate prices\nper sheet" in texts()); assertFalse("[ ] sweep" in texts())
        tap("show all"); assertTrue("[ ] sweep" in texts()); type("search #work order"); assertFalse("1. plate prices\nper sheet" in texts()); tap("[ ] Order 6 mm plate #work"); assertTrue("still ticks", book.tasks[0].done)
        assertEquals("No note or task has zebra.", type("search zebra")); assertTrue("an app still comes first", type("maps").startsWith("opening maps")); assertTrue(type("zebra").startsWith("Not found"))
        assertTrue(Notebook.matches("a #workshop", "work")); assertFalse(Notebook.matches("a #workshop", "#work")); assertTrue(Notebook.matches("Bolts #6 M12", "m12 #6"))
    }

    @Test fun listsAddTasks() {
        assertEquals("site adds: tape, Camera, ring Sample tomorrow", type("list site = tape, Camera, ring Sample tomorrow")); assertTrue(type("list maps = x").contains("already does something")); assertTrue(type("routine site = torch").contains("already does something"))
        book.add(false, "camera"); type("site"); shot("list"); assertTrue("${texts()}", "site: 2 tasks added, 1 already there" in texts()); assertEquals(listOf("camera", "tape", "ring Sample"), book.tasks.map { it.text }); assertEquals(LocalDate.now().plusDays(1).toString(), book.tasks[2].due.toString())
        tap("undo"); assertEquals(listOf("camera"), book.tasks.map { it.text }); book.tick(book.tasks[0].id); type("site"); assertEquals("a ticked one is added again", 4, book.tasks.size); assertEquals("site: 0 tasks added, 3 already there", type("site"))
        type("options"); tap("lists"); shot("lists"); tap("site"); tap("change"); assertEquals("list site = tape, Camera, ring Sample tomorrow", prompt.text.toString()); prompt.setText(""); type("list del site"); assertTrue(store.lists.isEmpty()); assertTrue(type("site").startsWith("Not found"))
        store.lists = mapOf("a" to "b"); val saved = Backup.read(Backup.write(app, store, 1))!!; store.lists = emptyMap(); Backup.put(app, store, saved); assertEquals("in the backup", mapOf("a" to "b"), store.lists)
    }

    @Test fun doneShowsWhatWasTicked() {
        assertEquals("Nothing ticked today.", type("done")); assertEquals("Nothing ticked this week.", type("done week"))
        book.add(false, "send quote"); val id = book.tasks[0].id; book.tick(id); book.add(false, "earlier"); book.tick(book.tasks[1].id, LocalDate.now().minusDays(1).atTime(9, 0))
        type("tasks"); tap("clear ticked"); assertTrue(book.tasks.isEmpty()); type("done"); shot("done"); assertTrue("cleared but remembered: ${texts()}", "[x] send quote" in texts()); assertFalse("[x] earlier" in texts())
        tap("copy"); assertTrue(app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.endsWith("\n- send quote")); type("done yesterday"); assertTrue("[x] earlier" in texts())
        type("done"); book.restore(book.items.map { it.copy(extra = "") }); settle(); assertTrue(type("done").startsWith("Nothing"))
    }

    @Test fun remindersFromBeforeBecomeTasks() {
        val soon = System.currentTimeMillis() + 3_600_000; store.dueAlerts = false; Reminders.add(app, soon, "old one"); Reminders.schedule(app); assertEquals("they would never ring as tasks", 1, Reminders.all(app).size)
        store.dueAlerts = true; Reminders.schedule(app); Reminders.schedule(app); assertEquals(0, Reminders.all(app).size); val t = book.tasks.single(); assertEquals("old one", t.text); val at = t.due!!.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); assertTrue(at in soon..soon + 60_000)
        store.dueAlerts = false; type("remind 3h tea"); assertTrue("${texts()}", "It won't ring, because notifications for tasks are off." in texts()); tap("turn them on"); assertTrue(store.dueAlerts)
    }

    @Test fun ringsOnceWhereverThePhoneIs() {
        // The morning check moves with the clock too, and has its own tests.
        Check.set(app, -1)
        val nm = app.getSystemService(NotificationManager::class.java); val am = shadowOf(app.getSystemService(AlarmManager::class.java)); fun next() = am.scheduledAlarms.minOfOrNull { it.triggerAtMs }
        fun zone(id: String) { TimeZone.setDefault(TimeZone.getTimeZone(id)); ClockReceiver().onReceive(app, Intent(Intent.ACTION_TIMEZONE_CHANGED)) }
        zone("Australia/Brisbane"); val due = LocalDateTime.now().plusHours(5).withSecond(0).withNano(0); book.add(false, "toolbox", Due(due, true)); val then = next()!!
        zone("Australia/Sydney"); val summer = LocalDate.now().let { ZoneId.of("Australia/Sydney").rules.isDaylightSavings(it.atStartOfDay(ZoneId.of("Australia/Sydney")).toInstant()) }
        assertEquals("the same time by the clock there", then - if (summer) 3_600_000 else 0, next()); zone("Asia/Tokyo"); assertEquals(then + 3_600_000, next())
        // Rang in Tokyo, then the phone goes west, where it is not yet that time.
        val now = LocalDateTime.now().withSecond(0).withNano(0); store.dueSeen = 1; store.saveItems(listOf(book.items[0].with("due", "${Due(now.minusMinutes(20), true)}").copy(changed = 1)))
        Dues.ring(app); assertEquals(1, nm.activeNotifications.size); assertTrue("late", nm.activeNotifications[0].notification.extras.getCharSequence("android.text")!!.startsWith("overdue")); nm.cancelAll(); zone("Asia/Shanghai"); Dues.ring(app); assertEquals(0, nm.activeNotifications.size); assertNull("not again an hour later", next())
        zone("Asia/Tokyo"); book.add(false, "typed late", Due(now.minusHours(1), true)); assertNull("it was already late when it was typed", next())
    }

    @Test fun aLateTaskFromTheComputerStillRings() {
        val nm = app.getSystemService(NotificationManager::class.java); val now = LocalDateTime.now().withSecond(0).withNano(0); store.dueSeen = 1; val hour = System.currentTimeMillis() - 3_600_000
        fun item(id: String, ago: Long) = Item(id, false, id, false, 1, hour).with("due", "${Due(now.minusMinutes(ago), true)}")
        book.join(listOf(item("a", 5))); Dues.ring(app); assertEquals(1, nm.activeNotifications.size); book.join(listOf(item("b", 30))); Dues.ring(app); assertEquals("due before the last one that rang", 2, nm.activeNotifications.size); nm.cancelAll(); Dues.ring(app); assertEquals(0, nm.activeNotifications.size)
    }

    @Test fun logKeepsCrashes() {
        assertEquals("Nothing has gone wrong.", type("log")); assertTrue("watching", Thread.getDefaultUncaughtExceptionHandler() is Faults.Keeper); var passedOn = 0
        Faults.Keeper(app) { _, _ -> passedOn++ }.uncaughtException(Thread.currentThread(), IllegalStateException("made up")); assertEquals("Android still gets it", 1, passedOn)
        repeat(12) { Faults.note(app, RuntimeException("n$it")) }; assertEquals(10, Faults.all(app).size); assertTrue("newest first", "n11" in Faults.all(app)[0].detail)
        type("log"); shot("log"); tap("stopped: RuntimeException"); shot("log-one"); assertTrue("${texts()}", texts().any { it.startsWith("version ") && "PromptTest" in it }); tap("copy"); type("log clear"); assertEquals("Nothing has gone wrong.", type("log"))
    }

    @Test fun hourlyOnlyWithAFile() {
        val jobs = app.getSystemService(JobScheduler::class.java); Sync.hourly(app); assertNull(jobs.getPendingJob(1)); assertFalse("nothing to do", Sync.quietly(app) {})
        store.syncFile = "content://x/y"; Sync.hourly(app); assertNotNull(jobs.getPendingJob(1)); assertEquals(3_600_000, jobs.getPendingJob(1)!!.intervalMillis); Sync.forget(app); assertNull(jobs.getPendingJob(1))
    }
}
