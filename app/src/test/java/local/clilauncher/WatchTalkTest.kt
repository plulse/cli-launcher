package local.clilauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class WatchTalkTest {
    private val now = LocalDateTime.of(2026, 12, 23, 12, 0)
    private var n = 0L
    private fun task(text: String, due: String? = null, repeat: String? = null) = Item("id${++n}", false, text, false, n, n).with("due", due).with("repeat", repeat)
    private fun said(l: List<Item>, c: List<String> = emptyList()) = WatchTalk.lines(l, c, now).lines().dropLast(1).also { assertEquals("it can be spoken to", "S", it[0]) }.drop(1).map { it.split('\t') }

    @Test fun whatIsShown() {
        val today = now.toLocalDate()
        val l = listOf(task("later", "2026-12-24"), task("some day"), task("today"  , "2026-12-23"), task("order\tplate\n now", "2026-12-23T14:00"), task("paint", "2026-12-22T09:00"), task("old", "2026-11-02"),
            task("missed", "2026-12-23T08:00"), task("swept", "2026-12-23").copy(done = true).finished(today), task("last week").copy(done = true).finished(today.minusDays(7)), Item("n", true, "a note", false, 99, 99))
        val s = said(l, listOf("torch", "timer 10"))
        assertEquals(listOf("C", "torch"), s[0]); assertEquals(listOf("C", "timer 10"), s[1]); assertEquals(listOf("M", "2"), s.last())
        assertEquals(listOf(listOf("l", "mon 2 nov", "old"), listOf("l", "yesterday", "paint"), listOf("", "", "today"), listOf("l", "08:00", "missed"), listOf("", "14:00", "order plate now"), listOf("d", "", "swept")), s.drop(2).dropLast(1).map { it.drop(2) })
        assertTrue(s.drop(2).dropLast(1).all { it[0] == "T" && Regex("[0-9a-f]{16}").matches(it[1]) })
        assertEquals("S\n", WatchTalk.lines(emptyList(), emptyList(), now))
    }

    @Test fun itFitsTheWatch() {
        val l = (1..60).map { task("鉄骨の重さを確かめる".repeat(20), "2026-12-23") }; val s = WatchTalk.lines(l, listOf("torch"), now)
        assertTrue("${WatchTalk.bytes(s)}", WatchTalk.bytes(s) in 3000..4000); val shown = s.lines().count { it.startsWith("T\t") }
        assertEquals("M\t${60 - shown}", s.lines().dropLast(1).last()); assertTrue(s.lines().filter { it.startsWith("T") }.all { WatchTalk.bytes(it.split('\t')[4]) <= 120 })
        assertEquals("M\t30", WatchTalk.lines((1..60).map { task("a", "2026-12-23") }, emptyList(), now).lines().dropLast(1).last())
        assertEquals("ab...", WatchTalk.fit("ab😀cd efgh", 8)); assertEquals("ab😀...", WatchTalk.fit("ab😀cd efgh", 9)); assertEquals("12345678", WatchTalk.fit("12345678", 8))
    }

    @Test fun anIdBelongsToOneTime() {
        val t = task("bins", "2026-12-23", "1 week"); assertEquals(WatchTalk.id(t), WatchTalk.id(t.copy(text = "the bins"))); assertNotEquals(WatchTalk.id(t), WatchTalk.id(t.with("due", "2026-12-30")))
    }

    @Test fun timeline() {
        val l = listOf(task("a", "2026-12-23T14:00"), task("day", "2026-12-23"), task("past", "2026-12-20T14:00"), task("far", "2028-01-01T10:00"), task("ticked", "2026-12-23T15:00").copy(done = true))
        assertEquals(mapOf(l[0].id to "1798000000000|a".replace("1798000000000", "${java.time.Instant.parse("2026-12-23T04:00:00Z").toEpochMilli()}")), WatchTalk.pins(l, now, ZoneId.of("Australia/Brisbane")))
    }

    @Test fun commands() {
        assertEquals(Cmd.Watch(2, "timer 10"), Cmd.parse("watch 2 Timer 10")); assertTrue(Cmd.parse("watch 7 torch") is Cmd.Usage); assertTrue(Cmd.parse("watch 1") is Cmd.Usage)
        assertEquals("still finds apps", Cmd.Open("watch"), Cmd.parse("watch")); assertEquals(Cmd.Open("watch later"), Cmd.parse("watch later"))
        assertEquals(Cmd.Dict("食べる 飲む"), Cmd.parse("dict 食べる 飲む")); assertEquals(Cmd.Open("dict"), Cmd.parse("dict")); assertEquals(Cmd.Options("watch"), Cmd.parse("options pebble"))
    }
}
