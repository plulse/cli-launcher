package local.clilauncher

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// The rules are in notes-format/, under Streaks and Weekly review. No Android in this file.

/** How many times in a row a repeating task was done. [marks] says for each day whether it was ticked (x), missed (-), still to do (o) or none of those (.). */
class Streak(val now: Int, val best: Int, val more: Boolean, private val goal: Goal? = null, val marks: (LocalDate) -> Char) {
    /** For a task with a target, whose streak counts weeks or months: how far this one is, whether it was ever ticked, and how often in the week of a day. */
    class Goal(val unit: String, val reached: String, val none: Boolean, val week: ((LocalDate) -> String)?)
    val none get() = goal?.none ?: (best == 0)
    val words get() = if (none) "not ticked yet" else if (goal != null && best == 0) "${goal.reached}, no full ${goal.unit} yet" else "$now${goal?.let { " ${it.unit}" + if (now == 1) "" else "s" } ?: ""}${if (more) " or more" else ""} in a row, best $best${goal?.let { ", ${it.reached}" } ?: ""}"

    /** Without the best. */
    val short get() = words.substringBefore(',')

    /** The last [weeks] weeks, Monday to Sunday, with a line for each. */
    fun grid(today: LocalDate, weeks: Int = 5): List<Pair<LocalDate, String>> {
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        return (weeks - 1 downTo 0).map { monday.minusWeeks(it.toLong()) }.map { m -> m to (0L..6L).joinToString(" ") { "${marks(m.plusDays(it))}" } + (goal?.week?.invoke(m) ?: "") }
    }

    companion object {
        /** Null if it doesn't repeat. */
        fun of(i: Item, today: LocalDate): Streak? {
            val r = i.repeat ?: return null; val days = i.days.distinct().filter { it <= today }
            if (r.target > 0) return goal(i, r, days, today)
            val on = r.around((i.slot ?: i.due)!!.at.toLocalDate(), days.firstOrNull() ?: today, today)
            val full = BooleanArray(on.size); fun at(d: LocalDate) = on.indexOfLast { it <= d }
            // A second tick before the next one is due counts for that one.
            // So does the first one since the task was made, if the day before it is older than the task.
            val made = Instant.ofEpochMilli(i.made).atZone(ZoneId.systemDefault()).toLocalDate(); val early = days.firstOrNull { it >= made }?.takeIf { on[at(it)] < made }
            for (d in days) at(d).let { k -> if (!full[k] && d != early) full[k] = true else full[k + 1] = true }
            val here = at(today); val first = full.indexOf(true).takeIf { it >= 0 } ?: on.size
            var end = if (full[here + 1]) here + 1 else if (full[here]) here else here - 1
            var now = 0; while (end >= 0 && full[end]) { now++; end-- }
            var best = 0; var run = 0; for (f in full) { run = if (f) run + 1 else 0; best = maxOf(best, run) }
            val missed = on.indices.filter { it in first until here && !full[it] }.map { on[it] }.toSet()
            return Streak(now, best, i.days.size >= Item.MOST && end < first) { d -> if (d in days) 'x' else if (d in missed) '-' else if (d == on[here] && !full[here] && i.due!!.at.toLocalDate() <= today) 'o' else '.' }
        }

        private fun goal(i: Item, r: Repeat, days: List<LocalDate>, today: LocalDate): Streak {
            val times = days.groupingBy { r.first(it) }.eachCount(); val here = r.first(today); val start = days.firstOrNull()?.let { r.first(it) } ?: here
            fun full(d: LocalDate) = (times[d] ?: 0) >= r.target
            val all = generateSequence(here) { r.first(it.minusDays(1)) }.takeWhile { it >= start }.toList()
            val run = all.drop(if (full(here)) 0 else 1).takeWhile { full(it) }
            var best = 0; var n = 0; for (d in all) { n = if (full(d)) n + 1 else 0; best = maxOf(best, n) }
            // The oldest days may be gone, so the first week or month can look emptier than it was.
            val cut = i.days.size == Item.MOST || i.days.size >= Item.MANY
            val week: (LocalDate) -> String = { d -> "  ${times[d] ?: 0}/${r.target}" }
            return Streak(run.size, best, cut && run.isNotEmpty() && run.last() <= r.end(start).plusDays(1), Goal(r.unit, i.reached(today)!!, days.isEmpty(), week.takeIf { r.unit == "week" })) { d -> if (d in days) 'x' else '.' }
        }
    }
}

/** What was finished in the last seven days, what is overdue, and what is due in the next seven, both counting today. */
class Week(items: List<Item>, now: LocalDateTime) {
    private val today = now.toLocalDate()
    /** Its words and how many times, in the order they were first done. */
    val done: List<Pair<String, Int>> = Notebook.done(items, today.minusDays(6), today).values.flatten().groupingBy { it }.eachCount().toList()
    private val open = Notebook.live(items, false).filter { !it.done && it.due != null }.sortedBy { it.due(today)!!.at }
    val overdue = open.filter { it.due(today)!!.late(now) }
    val next = open.filter { !it.due(today)!!.late(now) && ChronoUnit.DAYS.between(today, it.due(today)!!.at.toLocalDate()) < 7 }

    /** All of it as plain text. */
    fun text(now: LocalDateTime) = listOf(DONE to done.map { "[x] " + said(it) }, OVERDUE to overdue.map { "[ ] ${it.text}, ${whenDue(it, now)}" }, NEXT to next.map { "[ ] ${it.text}, ${whenDue(it, now)}" })
        .joinToString("\n\n") { (t, l) -> t + "\n" + l.ifEmpty { listOf("nothing") }.joinToString("\n") }

    companion object {
        const val DONE = "done in the last 7 days"
        const val OVERDUE = "overdue"
        const val NEXT = "due in the next 7 days"
        fun said(d: Pair<String, Int>) = d.first + if (d.second > 1) ", ${d.second} times" else ""
        fun whenDue(i: Item, now: LocalDateTime) = i.reached(now.toLocalDate()) ?: ((i.repeat?.let { "${it.words}, " } ?: "") + i.due!!.words(now).removePrefix("overdue, ").removePrefix("due "))
    }
}
