package local.clilauncher

import android.appwidget.AppWidgetManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The launcher's settings as one file. Notes, tasks and reminders are left out, because they change all the time and an old copy
 * would bring back what was deleted. So are the notes file and pictures, which this phone may no longer be allowed to open.
 */
object Backup {
    const val BIGGEST = 1_000_000
    private val lists = listOf("favourites", "hidden", "closedFolders", "frontButtons", "buttons", "tiles", "pages", "quiet", "watchCommands")
    private val maps = listOf("aliases", "folders", "routines", "lists")
    private val numbers = mapOf("icons" to 0..2, "background" to 0..2, "brightness" to 10..100, "transparency" to 0..100, "sideTransparency" to 0..100, "checkAt" to -1..1439)
    private val switches = listOf("byFolder", "gear", "deckSounds", "deckImages", "dueAlerts", "taskColours")

    /** A file that has been read and found sound. Nothing is changed until it is [put] in place. */
    class Read(val saved: Long, val from: String, val settings: JSONObject, val widgets: List<JSONObject>)

    fun write(c: Context, s: Store, now: Long): String {
        val o = JSONObject()
        for (k in lists) s.raw.getString(k, null)?.let { o.put(k, JSONArray(it)) }
        for (k in maps) s.raw.getString(k, null)?.let { o.put(k, JSONObject(it)) }
        for (k in numbers.keys) if (s.raw.contains(k)) o.put(k, s.raw.getInt(k, 0))
        for (k in switches) if (s.raw.contains(k)) o.put(k, s.raw.getBoolean(k, true))
        o.put("deck", s.deck)
        val m = AppWidgetManager.getInstance(c)
        val w = JSONArray(s.widgets.map { w -> val id = "${w.id}"; val info = m.getAppWidgetInfo(w.id)
            JSONObject().put("id", w.id).put("height", w.height).put("kind", info?.provider?.flattenToString().orEmpty()).put("name", info?.loadLabel(c.packageManager).orEmpty())
                .put("width", s.widgetWidths[id].orEmpty()).put("colour", id in s.colourWidgets).put("swap", s.invertWidgets[id].orEmpty()) })
        return JSONObject().put("kind", "cli-launcher settings").put("format", 1).put("saved", now).put("version", BuildConfig.VERSION_NAME).put("settings", o).put("widgets", w).toString(2)
    }

    /** The settings in a file, or null if any part of it is not what it should be. */
    fun read(text: String): Read? = try {
        val all = JSONObject(text); require(all.getString("kind") == "cli-launcher settings" && all.getInt("format") == 1)
        val o = all.getJSONObject("settings"); val good = JSONObject()
        for (k in lists) if (o.has(k)) good.put(k, o.getJSONArray(k).also { a -> for (i in 0 until a.length()) require(a.get(i) is String) })
        for (k in maps) if (o.has(k)) good.put(k, o.getJSONObject(k).also { m -> for (n in m.keys()) require(m.get(n) is String) })
        for ((k, r) in numbers) if (o.has(k)) good.put(k, o.getInt(k).also { require(it in r) })
        for (k in switches) if (o.has(k)) good.put(k, o.getBoolean(k))
        if (o.has("deck")) good.put("deck", o.getLong("deck"))
        val w = all.getJSONArray("widgets").let { a -> List(a.length()) { a.getJSONObject(it) } }
        w.forEach { require(it.getInt("id") > 0 && it.getInt("height") in 20..3000 && (it.getString("width").isEmpty() || it.getString("width").toInt() in 1..100)); it.getString("kind"); it.getString("name"); it.getBoolean("colour"); it.getString("swap") }
        Read(all.getLong("saved"), all.getString("version"), good, w)
    } catch (e: Exception) { null }

    /**
     * Replaces the settings, and gives back the names of widgets that could not return. Android forgets widgets when the launcher is
     * removed, and only the user can add them again. Widgets on the phone now that the file doesn't have are kept, at the end.
     */
    fun put(c: Context, s: Store, r: Read): List<String> {
        val e = s.raw.edit(); val o = r.settings
        // Anything the file doesn't mention goes back to how it is on a new phone.
        for (k in lists + maps) if (o.has(k)) e.putString(k, o.get(k).toString()) else if (k != "favourites") e.remove(k)
        for (k in numbers.keys) if (o.has(k)) e.putInt(k, o.getInt(k)) else e.remove(k)
        for (k in switches) if (o.has(k)) e.putBoolean(k, o.getBoolean(k)) else e.remove(k)
        if (o.has("deck")) e.putLong("deck", o.getLong("deck"))
        if (!o.has("buttons")) e.remove("button")
        if (!Background.exists(c)) e.putInt("background", Background.BLACK)
        e.commit()
        val m = AppWidgetManager.getInstance(c)
        val (here, gone) = r.widgets.partition { w -> w.getString("kind").let { k -> k.isNotEmpty() && m.getAppWidgetInfo(w.getInt("id"))?.provider?.flattenToString() == k } }
        val back = here.map { it.getInt("id") }.toSet()
        s.widgets = here.map { Widget(it.getInt("id"), it.getInt("height")) } + s.widgets.filter { it.id !in back }
        s.widgetWidths = s.widgetWidths - back.map { "$it" }.toSet() + here.filter { it.getString("width").isNotEmpty() }.associate { "${it.getInt("id")}" to it.getString("width") }
        s.colourWidgets = s.colourWidgets - back.map { "$it" }.toSet() + here.filter { it.getBoolean("colour") }.map { "${it.getInt("id")}" }
        s.invertWidgets = s.invertWidgets - back.map { "$it" }.toSet() + here.filter { it.getString("swap") in listOf("yes", "no") }.associate { "${it.getInt("id")}" to it.getString("swap") }
        return gone.map { it.getString("name").ifEmpty { "a widget" }.lowercase() }
    }
}
