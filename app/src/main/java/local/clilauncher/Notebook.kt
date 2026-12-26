package local.clilauncher

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One note or task. [made] keeps its place in the list, [changed] decides which copy wins, and [gone] remembers a deletion.
 * [extra] is whatever else the file says about it, as JSON. A newer app wrote that, so it is kept and handed back untouched. */
data class Item(val id: String, val note: Boolean, val text: String, val done: Boolean, val made: Long, val changed: Long, val gone: Boolean = false, val extra: String = "")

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

    fun add(note: Boolean, text: String) { val l = items; save(l + fresh(l, note, Task(false, text))) }
    fun edit(id: String, text: String) = change(setOf(id)) { it.copy(text = text, gone = false) }
    fun tick(id: String) = change(setOf(id)) { it.copy(done = !it.done) }
    /** The words and details go too: only the fact that it was deleted is kept. */
    fun delete(ids: Collection<String>) = change(ids.toSet()) { it.copy(text = "", done = false, gone = true, extra = "") }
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
        private const val YEAR = 366L * 24 * 60 * 60 * 1000
        private val OURS = Regex("^\\s*\\{\\s*\"app\"\\s*:\\s*\"cli-notes\"")
        private val order = compareBy<Item>({ it.made }, { it.id })
        /** Later change wins. A tie has to come out the same on every device. */
        private val newer = compareBy<Item>({ it.changed }, { it.gone }, { it.done }, { it.text }, { it.extra })
        private val KNOWN = setOf("id", "kind", "text", "done", "made", "changed", "deleted")

        fun live(l: List<Item>, note: Boolean) = l.filter { it.note == note && !it.gone }.sortedWith(order)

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
