package local.clilauncher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Task(val done: Boolean, val text: String)
data class Widget(val id: Int, val height: Int)

/**
 * Everything the launcher remembers. Only ever add keys here: an older version has to be able
 * to read what a newer one saved, so that undoing an update keeps the user's settings.
 */
class Store(c: Context) {
    private val p = c.applicationContext.getSharedPreferences("cli", Context.MODE_PRIVATE)

    private fun list(k: String) = JSONArray(p.getString(k, "[]")).let { a -> List(a.length()) { a.getString(it) } }
    private fun save(k: String, v: Collection<String>) = p.edit().putString(k, JSONArray(v).toString()).apply()
    private fun map(k: String) = JSONObject(p.getString(k, "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
    private fun save(k: String, v: Map<String, String>) = p.edit().putString(k, JSONObject(v).toString()).apply()

    val firstRun get() = !p.contains("favourites")
    var favourites get() = list("favourites"); set(v) = save("favourites", v)
    var hidden get() = list("hidden").toSet(); set(v) = save("hidden", v)
    var notes get() = list("notes"); set(v) = save("notes", v)
    var closedFolders get() = list("closedFolders").toSet(); set(v) = save("closedFolders", v)
    /** word to app key */
    var aliases get() = map("aliases"); set(v) = save("aliases", v)
    /** app key to folder */
    var folders get() = map("folders"); set(v) = save("folders", v)
    /** 0 names, 1 colour icons, 2 green icons */
    var icons get() = p.getInt("icons", 0); set(v) = p.edit().putInt("icons", v).apply()
    var byFolder get() = p.getBoolean("byFolder", false); set(v) = p.edit().putBoolean("byFolder", v).apply()
    var background get() = p.getInt("background", 0); set(v) = p.edit().putInt("background", v).apply()
    var brightness get() = p.getInt("brightness", 50); set(v) = p.edit().putInt("brightness", v.coerceIn(10, 100)).apply()
    /** How see-through the boxes over a picture are, from 0 (solid black) to 100 (nothing behind the text). */
    var transparency get() = p.getInt("transparency", 50); set(v) = p.edit().putInt("transparency", v.coerceIn(0, 100)).apply()
    /** The same for the side panels, set on its own. */
    var sideTransparency get() = p.getInt("sideTransparency", 0); set(v) = p.edit().putInt("sideTransparency", v.coerceIn(0, 100)).apply()
    var tasks get() = list("tasks").map { Task(it[0] == 'x', it.substring(1)) }; set(v) = save("tasks", v.map { (if (it.done) "x" else "-") + it.text })
    /** Top to bottom, as "id|height in dp" */
    var widgets get() = list("widgets").map { Widget(it.substringBefore('|').toInt(), it.substringAfter('|').toInt()) }; set(v) = save("widgets", v.map { "${it.id}|${it.height}" })
    /** Widget id to its share of the panel's width in percent. Kept apart from [widgets] so that 1.3.0 can still read that. */
    var widgetWidths get() = map("widgetWidths"); set(v) = save("widgetWidths", v)
    /** The same for the front screen's full page, where close is always the fifth. */
    var frontButtons get() = list("frontButtons").takeIf { it.size == 4 } ?: listOf("prev", "play", "next", "timer 5"); set(v) = save("frontButtons", v)
    /** What the three middle buttons under the prompt do. 1.4.0 only had the first, under its own name, which is still kept up to date. */
    var buttons get() = list("buttons").takeIf { it.size == 3 } ?: listOf(p.getString("button", "today")!!, "timer", "torch")
        set(v) { save("buttons", v); p.edit().putString("button", v[0]).apply() }
    /** A widget part way through being added, or 0. */
    var pendingWidget get() = p.getInt("pendingWidget", 0); set(v) = p.edit().putInt("pendingWidget", v).apply()
    /** id to "milliseconds|what" */
    var reminders get() = map("reminders"); set(v) = save("reminders", v)
    /** When the timer ends, in wall clock milliseconds. 0 is off. */
    var timerEnd get() = p.getLong("timerEnd", 0); set(v) = p.edit().putLong("timerEnd", v).apply()
}
