package local.clilauncher

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

// The rules are in notes-format/, under Streaks and Weekly review. No Android in this file.

/** How many times in a row a repeating task was done. [marks] says for each day whether it was ticked (x), missed (-), still to do (o) or none of those (.). */
class Streak(val now: Int, val best: Int, val more: Boolean, val marks: (LocalDate) -> Char) {
    val words get() = if (best == 0) "not ticked yet" else "$now${if (more) " or more" else ""} in a row, best $best"

    /** The last [weeks] weeks, Monday to Sunday, with a line for each. */
    fun grid(today: LocalDate, weeks: Int = 5): List<Pair<LocalDate, String>> {
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        return (weeks - 1 downTo 0).map { monday.minusWeeks(it.toLong()) }.map { m -> m to (0L..6L).joinToString(" ") { "${marks(m.plusDays(it))}" } }
    }

    companion object {
        /** Null if it doesn't repeat. */
        fun of(i: Item, today: LocalDate): Streak? {
            val r = i.repeat ?: return null; val days = i.days.distinct().filter { it <= today }
            val on = r.around((i.slot ?: i.due)!!.at.toLocalDate(), days.firstOrNull() ?: today, today)
            val full = BooleanArray(on.size); fun at(d: LocalDate) = on.indexOfLast { it <= d }
            // A second tick before the next one is due counts for that one.
            for (d in days) at(d).let { k -> if (!full[k]) full[k] = true else full[k + 1] = true }
            val here = at(today); val first = days.firstOrNull()?.let { at(it) } ?: on.size
            var end = if (full[here + 1]) here + 1 else if (full[here]) here else here - 1
            var now = 0; while (end >= 0 && full[end]) { now++; end-- }
            var best = 0; var run = 0; for (f in full) { run = if (f) run + 1 else 0; best = maxOf(best, run) }
            val missed = on.indices.filter { it in first until here && !full[it] }.map { on[it] }.toSet()
            return Streak(now, best, i.days.size >= Item.MOST && end < first) { d -> if (d in days) 'x' else if (d in missed) '-' else if (d == on[here] && !full[here] && i.due!!.at.toLocalDate() <= today) 'o' else '.' }
        }
    }
}

/** What was finished in the last seven days, what is overdue, and what is due in the next seven, both counting today. */
class Week(items: List<Item>, now: LocalDateTime) {
    private val today = now.toLocalDate()
    /** Its words and how many times, in the order they were first done. */
    val done: List<Pair<String, Int>> = Notebook.done(items, today.minusDays(6), today).values.flatten().groupingBy { it }.eachCount().toList()
    private val open = Notebook.live(items, false).filter { !it.done && it.due != null }.sortedBy { it.due!!.at }
    val overdue = open.filter { it.due!!.late(now) }
    val next = open.filter { !it.due!!.late(now) && ChronoUnit.DAYS.between(today, it.due!!.at.toLocalDate()) < 7 }

    /** All of it as plain text. */
    fun text(now: LocalDateTime) = listOf(DONE to done.map { "[x] " + said(it) }, OVERDUE to overdue.map { "[ ] ${it.text}, ${whenDue(it, now)}" }, NEXT to next.map { "[ ] ${it.text}, ${whenDue(it, now)}" })
        .joinToString("\n\n") { (t, l) -> t + "\n" + l.ifEmpty { listOf("nothing") }.joinToString("\n") }

    companion object {
        const val DONE = "done in the last 7 days"
        const val OVERDUE = "overdue"
        const val NEXT = "due in the next 7 days"
        fun said(d: Pair<String, Int>) = d.first + if (d.second > 1) ", ${d.second} times" else ""
        fun whenDue(i: Item, now: LocalDateTime) = i.due!!.words(now).removePrefix("overdue, ").removePrefix("due ")
    }
}
