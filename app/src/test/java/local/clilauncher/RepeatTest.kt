package local.clilauncher

import android.app.NotificationManager
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalDateTime

class RepeatTest : Screen() {
    private val now = LocalDateTime.of(2026, 12, 25, 10, 0) // a Friday
    private val book get() = Notebook(Store(app))

    @Test fun everyAtTheEnd() {
        fun s(q: String) = Plan.split(q, now).let { "${it.text}|${it.due ?: ""}|${it.repeat ?: ""}" }
        mapOf("timesheet every fri 3pm" to "timesheet|2026-12-25T15:00|1 week", "timesheet every friday at 9am" to "timesheet|2027-01-01T09:00|1 week", "timesheet fri 3pm every week" to "timesheet|2026-12-25T15:00|1 week",
            "bins every other mon" to "bins|2026-12-28|2 week", "bins every 2 weeks tue 7am" to "bins|2026-12-29T07:00|2 week", "tablets every day 8am" to "tablets|2026-12-26T08:00|1 day", "sweep every day" to "sweep|2026-12-25|1 day",
            "prestart every weekday 6:30am" to "prestart|2026-12-28T06:30|weekday", "rent every month on the 1st" to "rent|2027-01-01|1 month 1", "bas every 3 months 28 jan" to "bas|2027-01-28|3 month 28", "invoice every 31st 5pm" to "invoice|2026-12-31T17:00|1 month 31",
            "rego every 4 mar" to "rego|2027-03-04|12 month 4", "rego due 4 mar every year" to "rego|2027-03-04|12 month 4", "Grease press due every 2 months" to "Grease press|2026-12-25|2 month 25",
            "order plate fri 2pm" to "order plate|2026-12-25T14:00|",
            "gym every mon wed fri 2pm" to "gym|2026-12-25T14:00|mon wed fri", "gym every Mon, Wed and Fri at 9am" to "gym|2026-12-28T09:00|mon wed fri", "bins every tuesday & thursday" to "bins|2026-12-29|tue thu", "toolbox every mon to thu 7am" to "toolbox|2026-12-28T07:00|mon tue wed thu",
            "prestart every mon-fri" to "prestart|2026-12-25|weekday", "x every sat to mon" to "x|2026-12-26|mon sat sun", "x every mon mon" to "x|2026-12-28|1 week", "x every fri mon" to "x|2026-12-25|mon fri", "x every mon to sun" to "x|2026-12-25|1 day").forEach { (q, a) -> assertEquals(a, s(q)) }
        listOf("check every weld", "every fri 3pm", "test every 3 beams", "bolt every 300", "read every 0 days", "look at every", "check every mon wed weld").forEach { assertEquals("$it||", s(it)) }
        assertEquals("every week, due today 15:00", Plan.split("a every fri 3pm", now).words(now)); listOf("wed mon", "mon mon", "mon", "mon  wed", "mon tue wed thu fri sat sun", "mon,wed").forEach { assertNull(it, Repeat.read(it)) }; assertEquals("every mon wed", Repeat.read("mon wed")!!.words); assertEquals("every 2 years", Repeat(24, "month", 1).words); assertNull(Plan.typed("every thing", now)); assertEquals("1 week", Plan.typed("fri 2pm every week", now)!!.repeat.toString())
    }

    @Test fun timesAWeek() {
        fun s(p: Plan?) = p?.let { "${it.text}|${it.due ?: ""}|${it.repeat?.words ?: ""}" }
        mapOf("gym, 5 times a week" to "gym|2026-12-27|5 times a week", "gym 5x a week" to "gym|2026-12-27|5 times a week", "gym 5x/week" to "gym|2026-12-27|5 times a week", "Gym with a target of 5 times in a week" to "Gym|2026-12-27|5 times a week", "gym five days per week" to "gym|2026-12-27|5 times a week",
            "gym 5 times every week" to "gym|2026-12-27|5 times a week", "call home twice a month" to "call home|2026-12-31|2 times a month", "sauna once a week" to "sauna|2026-12-27|once a week").forEach { (q, a) -> assertEquals(q, a, s(Plan.split(q, now))) }
        listOf("gym 8 times a week", "gym 0 times a week", "run 32 times a month", "pay 5 a week", "3 times a week", "gym 5 times", "look 5 times a day").forEach { assertEquals("$it||", s(Plan.split(it, now))) }
        assertEquals("|2026-12-27|3 times a week", s(Plan.typed("3 times a week", now))); assertEquals("a message from someone else isn't a target", "we train twice a week||", s(Plan.shared("we train twice a week", now)))
    }

    /** Turning one that repeats into a target and back, with a time for just the next one between. */
    @Test fun targetKeepsOnlyItsOwn() {
        val today = LocalDate.now(); book.add(false, listOf(Plan.split("gym every day", LocalDateTime.now()))); val id = book.tasks.single().id; book.tick(id)
        val p = Plan.typed("3 times a week", LocalDateTime.now())!!; book.plan(id, p.due, p.repeat); assertEquals("ticks stay", "1/3 this week", book.tasks.single().reached(today)); assertTrue(book.tasks.single().ticked(today))
        val at = Due(today.plusDays(1).atTime(6, 0), true); book.due(id, at); assertEquals(at, book.tasks.single().due(today)); assertEquals(3, book.tasks.single().repeat!!.target)
        book.plan(id, Due(today.atStartOfDay(), false), Repeat(1, "day")); assertTrue("target" !in book.tasks.single().extra); book.plan(id, null, null); assertEquals("""{"finished":["$today"]}""", book.tasks.single().extra)
    }

    @Test fun tickingMovesItOn() {
        val today = LocalDate.now(); assertTrue(type("task sweep #shop every day").endsWith("task added: sweep #shop, every day, due today")); type("tasks"); shot("repeat")
        tap("[ ] sweep #shop\n    every day, due today"); assertEquals(today.plusDays(1).toString(), book.tasks.single().due.toString()); assertTrue("not ticked", !book.tasks.single().done); assertTrue("${texts()}", "done, next tomorrow" in texts()); shot("repeat-done")
        val ticked = "[x] sweep #shop\n    every day, next tomorrow"; tap(ticked); assertEquals("a second tap unticks it", today.toString(), book.tasks.single().due.toString()); tap("[ ] sweep #shop\n    every day, due today"); assertTrue(ticked in texts()); assertTrue("it is not cleared away", "clear ticked" !in texts())
        tap("undo"); val t = book.tasks.single(); assertEquals(today.toString(), t.due.toString())
        target("[ ] sweep #shop\n    every day, due today").performLongClick(); settle(); tap("due"); val box = a.findViewById<EditText>(R.id.jot); assertEquals("move just this one, or none", box.hint); box.setText("tomorrow 9am"); tap("save")
        assertEquals(today.toString(), book.tasks.single().slot.toString()); assertEquals("1 day", book.tasks.single().repeat.toString()); book.due(t.id, Due(today.atStartOfDay(), false)); assertNull("moved back", book.tasks.single().slot)
        book.plan(t.id, null, null); assertEquals("", book.tasks.single().extra); book.tick(t.id); assertTrue(book.tasks.single().done)
    }

    @Test fun notificationButtons() {
        val nm = app.getSystemService(NotificationManager::class.java); val soon = LocalDateTime.now().minusMinutes(1).withSecond(0).withNano(0)
        fun ring() { Store(app).dueSeen = System.currentTimeMillis() - 600_000; Store(app).saveItems(book.items.map { it.copy(changed = 1) }); Dues.ring(app) }
        fun press(k: Int, text: String) { nm.activeNotifications.first { it.notification.extras.getString("android.title") == text }.notification.actions[k].actionIntent.let { Dues.press(app, shadowOf(it).savedIntent) } }
        fun t(s: String) = book.tasks.first { it.text == s }
        book.add(false, "once", Due(soon, true)); book.add(false, "daily", Due(soon, true), Repeat(1, "day")); ring(); assertEquals(2, nm.activeNotifications.size)
        press(1, "daily"); assertEquals(1, nm.activeNotifications.size); assertEquals("only this one moves", soon.toString(), t("daily").slot!!.at.toString()); assertTrue(t("daily").due!!.at.let { it.isAfter(soon.plusMinutes(59)) && it.isBefore(soon.plusMinutes(63)) })
        val old = shadowOf(nm.activeNotifications.single().notification.actions[0].actionIntent).savedIntent
        press(0, "once"); assertTrue(t("once").done); assertEquals(0, nm.activeNotifications.size); Dues.press(app, old); assertTrue("a second press does nothing", t("once").done)
        book.tick(t("daily").id); assertEquals("back to its own time", soon.toLocalTime(), t("daily").due!!.at.toLocalTime()); assertNull(t("daily").slot)
    }
}
