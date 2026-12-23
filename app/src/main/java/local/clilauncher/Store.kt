package local.clilauncher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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
    /** id to "milliseconds|what" */
    var reminders get() = map("reminders"); set(v) = save("reminders", v)
    /** When the timer ends, in wall clock milliseconds. 0 is off. */
    var timerEnd get() = p.getLong("timerEnd", 0); set(v) = p.edit().putLong("timerEnd", v).apply()
}
