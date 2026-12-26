package local.clilauncher

import android.app.AlarmManager
import android.app.NotificationManager
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalDateTime

class DueTest : Screen() {
    private val now = LocalDateTime.of(2026, 12, 25, 10, 0) // a Friday
    private val book get() = Notebook(Store(app))

    @Test fun daysAtTheEnd() {
        fun s(q: String) = Due.split(q, now).let { (t, d) -> "$t|${d ?: ""}" }
        assertEquals("order plate|2027-01-01T14:00", s("order plate fri 2pm").replace("2026-12-25T14:00", "2027-01-01T14:00")); assertEquals("order plate|2026-12-25T14:00", s("order plate fri 2pm"))
        assertEquals("order plate|2027-01-12", s("order plate 12 jan")); assertEquals("ring Sample|2026-12-26", s("ring Sample tomorrow")); assertEquals("pay|2027-03-04", s("pay due 4/3")); assertEquals("call|2026-12-25T15:30", s("call at 3:30pm"))
        listOf("order 3/4 plate", "fit bolts 3/4", "rod 6.30", "order 6 mm plate", "monday", "fri 2pm meeting notes").forEach { assertEquals("$it|", s(it)) }
        assertEquals("today", 0, Due.read("2026-12-25")!!.words(now).indexOf("due today")); assertEquals("overdue, yesterday 09:00", Due.read("2026-12-24T09:00")!!.words(now)); assertEquals("due tue 12 jan 2027", Due.read("2027-01-12")!!.words(now)); listOf("soon", "2027-02-30", "2027-01-05T14:00:00Z", "2027-02-30T10:00").forEach { assertNull(it, Due.read(it)) }
        assertEquals(setOf("#work", "#site-2"), Notebook.tags("#Work bolts #6 a#b #site-2"))
    }

    @Test fun dueInTheListAndToday() {
        assertTrue(type("task order plate today 11:59pm").startsWith("task added: order plate, due today 23:59")); assertEquals("${LocalDate.now()}T23:59", book.tasks.single().due.toString())
        book.add(false, "send quote", Due(LocalDate.now().minusDays(1).atStartOfDay(), false)); book.add(false, "later", Due(LocalDate.now().plusDays(9).atStartOfDay(), false)); book.add(false, "no date")
        assertEquals(listOf("send quote", "order plate"), Agenda.due(app, false).map { it.text }); assertTrue(Agenda.due(app, true).isEmpty())
        type("tasks"); assertTrue("${texts()}", texts().any { it == "[ ] send quote\n    overdue, yesterday" }); shot("due-list")
        target("[ ] no date").performLongClick(); settle(); tap("due"); val box = a.findViewById<EditText>(R.id.jot); shot("due-edit"); box.setText("nonsense"); tap("save"); assertNull(book.tasks[3].due); box.setText("tomorrow"); tap("save")
        assertEquals(listOf("no date"), Agenda.due(app, true).map { it.text }); target("[ ] no date\n    due tomorrow").performLongClick(); settle(); tap("due"); box.setText("none"); tap("save"); assertNull(book.tasks[3].due); assertEquals("no date", book.tasks[3].text)
    }

    @Test fun pinsMovesTagsAndLines() {
        listOf("one #work", "two", "three #work").forEach { book.add(false, it) }; book.add(true, "first line\n  second line"); type("tasks")
        fun order() = book.tasks.map { it.text.substringBefore(' ') }
        target("[ ] three #work").performLongClick(); settle(); tap("up"); assertEquals(listOf("one", "three", "two"), order()); tap("up"); tap("up"); assertEquals(listOf("three", "one", "two"), order()); tap("down"); assertEquals(listOf("one", "three", "two"), order())
        tap("pin"); assertEquals(listOf("three", "one", "two"), order()); assertTrue("^ [ ] three #work" in texts()); shot("pinned"); tap("down"); assertEquals("a pinned one stays above the rest", listOf("three", "one", "two"), order()); tap("unpin"); assertEquals(listOf("one", "three", "two"), order()); tap("cancel")
        tap("#work"); assertFalse("[ ] two" in texts()); assertTrue("[ ] one #work" in texts()); shot("tagged"); tap("#work"); assertTrue("[ ] two" in texts())
        tap("1. first line\n  second line"); shot("long-note"); val box = a.findViewById<EditText>(R.id.jot); box.setText(box.text.toString() + "\nthird  "); tap("save"); assertEquals("first line\n  second line\nthird", book.notes.single().text)
    }

    @Test fun notifiesWhenDue() {
        val am = app.getSystemService(AlarmManager::class.java); val nm = app.getSystemService(NotificationManager::class.java); val soon = LocalDateTime.now().plusMinutes(3).withSecond(0).withNano(0)
        fun set() = shadowOf(am).scheduledAlarms.any { shadowOf(it.operation).savedIntent.component?.className?.endsWith("DueReceiver") == true }
        book.add(false, "whole day", Due(LocalDate.now().atStartOfDay(), false)); assertFalse("a day alone does not notify", set()); book.add(false, "ring Sample", Due(soon, true)); assertTrue(set())
        Dues.ring(app); assertEquals("too early", 0, nm.activeNotifications.size); val t = book.tasks[1]; Store(app).dueSeen = System.currentTimeMillis() - 600_000; Store(app).saveItems(listOf(book.tasks[0], t.with("due", "${Due.minute(LocalDateTime.now().minusMinutes(2))}").copy(changed = 1)))
        Dues.ring(app); assertEquals(1, nm.activeNotifications.size); assertEquals(listOf("done", "in 1 hour"), nm.activeNotifications[0].notification.actions.map { it.title }); Dues.ring(app); assertEquals("once", 1, nm.activeNotifications.size); book.tick(t.id); assertEquals("ticking takes it away", 0, nm.activeNotifications.size)
        book.add(false, "again", Due(soon, true)); assertTrue(set()); type("options"); tap("notes + backup"); tap("tasks due"); assertFalse(Store(app).dueAlerts); assertFalse("switched off", set())
    }
}
