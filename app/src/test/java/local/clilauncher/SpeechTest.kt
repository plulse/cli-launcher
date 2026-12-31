package local.clilauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
class SpeechTest {
    /** A Wednesday. */
    private val now = LocalDateTime.of(2026, 12, 23, 12, 0)
    private fun hear(s: String) = Speech.read(s, now)
    private fun task(s: String) = (hear(s) as? Heard.Task)?.plan?.let { p -> listOf(p.text, p.due?.toString(), p.repeat?.words) } ?: hear(s)
    private fun check(vararg l: Pair<String, Any?>, f: (String) -> Any?) = l.forEach { (s, want) -> assertEquals(s, want, f(s)) }

    @Test fun tasks() = check(
        "Task order plate." to listOf("order plate", null, null),
        "Add a task to order plate on Friday at 2 p.m." to listOf("order plate", "2026-12-25T14:00", null),
        "New task: ring the galvaniser tomorrow" to listOf("ring the galvaniser", "2026-12-24", null),
        "Remind me to check the weld in twenty minutes." to listOf("check the weld", "2026-12-23T12:20", null),
        "Remind me in half an hour to check the weld" to listOf("check the weld", "2026-12-23T12:30", null),
        "Remind me tomorrow at 9:30 am to ring Sam about the balustrade." to listOf("ring Sam about the balustrade", "2026-12-24T09:30", null),
        "Remind me at three pm to go home" to listOf("go home", "2026-12-23T15:00", null),
        "Please add milk to my list." to listOf("milk", null, null),
        "Remember to send the drawings by Monday" to listOf("send the drawings", "2026-12-28", null),
        "Add task pay the invoice at 5pm on Friday" to listOf("pay the invoice", "2026-12-25T17:00", null),
        "Add a task timesheet every Friday at 3 p.m." to listOf("timesheet", "2026-12-25T15:00", "every week"),
        "Task gym, five times a week" to listOf("gym", "2026-12-27", "5 times a week"),
        "Task meet at 5 Smith Street tomorrow" to listOf("meet at 5 Smith Street", "2026-12-24", null),
        "Task ring one of the suppliers in two weeks" to listOf("ring one of the suppliers", "2027-01-06", null),
        "Task cut two beams at 45 degrees" to listOf("cut two beams at 45 degrees", null, null),
        "Task drop the plate off at three o'clock" to listOf("drop the plate off at three o'clock", null, null),
        "タスク" to Heard.Unknown) { task(it) }

    @Test fun notes() = check("Note the gate is 2.4 m wide." to Heard.Note("the gate is 2.4 m wide"), "Take a note that paint arrived" to Heard.Note("paint arrived"), "Make a note: is it 5 or 6?" to Heard.Note("is it 5 or 6?"),
        "Write down 4711" to Heard.Note("4711"), "Remember that the key is with Sam" to Heard.Note("the key is with Sam")) { hear(it) }

    @Test fun timer() = check("Set a timer for ten minutes." to Heard.Timer(10.0), "Start a 5-minute timer" to Heard.Timer(5.0), "timer 25" to Heard.Timer(25.0), "Set a timer for an hour and a half" to Heard.Timer(90.0),
        "Set timer for 1 hour and 15 minutes" to Heard.Timer(75.0), "Half an hour timer" to Heard.Timer(30.0), "set a timer for 90 seconds" to Heard.Timer(1.5), "Cancel the timer." to Heard.Timer(0.0), "timer off" to Heard.Timer(0.0),
        "Set a timer for 900 hours" to Heard.Unknown, "Set a timer" to Heard.Unknown) { hear(it) }

    @Test fun torchAndMusic() = check("Turn on the torch." to Heard.Torch(true), "Turn the flashlight off" to Heard.Torch(false), "Torch" to Heard.Torch(null), "Play music" to Heard.Music("play"), "Pause." to Heard.Music("pause"), "Stop the music" to Heard.Music("pause"),
        "Next song" to Heard.Music("next"), "Skip" to Heard.Music("next"), "Previous track" to Heard.Music("prev")) { hear(it) }

    @Test fun answers() = check("What's 12 times 3.5?" to "12 * 3.5 = 42", "What is one hundred and twenty divided by eight" to "120 / 8 = 15", "1,200 plus 300" to "1200 + 300 = 1500", "What is 25.4 millimetres in inches?" to "1 in", "How many millimetres in 3 inches" to "76.2 mm",
        "Convert 100 kilometres per hour to miles per hour" to "62.137 mph", "20 degrees Celsius in Fahrenheit" to "68 f", "What is the weight of 2400 by 1200 by 6 mm steel" to Plate.weigh("2400x1200x6 steel"), "Weight 310 UB 40.4 6 metres" to Sections.weigh("310ub40.4 6m"),
        "Tap M12" to Bolts.tap("m12"), "What's the tapping drill for an M12?" to Bolts.tap("m12"), "What is 5" to Heard.Unknown) { hear(it).let { a -> (a as? Heard.Answer)?.text ?: a } }

    @Test fun callsAndTexts() {
        check("Call Sam." to Heard.Call("Sam", false), "Please ring Sam Sample on speaker" to Heard.Call("Sam Sample", true), "Give Sam a call" to Heard.Call("Sam", false), "Call 0491 570 006" to Heard.Call("0491 570 006", false),
            "Add a task to call Sam" to Heard.Task(Plan("call Sam", null, null)), "Text Sam I'm late." to Heard.Text("Sam I'm late."), "Send a text message to Sam saying are you there?" to Heard.Text("Sam saying are you there?"), "Send Sam a message I'm late" to Heard.Text("Sam, I'm late"),
            "Note text Sam" to Heard.Note("text Sam"), "Remind me to call Sam" to Heard.Task(Plan("call Sam", null, null)), "call" to Heard.Unknown, "text" to Heard.Unknown) { hear(it) }
        assertEquals(listOf("Sam I'm late now" to "", "Sam I'm late" to "now", "Sam I'm" to "late now", "Sam" to "I'm late now"), Speech.splits("Sam I'm late now"))
        assertEquals(listOf("Sam Sample" to "are you there?"), Speech.splits("Sam Sample saying are you there?")); assertEquals("Sam" to "the gate, it's shut", Speech.splits("Sam, the gate, it's shut").first()); assertEquals("Sam" to "I'm late, sorry", Speech.splits("Sam I'm late, sorry").last())
        assertEquals(listOf("0491 570 006" to "on my way"), Speech.splits("0491 570 006 on my way")); assertEquals("I'm late", Speech.splits("Sam that I'm late").last().second)
        assertEquals("0491570006", People.number("0491 570 006")); assertEquals(null, People.number("Sam")); assertEquals(null, People.number("12"))
        assertTrue(People.same("sam", "Sam Sample")); assertTrue(People.same("Zoë O'Neil", "O’Neil, Zoe")); assertTrue(!People.same("Sam will", "Sam Williams")); assertTrue(!People.same(".", "Sam"))
    }

    @Test fun ticking() {
        check("Tick off order plate." to Heard.Tick("order plate"), "Mark sweep the shop as done" to Heard.Tick("sweep the shop"), "I've finished the timesheet" to Heard.Tick("the timesheet"), "The bins are done" to Heard.Tick("The bins")) { hear(it) }
        val l = listOf("order 6mm plate", "sweep #shop", "order bolts", "ring Sam").mapIndexed { i, s -> Item("$i", false, s, false, i.toLong(), 0) }
        fun find(s: String) = Speech.find(s, l).map { it.text }
        assertEquals(listOf("order 6mm plate", "order bolts"), find("order plate")); assertEquals(listOf("sweep #shop"), find("sweep the shop")); assertEquals(emptyList<String>(), find("the")); assertEquals(emptyList<String>(), find("paint the gate now"))
    }

    /** Nothing that needs an unlocked phone, or can't be undone, is ever understood. */
    @Test fun nothingElse() { for (s in listOf("Delete all my notes", "note", "Kill Spotify", "Open the camera", "Turn wifi off", "Clear", "clear notifications", "options", "web steel prices", "uninstall Maps", "", "...", "note del 1".removePrefix("note "), "What is on tomorrow?", "鋼材を注文")) assertEquals(s, Heard.Unknown, hear(s))
        assertEquals("a note, not a command", Heard.Note("del 1"), hear("note del 1")); assertTrue(hear("x ".repeat(3000)) == Heard.Unknown) }

    @Test fun numbers() = check("twenty-five" to "25", "one hundred and twenty five" to "125", "two thousand four hundred" to "2400", "three point one four" to "3.14", "one two" to "1 2", "a hundred bolts" to "100 bolts", "someone" to "someone", "one point five metres" to "1.5 metres") { Speech.digits(it) }
}
