package local.clilauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class BookingTest {
    /** A Friday morning. */
    private val now = LocalDateTime.of(2026, 12, 25, 10, 0)
    private fun read(q: String) = Booking.read(q, now)?.let { "${it.start} ${it.end} ${it.what}" }

    @Test fun appointments() {
        for ((q, want) in listOf(
            "fri 2pm site meeting" to "2026-12-25T14:00 2026-12-25T15:00 site meeting",
            "Friday 9am early" to "2027-01-01T09:00 2027-01-01T10:00 early",
            "mon 9:30 crane" to "2026-12-28T09:30 2026-12-28T10:30 crane",
            "tomorrow 9am-11am audit" to "2026-12-26T09:00 2026-12-26T11:00 audit",
            "12 jan 2-4pm review" to "2027-01-12T14:00 2027-01-12T16:00 review",
            "on 3rd March 2027 at 8am to 10:30am pour" to "2027-03-03T08:00 2027-03-03T10:30 pour",
            "jan 5 11-1pm lunch" to "2027-01-05T11:00 2027-01-05T13:00 lunch",
            "tue 10pm-2am shutdown" to "2026-12-29T22:00 2026-12-30T02:00 shutdown",
            "4/2 7am delivery" to "2027-02-04T07:00 2027-02-04T08:00 delivery",
            "31/12/26 5pm drinks" to "2026-12-31T17:00 2026-12-31T18:00 drinks",
            "3pm call Sample" to "2026-12-25T15:00 2026-12-25T16:00 call Sample",
            "9am call Sample" to "2026-12-26T09:00 2026-12-26T10:00 call Sample",
            "tomorrow stocktake" to "2026-12-26T00:00 null stocktake",
            "12 jan 2400 plate delivery" to "2027-01-12T00:00 null 2400 plate delivery",
            "mon 3 beams to site" to "2026-12-28T00:00 null 3 beams to site",
            "29 feb leap" to "2028-02-29T00:00 null leap",
        )) assertEquals(q, want, read(q))
        for (bad in listOf("site meeting", "fri", "fri 2pm", "31 feb 2pm x", "13/13 x", "fri 25:00 x", "fri 13pm x", "")) assertNull("$bad: ${read(bad)}", read(bad))
    }

    @Test fun routineWords() {
        assertEquals(Cmd.NewRoutine("work", listOf("bluetooth on", "outlook", "today")), Cmd.parse("routine Work = bluetooth on, outlook,, today"))
        assertEquals(Cmd.NewRoutine("shop", listOf("note milk, eggs", "maps")), Cmd.parse("routine shop=note milk, eggs; maps"))
        assertEquals(Cmd.DeleteRoutine("work"), Cmd.parse("routine del work")); assertEquals(Cmd.ShowRoutine("work"), Cmd.parse("routine work")); assertEquals(Cmd.Routines, Cmd.parse("routines"))
        for (bad in listOf("routine", "routine = today", "routine two words = today", "routine work =", "routine two words", "routine del = today")) assertTrue(bad, Cmd.parse(bad) is Cmd.Usage)
        assertEquals(Cmd.Open("outlook"), Cmd.parse("open outlook"))
    }
}
