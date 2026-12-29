package local.clilauncher

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.util.UUID

/** One note or task. [made] keeps its place in the list, [changed] decides which copy wins, and [gone] remembers a deletion.
 * [extra] is whatever else the file says about it, as JSON. A newer app wrote that, so it is kept and handed back untouched. */
data class Item(val id: String, val note: Boolean, val text: String, val done: Boolean, val made: Long, val changed: Long, val gone: Boolean = false, val extra: String = "") {
    private val more by lazy { runCatching { JSONObject(extra) }.getOrDefault(JSONObject()) }
    /** When a task is due, as written in the file, or null. */
    val due: Due? get() = (more.opt("due") as? String)?.let { Due.read(it) }
    /** How often it comes round. It needs a day to count from. */
    val repeat: Repeat? get() = if (note || due == null) null else (more.opt("repeat") as? String)?.let { Repeat.read(it) }?.let { r -> goal(r) ?: r }
    /** The same with its target, if it has one that fits. Changing how it repeats in an app that doesn't know targets leaves one behind that doesn't. */
    private fun goal(r: Repeat): Repeat? {
        val t = Repeat.target(more.opt("target") as? Int ?: return null, r.unit); val end = slot ?: due!!
        return t?.takeIf { "$t" == "$r" && !end.timed && t.end(end.at.toLocalDate()) == end.at.toLocalDate() }
    }
    /** When a repeating one was meant to be, if just this one was moved. */
    val slot: Due? get() = (more.opt("slot") as? String)?.let { Due.read(it) }
    /** For a repeating one: the day it was last ticked, when it was due then, and its slot if it had one. */
    val last: List<Due>? get() = (more.opt("last") as? JSONArray)?.let { a -> (0 until a.length()).map { (a.opt(it) as? String)?.let(Due::read) ?: return null } }?.takeIf { it.size in 2..3 && !it[0].timed }
    /** A repeating one that was ticked today stays ticked until tomorrow, unless it has caught up only as far as today. */
    fun resting(today: LocalDate) = if (repeat.let { it != null && it.target > 0 }) today in days else repeat != null && last?.get(0)?.at?.toLocalDate() == today && due!!.at.toLocalDate() > today
    /** Also ticked for the rest of the week or month once its target is reached. */
    fun ticked(today: LocalDate) = done || resting(today) || progress(today)?.let { (n, of) -> n >= of } == true
    /** With a target: on how many days of this week or month it was ticked, and the target. */
    fun progress(today: LocalDate): Pair<Int, Int>? = repeat?.takeIf { it.target > 0 }?.let { r -> days.distinct().count { it <= today && it >= r.first(today) } to r.target }
    /** Such as 3/5 this week. */
    fun reached(today: LocalDate) = progress(today)?.let { (n, of) -> "$n/$of this ${repeat!!.unit}" }
    /** For a short list: its words, and how far it is with a target, or else how often it repeats. */
    fun short(today: LocalDate) = text + (progress(today)?.let { (n, of) -> " $n/$of" } ?: repeat?.let { ", ${it.words}" } ?: "")
    /** When it is due, as shown on [today]. With a target that is the first day that can't be skipped any more, or in the next week or month once it is reached or out of reach, unless this one was given a time of its own. */
    fun due(today: LocalDate): Due? {
        val (n, of) = progress(today) ?: return due; if (slot != null) return due
        val r = repeat!!; val from = if (today in days) today.plusDays(1) else today; val end = r.end(today)
        val day = end.minusDays(of - n - 1L).takeIf { n < of && it >= from } ?: r.end(end.plusDays(1)).minusDays(of - 1L)
        return Due(day.atStartOfDay(), false)
    }
    /** The days it was ticked, oldest first. */
    private val finished: List<LocalDate> get() = (more.opt("finished") as? JSONArray)?.let { a -> (0 until a.length()).map { i -> (a.opt(i) as? String)?.let(Due::read)?.takeIf { !it.timed }?.at?.toLocalDate() ?: return emptyList() } } ?: emptyList()
    /** The same, with what an app that doesn't write them down leaves to go by. */
    val days: List<LocalDate> get() = if (note) emptyList() else finished.let { l ->
        val known = listOfNotNull(if (repeat != null) last?.get(0)?.at?.toLocalDate() else null, if (done && l.isEmpty()) Instant.ofEpochMilli(changed).atZone(ZoneId.systemDefault()).toLocalDate() else null)
        (l + known.filter { it !in l }.distinct()).sorted()
    }
    fun finished(day: LocalDate) = with("finished", JSONArray((finished + day).takeLast(if (repeat.let { it != null && it.target > 0 }) MANY else MOST).map { it.toString() }))
    /** Takes back the latest, or only if it was on [day]. */
    fun unfinished(day: LocalDate? = null) = finished.let { l -> if (l.isEmpty() || day != null && l.last() != day) this else with("finished", if (l.size == 1) null else JSONArray(l.dropLast(1).map { it.toString() })) }
    /** Ticked for a [day] before today, which was forgotten then. The rules are in notes-format/, under Marking an earlier day. */
    fun did(day: LocalDate): Item {
        val r = repeat ?: return (if (done) unfinished() else this).copy(done = true).entered(day)
        fun Due.on() = at.toLocalDate()
        fun first(d: Due, s: Due?) = if (s != null && s.at < d.at) s.on() else d.on()
        val l = last; val due = due!!
        if (days.any { it > day }) {
            // It was ticked since. If that was late for this same time, that tick now counts for the next one, when that had come.
            if (r.target > 0 || l == null || l[0].on() <= day || first(l[1], l.getOrNull(2)) > day) return entered(day)
            val n = r.after(l[1], l.getOrNull(2), day); val o = if (n.on() <= l[0].on()) with("due", r.after(n, null, l[0].on()).toString()) else this
            return o.entered(day).with("last", JSONArray(listOf("${l[0]}", "$n")))
        }
        // Before it is due, it is only early if the time before that was done. Otherwise it was for that one.
        if (first(due, slot) > day && (r.target > 0 || r.around((slot ?: due).on(), day, day).first().let { from -> days.none { it >= from } })) return entered(day)
        return with("due", r.after(due, slot, day).toString()).with("slot", null).entered(day).with("last", JSONArray(listOfNotNull(day, due, slot).map { it.toString() }))
    }
    /** Not ticked on [day] after all. */
    fun undid(day: LocalDate): Item {
        val left = finished.filter { it != day }
        if (repeat == null) return copy(done = done && days.last() != day).with("finished", if (left.isEmpty()) null else JSONArray(left.map { "$it" }))
        val l = last?.takeIf { it[0].at.toLocalDate() == day }
        return (if (l == null) this else with("due", "${l[1]}").with("slot", l.getOrNull(2)?.toString()).with("last", null)).copy(done = done && finished.isNotEmpty()).with("finished", if (left.isEmpty()) null else JSONArray(left.map { "$it" }))
    }
    /** Writes [day] down among the others, which stay in order. */
    private fun entered(day: LocalDate) = finished.let { l -> val at = l.indexOfLast { it <= day } + 1; with("finished", JSONArray((l.take(at) + day + l.drop(at)).takeLast(if (repeat.let { it != null && it.target > 0 }) MANY else MOST).map { "$it" })) }
    /** Its words, also after it was cleared away as done. */
    val words get() = if (gone) more.opt("was") as? String else text
    /** Cleared away as done. Unlike one that was deleted, what it was and when it was done stay known. */
    fun cleared() = copy(text = "", done = false, gone = true, extra = "").with("was", text).with("finished", JSONArray(days.takeLast(MOST).map { it.toString() }))
    val pinned get() = more.opt("pinned") == true
    /** Where it is shown. Without one it goes by when it was made. */
    val place get() = when (val p = more.opt("place")) { is Int -> p.toLong(); is Long -> p; else -> made }
    /** With one detail changed, or taken away when [v] is null. The rest stays, whoever wrote it. */
    fun with(k: String, v: Any?): Item {
        val o = JSONObject(extra.ifEmpty { "{}" }); if (v == null) o.remove(k) else o.put(k, v)
        return copy(extra = if (o.length() == 0) "" else JSONObject().apply { o.keys().asSequence().sorted().forEach { put(it, o.get(it)) } }.toString())
    }

    companion object {
        const val MOST = 100
        /** With a target, 100 days can be as little as 14 weeks. */
        const val MANY = 400
    }
}

/** A day, or a day and a time, wherever the phone happens to be. */
data class Due(val at: LocalDateTime, val timed: Boolean) {
    override fun toString() = if (timed) at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")) else at.toLocalDate().toString()
    fun late(now: LocalDateTime) = if (timed) at.isBefore(now) else at.toLocalDate().isBefore(now.toLocalDate())
    fun words(now: LocalDateTime): String {
        val d = at.toLocalDate(); val today = now.toLocalDate()
        val day = when (d) { today -> "today"; today.plusDays(1) -> "tomorrow"; today.minusDays(1) -> "yesterday"
            else -> d.format(DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE d MMM" else "EEE d MMM yyyy")).lowercase() }
        return (if (late(now)) "overdue, " else "due ") + day + if (timed) at.format(DateTimeFormatter.ofPattern(" HH:mm")) else ""
    }

    companion object {
        /** On a whole minute, and never early. */
        fun minute(t: LocalDateTime) = Due(t.truncatedTo(ChronoUnit.MINUTES).let { if (it < t) it.plusMinutes(1) else it }, true)
        private val MINUTE = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withResolverStyle(ResolverStyle.STRICT)
        fun read(s: String): Due? = runCatching { if ('T' in s) Due(LocalDateTime.parse(s, MINUTE), true) else Due(LocalDate.parse(s).atStartOfDay(), false) }.getOrNull()

        /** Reads a day or time that is all of [s], such as "fri 2pm". */
        fun typed(s: String, now: LocalDateTime): Due? = Booking.read("$s x", now)?.takeIf { it.what == "x" }?.let { Due(it.start, it.end != null) }

        /** Splits "order plate fri 2pm" into the task and when it is due. Sizes such as 3/4 and 6.30 at the end stay in the task unless it says due. */
        fun split(s: String, now: LocalDateTime): Pair<String, Due?> {
            val w = s.trim().split(Regex("\\s+"))
            for (i in 1 until w.size) {
                val said = w[i].lowercase() == "due"; val end = w.drop(if (said) i + 1 else i).joinToString(" ")
                if (end.isEmpty() || !said && Regex("\\d+[/.]\\d+").matches(end)) continue
                typed(end, now)?.let { return w.take(i).joinToString(" ") to it }
            }
            return s to null
        }
    }
}

class NotOurs(why: String) : Exception(why)

/**
 * Notes and tasks, in a form that two devices can change separately and then join.
 * The plain lists that 1.6.0 reads are still written, and changes it made to them are picked up again.
 */
class Notebook(private val store: Store, private val now: () -> Long = System::currentTimeMillis) {
    val items: List<Item> get() {
        val l = parse(store.items)
        val joined = adopt(adopt(l, true, store.notes.map { Task(false, it) }), false, store.tasks)
        if (joined != l) store.saveItems(joined)
        return joined
    }
    val notes get() = live(items, true)
    val tasks get() = live(items, false)

    fun add(note: Boolean, text: String, due: Due? = null, repeat: Repeat? = null) = add(note, listOf(Plan(text, due, repeat)))
    /** Adds them all in one go, and gives back their ids. */
    fun add(note: Boolean, plans: List<Plan>): List<String> {
        val was = items; var l = was
        plans.forEach { l = l + fresh(l, note, Task(false, it.text)).timed(it.due, it.repeat, null) }
        save(l); return l.drop(was.size).map { it.id }
    }
    private fun Item.timed(due: Due?, repeat: Repeat?, slot: Due?) = with("due", due?.toString()).with("repeat", repeat?.toString()).with("target", repeat?.target?.takeIf { it > 0 }).with("slot", slot?.toString()).with("last", null)
    fun plan(id: String, due: Due?, repeat: Repeat?) = change(setOf(id)) { it.timed(due, repeat, null) }
    /** Moves when it is due. If it repeats, only this one moves. */
    fun due(id: String, d: Due) = change(setOf(id)) { i -> val r = i.repeat; val meant = i.slot ?: i.due; if (r == null) i.with("due", d.toString()) else i.timed(d, r, meant.takeIf { it != d }) }
    fun pin(id: String) = change(setOf(id)) { it.with("pinned", if (it.pinned) null else true) }
    /** Moves the item at [from] to [to] in [l], as it is shown. Only that item changes unless its new neighbours leave no number free, because a change here can beat an edit of the same item elsewhere. */
    fun move(l: List<Item>, from: Int, to: Int) {
        if (from == to || from !in l.indices || to !in l.indices) return
        val rest = l.toMutableList(); val i = rest.removeAt(from)
        val before = rest.getOrNull(to - 1)?.place; val after = rest.getOrNull(to)?.place
        val new = HashMap<String, Long>()
        if (before == null) new[i.id] = after!! - GAP else if (after == null) new[i.id] = before + GAP else if (after - before > 1) new[i.id] = before + (after - before) / 2
        else { var last = before + 1; new[i.id] = last; for (x in rest.drop(to)) { if (x.place > last) break; new[x.id] = ++last } }
        change(new.keys) { it.with("place", new.getValue(it.id)) }
    }
    fun edit(id: String, text: String) = change(setOf(id)) { it.copy(text = text, gone = false) }
    /** One that repeats isn't ticked but moves on to its next time. That is given back in words, or how far it is with its target. It stays one item, so two devices can't make two of the next. Ticking it again the same day puts it back. */
    fun tick(id: String, at: LocalDateTime = LocalDateTime.now()): String? {
        val today = at.toLocalDate(); var said: String? = null
        change(setOf(id)) { i -> val r = i.repeat; val was = i.last?.takeIf { it[0].at.toLocalDate() == today }
            if (i.done) i.copy(done = false).unfinished()
            else if (r == null) i.copy(done = true).finished(today)
            else if (i.resting(today)) (if (was == null) i.timed(Due(r.end(today).atStartOfDay(), false), r, null) else i.timed(was[1], r, was.getOrNull(2))).let { o -> generateSequence(o.unfinished(today)) { it.unfinished(today) }.first { r.target == 0 || it.unfinished(today) == it } }
            else { val next = r.next(i.due!!, i.slot, at); i.timed(next, r, null).finished(today).with("last", JSONArray(listOfNotNull(today, i.due, i.slot).map { it.toString() }))
                .also { said = it.reached(today) ?: ("next " + next.words(at).removePrefix("due ")) } } }
        return said
    }
    /** Ticks or unticks one for a [day] before today. */
    fun mark(id: String, day: LocalDate) = change(setOf(id)) { if (day in it.days) it.undid(day) else it.did(day) }
    /** The words and details go too: only the fact that it was deleted is kept. */
    fun delete(ids: Collection<String>) = change(ids.toSet()) { it.copy(text = "", done = false, gone = true, extra = "") }
    /** Takes ticked tasks off the list, but [done] still knows them. */
    fun clear(ids: Collection<String>) = change(ids.toSet()) { it.cleared() }
    /** What was ticked on each day from [from] to [to]. */
    fun done(from: LocalDate, to: LocalDate) = done(items, from, to)
    /** Puts back [old] copies as they were. */
    fun restore(old: List<Item>) { val by = old.associateBy { it.id }; change(by.keys) { by.getValue(it.id) } }

    /** Joins what another device saved, and gives back everything known. */
    fun join(theirs: List<Item>): List<Item> {
        val mine = items
        val all = merge(mine, theirs, now())
        if (all.toSet() != mine.toSet()) store.saveItems(all)
        return all
    }

    private fun change(ids: Set<String>, f: (Item) -> Item) = save(items.map { if (it.id in ids) f(it).copy(changed = maxOf(now(), it.changed + 1)) else it })
    private fun save(l: List<Item>) { store.saveItems(l); Sync.changed(store.context) }
    private fun fresh(l: List<Item>, note: Boolean, t: Task) = Item(UUID.randomUUID().toString(), note, t.text, t.done, maxOf(now(), (l.maxOfOrNull { it.made } ?: 0) + 1), now())

    /** Takes in a plain list that was changed without us: by 1.6.0 after an undo, or before 1.7.0 was installed. */
    private fun adopt(all: List<Item>, note: Boolean, plain: List<Task>): List<Item> {
        val left = live(all, note).toMutableList(); val place = left.toList()
        if (left.map { Task(it.done, it.text) } == plain) return all
        val extra = plain.toMutableList(); val new = LinkedHashMap<String, Item>()
        fun pair(same: (Item, Task) -> Boolean) = extra.toList().forEach { t ->
            left.firstOrNull { same(it, t) }?.let { i -> left -= i; extra.remove(t); if (i.text != t.text || i.done != t.done) new[i.id] = i.copy(text = t.text, done = t.done, changed = maxOf(now(), i.changed + 1)) }
        }
        pair { i, t -> i.text == t.text && i.done == t.done }; pair { i, t -> i.text == t.text }
        // Different words in the same place are an edit. Anything else was deleted or added.
        pair { i, t -> place.indexOf(i) == plain.indexOfFirst { it === t } }
        left.forEach { new[it.id] = it.copy(text = "", done = false, gone = true, extra = "", changed = maxOf(now(), it.changed + 1)) }
        var l = all.map { new[it.id] ?: it }
        extra.forEach { l = l + fresh(l, note, it) }
        return l
    }

    companion object {
        private const val GAP = 1000L
        private const val YEAR = 366L * 24 * 60 * 60 * 1000
        private val OURS = Regex("^\\s*\\{\\s*\"app\"\\s*:\\s*\"cli-notes\"")
        private val order = compareBy<Item>({ it.made }, { it.id })
        /** Pinned first, then by place. */
        private val shown = compareBy<Item>({ !it.pinned }, { it.place }, { it.id })
        private val TAG = Regex("(?<=^|\\s)#(?=[\\p{L}\\p{N}_-]*\\p{L})[\\p{L}\\p{N}_-]+")
        /** The tags in some words, such as #work. #6 is a size and not a tag. */
        fun tags(s: String) = TAG.findAll(s).map { it.value.lowercase() }.toSet()
        /** Whether every word of a search is somewhere in some text. A whole tag, such as #work, finds only itself. */
        fun matches(s: String, search: String): Boolean { val t = s.lowercase(); val own = tags(s); return search.lowercase().trim().split(Regex("\\s+")).all { w -> if (tags(w) == setOf(w)) w in own else w in t } }
        /** Later change wins. A tie has to come out the same on every device. */
        private val newer = compareBy<Item>({ it.changed }, { it.gone }, { it.done }, { it.text }, { it.extra })
        private val KNOWN = setOf("id", "kind", "text", "done", "made", "changed", "deleted")

        fun done(l: List<Item>, from: LocalDate, to: LocalDate): Map<LocalDate, List<String>> = l.flatMap { i -> i.words?.let { w -> i.days.distinct().filter { it in from..to }.map { it to w } } ?: emptyList() }.groupBy({ it.first }, { it.second }).toSortedMap()

        fun live(l: List<Item>, note: Boolean) = l.filter { it.note == note && !it.gone }.sortedWith(shown)

        fun merge(a: List<Item>, b: List<Item>, now: Long) = (a + b).groupBy { it.id }.map { (_, same) -> same.maxWith(newer) }
            .filter { !it.gone || it.changed > now - YEAR }.sortedWith(order)

        fun write(l: List<Item>): String = JSONObject().put("app", "cli-notes").put("version", 1).put("items", JSONArray(l.map {
            (if (it.extra.isEmpty()) JSONObject() else JSONObject(it.extra)).put("id", it.id).put("kind", if (it.note) "note" else "task").put("text", it.text).put("done", it.done).put("made", it.made).put("changed", it.changed).put("deleted", it.gone)
        })).toString()

        /** Nothing in the file, or half of one of ours, counts as empty: every device holds a full copy to fill it from again. */
        fun parse(s: String): List<Item> {
            if (s.isBlank()) return emptyList()
            if (!OURS.containsMatchIn(s)) throw NotOurs("that file is not a notes file")
            val o = try { JSONObject(s) } catch (e: Exception) { return emptyList() }
            if (o.optInt("version") != 1) throw NotOurs("that file is from a newer version")
            val a = o.optJSONArray("items") ?: return emptyList()
            return (0 until a.length()).map { a.getJSONObject(it) }.map { Item(it.getString("id"), it.getString("kind") == "note", it.getString("text"), it.getBoolean("done"), it.getLong("made"), it.getLong("changed"), it.getBoolean("deleted"), extra(it)) }
        }

        /** In a fixed order, so that two copies of the same thing are equal. */
        private fun extra(o: JSONObject) = o.keys().asSequence().filter { it !in KNOWN }.sorted().toList().let { l -> if (l.isEmpty()) "" else JSONObject().apply { l.forEach { put(it, o.get(it)) } }.toString() }
    }
}
