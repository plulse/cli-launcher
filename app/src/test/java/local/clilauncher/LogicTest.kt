package local.clilauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun sums() {
        assertEquals("800", Calc.eval("2400/3"))
        assertEquals("-20", Calc.eval("(2+3)*-4"))
        assertEquals("0.3", Calc.eval("0.1 + 0.2"))
        assertEquals("14", Calc.eval("2+3*4"))
        assertEquals("1000000000", Calc.eval("100000*10000"))
        assertEquals("3", Calc.eval("10-5-2"))
        for (bad in listOf("2+", "1/0", "(2", "2 3", "1.2.3", ")(1")) assertNull(bad, Calc.eval(bad))
    }

    @Test fun commands() {
        assertEquals(Cmd.Timer(10.0), Cmd.parse("timer 10"))
        assertEquals(Cmd.TimerOff, Cmd.parse("Timer OFF"))
        assertTrue(Cmd.parse("timer 0") is Cmd.Usage)
        assertTrue(Cmd.parse("timer abc") is Cmd.Usage)
        assertEquals(Cmd.Note("check welds"), Cmd.parse(" note check welds "))
        assertEquals(Cmd.NoteDelete(2), Cmd.parse("note del 2"))
        assertEquals(Cmd.Alias("welding", "my app"), Cmd.parse("alias welding = my app"))
        assertTrue(Cmd.parse("alias welding") is Cmd.Usage)
        assertEquals(Cmd.Move("google maps", "travel"), Cmd.parse("move google maps travel/"))
        assertEquals(Cmd.Open("calculator"), Cmd.parse("calculator"))
        assertEquals(Cmd.Open("outlook new"), Cmd.parse("outlook new"))
        assertEquals(Cmd.Sum("800"), Cmd.parse("2400/3"))
        assertEquals(Cmd.Sum(null), Cmd.parse("2+"))
        assertEquals(Cmd.Background("colour"), Cmd.parse("background color"))
        assertEquals(Cmd.Favourite("my files", false), Cmd.parse("unfav my files"))
        assertEquals(Cmd.Media("next"), Cmd.parse("next"))
        assertEquals(Cmd.Transparency(60, false), Cmd.parse("transparency 60%")); assertEquals(Cmd.Transparency(30, true), Cmd.parse("transparency sidebars 30")); assertTrue(Cmd.parse("transparency boxes 30") is Cmd.Usage); assertTrue(Cmd.parse("transparency 101") is Cmd.Usage)
        assertEquals(Cmd.NewTask("order plate"), Cmd.parse("task order plate"))
        assertEquals(Cmd.Open("play store"), Cmd.parse("play store"))
    }

    @Test fun units() {
        assertEquals("1 in", Units.convert("25.4mm in"))
        assertEquals("1 in", Units.convert("25.4 mm to in"))
        assertEquals("176.37 lb", Units.convert("80kg lb"))
        assertEquals("212 f", Units.convert("100c f")); assertEquals("-40 c", Units.convert("-40 f c"))
        assertEquals("73.756 ftlb", Units.convert("100 nm ftlb"))
        assertEquals("0.03937 in", Units.convert("1mm in"))
        assertEquals("1000000 mm", Units.convert("1km mm"))
        assertEquals("kg and mm don't measure the same thing", Units.convert("5kg mm"))
        assertNull(Units.convert("2 factory")); assertNull(Units.convert("2400/3")); assertNull(Units.convert("3 my files"))
        assertEquals(Cmd.Say("1 in"), Cmd.parse("25.4mm in"))
    }

    @Test fun plates() {
        assertEquals("135.65 kg (steel, 7850 kg/m3)", Plate.weigh("2400x1200x6"))
        assertEquals("46.656 kg each, 186.62 kg for 4 (alu, 2700 kg/m3)", Plate.weigh("2400 x 1200 x 6 alu x4"))
        assertNull(Plate.weigh("2400x1200")); assertNull(Plate.weigh("2400x1200x6 cheese")); assertNull(Plate.weigh("1x1x1 0"))
    }

    @Test fun times() {
        val now = java.time.LocalDateTime.of(2026, 12, 23, 14, 0)
        fun t(s: String) = When.read(s, now)?.let { it.first.toString() + "|" + it.second }
        assertEquals("2026-12-23T15:00|call supplier", t("3pm call supplier"))
        assertEquals("2026-12-24T09:00|x", t("9am x")); assertEquals("2026-12-24T09:00|x", t("tomorrow 9am x")); assertEquals("2026-12-24T15:00|x", t("tomorrow 3pm x"))
        assertEquals("2026-12-23T14:20|check oven", t("20m check oven")); assertEquals("2026-12-23T16:00|", t("in 2 hours"))
        assertEquals("2026-12-23T18:30|", t("18:30")); assertEquals("2026-12-24T00:15|", t("12:15 am")); assertEquals("2026-12-24T06:30|", t("6:30"))
        for (bad in listOf("6", "6 call", "25:00", "13pm", "6:75", "call bob", "0m x")) assertNull(bad, t(bad))
    }

    @Test fun search() {
        val spotify = Search.words("com.spotify.music")
        assertTrue(Search.rank("spotify", spotify, "music") < Search.NONE)
        assertTrue(Search.rank("spotify", spotify, "mu") == Search.NONE)
        assertTrue(Search.rank("camera", emptyList(), "cam") < Search.rank("webcam", emptyList(), "cam"))
        assertTrue(Search.rank("phone", listOf("call"), "ca") == Search.NONE)
        assertEquals(1, Search.rank("x", emptyList(), "welding", listOf("welding")))
    }

    @Test fun timerText() {
        assertEquals("off", Timer.text(0, 5))
        assertEquals("10:00", Timer.text(600_000, 0))
        assertEquals("1:00:00", Timer.text(3_600_000, 0))
        assertEquals("0:01", Timer.text(1000, 1))
        assertEquals("done", Timer.text(1000, 1000))
    }
}
