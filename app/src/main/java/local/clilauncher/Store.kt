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
    val context: Context = c.applicationContext
    private val p = context.getSharedPreferences("cli", Context.MODE_PRIVATE)

    /** For [Backup] only. */
    val raw get() = p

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
    /** Ids of the widgets shown in their own colours. The rest are green. */
    var colourWidgets get() = list("colourWidgets").toSet(); set(v) = save("colourWidgets", v)
    /** Ids of the green widgets last seen to be light, whose shades are swapped. Kept so they don't flash when the launcher starts. */
    var lightWidgets get() = list("lightWidgets").toSet(); set(v) = save("lightWidgets", v)
    /** Widget id to "yes" or "no", where the user has decided whether to swap its shades. */
    var invertWidgets get() = map("invertWidgets"); set(v) = save("invertWidgets", v)
    /** What the front screen's full page has at the bottom, where close is always the fifth. */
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
    /** Every note and task with its id and times. [notes] and [tasks] are always written with it, for older versions. */
    val items get() = p.getString("items", "")!!
    fun saveItems(l: List<Item>) = p.edit().putString("items", Notebook.write(l))
        .putString("notes", JSONArray(Notebook.live(l, true).map { it.text }).toString())
        .putString("tasks", JSONArray(Notebook.live(l, false).map { (if (it.done) "x" else "-") + it.text }).toString()).apply().also { Dues.schedule(context) }
    /** The file notes are saved to, or empty. */
    var syncFile get() = p.getString("syncFile", "")!!; set(v) = p.edit().putString("syncFile", v).apply()
    var syncName get() = p.getString("syncName", "")!!; set(v) = p.edit().putString("syncName", v).apply()
    var syncError get() = p.getString("syncError", "")!!; set(v) = p.edit().putString("syncError", v).apply()
    /** When the file was last seen to hold everything. */
    var syncSaved get() = p.getLong("syncSaved", 0); set(v) = p.edit().putLong("syncSaved", v).apply()
    var syncDirty get() = p.getBoolean("syncDirty", false); set(v) = p.edit().putBoolean("syncDirty", v).apply()
    /** What the last box on the home screen holds, in swiping order, and which one is showing. */
    var pages get() = list("pages").filter { it in Pages.ALL }.ifEmpty { listOf("favourites") }; set(v) = save("pages", v)
    var page get() = p.getString("page", "")!!; set(v) = p.edit().putString("page", v).apply()
    /** AnkiDroid's id for the chosen deck, or 0. */
    var deck get() = p.getLong("deck", 0); set(v) = p.edit().putLong("deck", v).apply()
    /** What the four tiles in the pull-down panel run. */
    var tiles get() = list("tiles").takeIf { it.size == 4 } ?: listOf("note", "timer 10", "desk", "tasks"); set(v) = save("tiles", v)
    /** The Pebble app that may see tasks and run [watchCommands], or empty while the watch is off. */
    var watch get() = p.getString("watch", "")!!; set(v) = p.edit().putString("watch", v).apply()
    var watchCommands get() = list("watchCommands").takeIf { it.size == Cmd.WATCH } ?: listOf("torch", "timer 10", "play", "next", "prev", "clear"); set(v) = save("watchCommands", v)
    /** Task id to what its pin on the watch's timeline says, as "milliseconds|words". */
    var watchPins get() = map("watchPins"); set(v) = save("watchPins", v)
    var watchError get() = p.getString("watchError", "")!!; set(v) = p.edit().putString("watchError", v).apply()
    /** One word to the commands it runs, one on each line. */
    var routines get() = map("routines"); set(v) = save("routines", v)
    /** One word to the tasks it adds, one on each line. */
    var lists get() = map("lists"); set(v) = save("lists", v)
    /** Packages whose notifications fold into one line, with "#" and the profile for one that is not the main user's. */
    var quiet get() = list("quiet").toSet(); set(v) = save("quiet", v)
    /** Show connected Bluetooth devices in the battery box, in place of the phone. */
    /** Whether tasks with a time notify when it comes. Ones from before [dueSeen] never do, and [dueRung] has those that have, as "id|when". */
    var dueAlerts get() = p.getBoolean("dueAlerts", true); set(v) = p.edit().putBoolean("dueAlerts", v).apply()
    var dueSeen get() = p.getLong("dueSeen", 0); set(v) = p.edit().putLong("dueSeen", v).apply()
    var dueRung get() = list("dueRung").toSet(); set(v) = save("dueRung", v)
    /** When the notification to check the task list comes each day, in minutes from midnight, or -1 for never. */
    var checkAt get() = p.getInt("checkAt", 7 * 60).coerceIn(-1, 1439); set(v) = p.edit().putInt("checkAt", v).apply()
    /** The last day the list was checked for, and the last day that rang. */
    var checked get() = p.getString("checked", "")!!; set(v) = p.edit().putString("checked", v).apply()
    var checkRung get() = p.getString("checkRung", "")!!; set(v) = p.edit().putString("checkRung", v).apply()
    /** Whether overdue tasks are red and today's yellow in the lists on the home screen. */
    var taskColours get() = p.getBoolean("taskColours", true); set(v) = p.edit().putBoolean("taskColours", v).apply()
    /** The file the mind palace is copied to, or empty. [palaceWrote] has the last few things written there, as hashes, and [palaceOther] is true while it holds a palace from elsewhere. */
    var palaceFile get() = p.getString("palaceFile", "")!!; set(v) = p.edit().putString("palaceFile", v).apply()
    var palaceName get() = p.getString("palaceName", "")!!; set(v) = p.edit().putString("palaceName", v).apply()
    var palaceError get() = p.getString("palaceError", "")!!; set(v) = p.edit().putString("palaceError", v).apply()
    var palaceSaved get() = p.getLong("palaceSaved", 0); set(v) = p.edit().putLong("palaceSaved", v).apply()
    var palaceChanged get() = p.getLong("palaceChanged", 0); set(v) = p.edit().putLong("palaceChanged", v).apply()
    var palaceDirty get() = p.getBoolean("palaceDirty", false); set(v) = p.edit().putBoolean("palaceDirty", v).apply()
    var palaceOther get() = p.getBoolean("palaceOther", false); set(v) = p.edit().putBoolean("palaceOther", v).apply()
    var palaceWrote get() = list("palaceWrote"); set(v) = save("palaceWrote", v)
    /** Mistakes from before this are not shown in the log. */
    var logFrom get() = p.getLong("logFrom", 0); set(v) = p.edit().putLong("logFrom", v).apply()
    var gear get() = p.getBoolean("gear", true); set(v) = p.edit().putBoolean("gear", v).apply()
    /** Whether a card's sounds start by themselves while studying. The play buttons are always there. */
    var deckSounds get() = p.getBoolean("deckSounds", true); set(v) = p.edit().putBoolean("deckSounds", v).apply()
    var deckImages get() = p.getBoolean("deckImages", true); set(v) = p.edit().putBoolean("deckImages", v).apply()
}
