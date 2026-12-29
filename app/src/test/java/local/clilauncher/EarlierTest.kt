package local.clilauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Marking what was done on an earlier day and forgotten. The rules themselves are in SyncTest, from notes-format/. */
class EarlierTest : Screen() {
    private val book get() = Notebook(Store(app))
    private val today = LocalDate.now()
    private fun t(s: String) = book.tasks.first { it.text == s }
    private fun daily() { book.add(false, listOf(Plan("sweep", Due(today.minusDays(1).atStartOfDay(), false), Repeat(1, "day")))) }

    @Test fun whichDay() {
        val fri = LocalDate.of(2026, 12, 25); fun s(q: String) = Past.split(q, fri).let { "${it.first}|${it.second ?: ""}" }
        mapOf("gym yesterday" to "gym|2026-12-24", "gym on Wed" to "gym|2026-12-23", "gym last friday" to "gym|2026-12-18", "gym sat" to "gym|2026-12-19", "gym 3 days ago" to "gym|2026-12-22", "ring  Sample today" to "ring Sample|2026-12-25", "gym, thursday" to "gym|2026-12-24",
            "yesterday" to "|2026-12-24", "mon" to "|2026-12-21", "gym" to "gym|", "order monitor" to "order monitor|", "" to "|").forEach { (q, a) -> assertEquals(q, a, s(q)) }
        assertEquals(Cmd.Did(""), Cmd.parse("did")); assertEquals(Cmd.Did("gym fri"), Cmd.parse("did gym fri"))
    }

    @Test fun inTheList() {
        daily(); book.add(false, listOf(Plan.split("gym, 5 times a week", LocalDateTime.now()))); book.add(false, "order plate"); type("tasks"); shot("earlier-list")
        target("[ ] sweep\n    every day, overdue, yesterday").performLongClick(); settle(); tap("did"); shot("earlier-days")
        fun day(n: Long) = today.minusDays(n).format(DateTimeFormatter.ofPattern("EEE\nd")).lowercase()
        tap(day(1)); shot("earlier-marked"); assertTrue("${texts()}", "[ ] sweep\n    every day, due today" in texts()); assertEquals(listOf(today.minusDays(1)), t("sweep").days)
        tap(day(1)); assertTrue("a second tap takes it away", "[ ] sweep\n    every day, overdue, yesterday" in texts()); assertEquals(emptyList<LocalDate>(), t("sweep").days)
        tap("cancel"); assertFalse(day(1) in texts()); target("[ ] order plate").performLongClick(); settle(); tap("did"); tap(day(3)); assertTrue(t("order plate").done); assertEquals(listOf(today.minusDays(3)), t("order plate").days)
        tap(day(2)); assertTrue(t("order plate").done); assertEquals("moved to the other day", listOf(today.minusDays(2)), t("order plate").days)
    }

    @Test fun byCommand() {
        assertEquals("No tasks to mark.", type("did")); daily(); assertEquals("No task has swim.", type("did swim yesterday"))
        type("did sweep yesterday"); shot("did"); assertTrue("${texts()}", "sweep done yesterday" in texts()); assertEquals(today.toString(), t("sweep").due.toString()); assertEquals("sweep is already marked as done yesterday.", type("did sweep yesterday"))
        type("done yesterday"); assertTrue("[x] sweep" in texts())
        type("did sweep 2 days ago"); tap("undo"); assertEquals(listOf(today.minusDays(1)), t("sweep").days)
        type("did sweep"); shot("did-which-day"); assertTrue("${texts()}", "[x] yesterday" in texts()); tap("[x] yesterday"); assertTrue("[ ] yesterday" in texts()); assertEquals("overdue again", today.minusDays(1).toString(), t("sweep").due.toString())
        book.add(false, "sweep shed"); book.add(false, "order plate"); type("did"); shot("did-list"); tap("[ ] order plate"); assertTrue("[x] order plate" in texts()); assertEquals(listOf(today.minusDays(1)), t("order plate").days); tap("[ ] sweep, every day"); assertTrue("[x] sweep, every day" in texts())
        type("did she yesterday"); assertTrue(t("sweep shed").done); type("did swe today"); assertEquals("the one still open", listOf(today.minusDays(1), today), t("sweep").days)
        assertNull(t("order plate").due)
    }
}
