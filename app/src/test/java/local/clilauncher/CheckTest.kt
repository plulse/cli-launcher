package local.clilauncher

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class CheckTest : Screen() {
    private val store get() = Store(app)
    private val book get() = Notebook(store)
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val shown get() = nm.activeNotifications.filter { it.id == Check.ID }.map { it.notification }
    private fun says(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun silent(n: Notification) = n.group != null && n.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY
    private fun alarm() = alarms("CheckReceiver").map { it.triggerAtMs }
    /** Android delivers these on the virtual phone. Here they are handed over. */
    private fun press(p: android.app.PendingIntent) { assertEquals("local.clilauncher.CheckReceiver", shadowOf(p).savedIntent.component!!.className); Check.press(app, shadowOf(p).savedIntent); settle() }
    /** As it is once a morning's time has come and nothing was checked. */
    private fun morning() { store.checked = "${LocalDate.now().minusDays(3)}"; store.checkRung = ""; Check.press(app, Intent()); settle() }

    @Test fun whichDayIsWaiting() {
        val day = LocalDate.of(2027, 1, 4); fun at(h: Int, m: Int = 0) = day.atTime(h, m)
        assertEquals(day.minusDays(1), Check.latest(at(6, 59), 420)); assertEquals(day, Check.latest(at(7), 420))
        assertFalse(Check.waiting(at(6, 59), 420, day.minusDays(1))); assertTrue(Check.waiting(at(7), 420, day.minusDays(1))); assertFalse(Check.waiting(at(23), 420, day))
        assertTrue("yesterday's stays through the night", Check.waiting(at(2), 420, day.minusDays(2))); assertFalse("off", Check.waiting(at(9), -1, day.minusDays(2))); assertFalse("not started", Check.waiting(at(9), 420, null))
        assertFalse("flying west", Check.waiting(at(9), 420, day.plusDays(1))); assertTrue("the clock was wrong", Check.waiting(at(9), 420, day.plusDays(400)))
    }

    @Test fun commands() {
        assertEquals(listOf(Cmd.Check(420), Cmd.Check(390), Cmd.Check(1125), Cmd.Check(-1), Cmd.Checked, Cmd.Options("check")), listOf("check 7am", "check 6:30", "check 6.45pm", "check off", "checked", "check").map { Cmd.parse(it) })
        listOf("check 7", "check 20m", "check 25:00", "check 7am tea").forEach { assertEquals(it, Cmd.Usage(Cmd.CHECK), Cmd.parse(it)) }
        assertEquals(Cmd.Open("check in app"), Cmd.parse("check in app"))
    }

    @Test fun staysUntilChecked() {
        assertEquals("nothing until the next morning", 0, shown.size)
        val next = LocalDate.now().atTime(7, 0).let { if (it > LocalDateTime.now()) it else it.plusDays(1) }
        assertEquals(listOf(next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()), alarm())
        book.add(false, "send quote", Due(LocalDate.now().minusDays(1).atStartOfDay(), false)); book.add(false, "order plate", Due(LocalDate.now().atStartOfDay(), false)); book.add(false, "no date")
        morning(); val n = shown.single()
        assertEquals("3 open, 1 due today, 1 overdue", says(n)); assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0); assertEquals(0, n.flags and Notification.FLAG_AUTO_CANCEL); assertFalse("it rings", silent(n)); assertEquals(listOf("checked"), n.actions.map { it.title })
        nm.cancel(Check.ID); press(n.deleteIntent); assertTrue("back after a swipe, without a sound", silent(shown.single()))
        book.tick(book.tasks.first { it.text == "order plate" }.id); assertEquals("2 open, 1 overdue", says(shown.single())); assertTrue(silent(shown.single()))
        nm.cancel(Check.ID); open(); assertEquals("back after a restart", 1, shown.size)
        press(shown.single().actions[0].actionIntent); assertEquals(0, shown.size); assertFalse(Check.waiting(app)); assertEquals("the next one is still set", 1, alarm().size)
        Check.schedule(app); book.add(false, "later"); assertEquals("done for the day", 0, shown.size)
    }

    @Test fun onTheScreens() {
        book.add(false, "order plate"); morning(); type("tasks"); shot("check-tasks"); tap("morning check"); assertFalse("morning check" in texts()); assertEquals(0, shown.size)
        type("version"); morning(); shown.single().contentIntent.send(); val i = shadowOf(app).nextStartedActivity; screen.newIntent(i); screen.pause().resume(); settle(); assertTrue("${texts()}", "morning check" in texts())
        NoteFeed.set(NoteListener.pick(nm.activeNotifications.toList())); MainActivity::class.java.getDeclaredMethod("back").apply { isAccessible = true }.invoke(a); settle(); assertTrue("${texts()}", "checked" in texts()); shot("check-home")
        tap("checked"); assertEquals(0, shown.size)
        morning(); assertEquals("task list checked", type("checked")); assertEquals(0, shown.size)
    }

    @Test fun choosingATime() {
        type("options"); tap("notes + backup"); assertTrue("7:00" in texts()); tap("morning check"); shot("check-options"); tap("6:00"); assertEquals(360, store.checkAt); assertEquals("not at once", 0, shown.size)
        morning(); val sound = store.checkRung; assertTrue(sound.isNotEmpty()); assertEquals("morning check at 6:45 each day", type("check 6:45")); assertEquals("a waiting one stays", 1, shown.size); assertEquals(405, store.checkAt)
        assertEquals("No morning check any more.", type("check off")); assertEquals(0, shown.size); assertTrue(alarm().isEmpty())
        type("check 7am"); assertEquals("on again starts with the next morning", 0, shown.size); assertEquals(1, alarm().size)
        store.checkAt = 330; val saved = Backup.write(app, store, 1); store.checkAt = 420; Backup.put(app, store, Backup.read(saved)!!); assertEquals(330, store.checkAt)
    }
}
