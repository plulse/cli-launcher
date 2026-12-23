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
        assertEquals(Cmd.Open("play store"), Cmd.parse("play store"))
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
