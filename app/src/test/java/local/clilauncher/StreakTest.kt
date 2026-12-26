package local.clilauncher

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

class StreakTest : Screen() {
    private fun all(name: String) = JSONArray(File("../notes-format/$name.json").readText()).let { a -> List(a.length()) { a.getJSONObject(it) } }
    private fun strings(a: JSONArray) = List(a.length()) { a.getString(it) }

    @Test fun sharedStreaks() = all("streaks").forEach { c ->
        val name = c.getString("name"); val today = LocalDate.parse(c.getString("today")); val s = Streak.of(Item("a", false, "a", false, 1, 1, false, c.getJSONObject("task").toString()), today)!!
        assertEquals(name, c.getString("words"), s.words); assertEquals(name, strings(c.getJSONArray("weeks")), s.grid(today).map { it.second })
    }

    @Test fun sharedWeeks() = all("week").forEach { c ->
        val now = LocalDateTime.parse(c.getString("now")); val w = Week(Notebook.parse("""{"app":"cli-notes","version":1,"items":${c.getJSONArray("items")}}"""), now); val name = c.getString("name")
        assertEquals(name, strings(c.getJSONArray("done")), w.done.map { Week.said(it) }); assertEquals(name, strings(c.getJSONArray("overdue")), w.overdue.map { it.text }); assertEquals(name, strings(c.getJSONArray("next")), w.next.map { it.text })
    }

    @Test fun farAwayDates() {
        val today = LocalDate.of(2027, 2, 5); fun of(due: String, repeat: String) = Streak.of(Item("a", false, "a", false, 1, 1, false, """{"due":"$due","repeat":"$repeat","finished":["2027-02-05"]}"""), today)
        listOf("2027-02-05", "2027-06-01", "2020-01-01").forEach { d -> listOf("1 day", "999 week", "weekday", "mon wed", "1 month 31", "999 month 1").forEach { assertEquals("$d $it", 1, of(d, it)!!.now) } }
        assertNull(Streak.of(Item("a", false, "a", false, 1, 1), today))
    }

    /** Ticked every day but one, up to yesterday. */
    private fun gym(book: Notebook) {
        val today = LocalDate.now(); val id = book.add(false, listOf(Plan("gym", Due(today.minusDays(9).atStartOfDay(), false), Repeat(1, "day")))).single()
        for (n in 9L downTo 1L) if (n != 5L) book.tick(id, today.minusDays(n).atTime(9, 0))
    }

    @Test fun streakOnScreen() {
        assertTrue(type("streak").startsWith("No task repeats yet")); val book = Notebook(Store(app)); gym(book); book.add(false, "order plate")
        val s = type("streak gym"); shot("streak"); assertTrue(s, s.startsWith("gym, every day\n4 in a row, best 4\n")); assertTrue(s, "x done, - missed" in s)
        assertEquals("order plate doesn't repeat, so it has no streak.", type("streak plate")); assertEquals("No repeating task has swim.", type("streak swim"))
        book.add(false, listOf(Plan("gym bag wash", Due(LocalDate.now().plusDays(2).atStartOfDay(), false), Repeat(1, "week"))))
        type("streak"); shot("streaks"); assertTrue("${texts()}", texts().containsAll(listOf("gym", "4 in a row", "gym bag wash", "not ticked yet"))); tap("gym bag wash"); assertEquals("gym bag wash, every week\nnot ticked yet", a.answer)
        assertTrue("the whole name wins", type("streak Gym").startsWith("gym, every day"))
    }

    @Test fun weekOnScreen() {
        assertEquals(listOf("nothing", "nothing", "nothing"), type("week").lines().filter { it == "nothing" }); val book = Notebook(Store(app)); gym(book); val today = LocalDate.now()
        book.add(false, "rego", Due(today.minusDays(3).atStartOfDay(), false)); book.add(false, "toolbox talk", Due(today.plusDays(2).atTime(7, 0), true)); book.add(false, "far off", Due(today.plusDays(7).atStartOfDay(), false)); book.tick(book.add(false, listOf(Plan("order plate", null, null))).single())
        type("week"); shot("week"); val t = texts(); assertTrue("$t", t.containsAll(listOf("done in the last 7 days", "[x] gym, 5 times", "[x] order plate", "overdue", "[ ] rego", "due in the next 7 days", "[ ] gym", "yesterday", "[ ] toolbox talk"))); assertFalse("[ ] far off" in t)
        tap("copy"); val c = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString(); assertTrue(c, c.startsWith("done in the last 7 days\n[x] gym, 5 times\n[x] order plate\n\noverdue\n[ ] rego, "))
        type("week"); tap("[ ] rego"); assertEquals("notes", a.sideOpen)
    }
}
