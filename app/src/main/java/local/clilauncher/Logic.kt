package local.clilauncher

import java.math.BigDecimal
import java.math.RoundingMode

/** Plain logic with no Android in it, so it can be tested quickly. */
object Calc {
    private val allowed = Regex("[\\d\\s.+*/()-]*\\d[\\d\\s.+*/()-]*")
    /** Brackets inside brackets, so that a very long line can't use up the stack. */
    private const val DEEPEST = 200
    fun looksLikeSum(q: String) = allowed.matches(q)

    /** The answer as text, or null if the sum is not complete. */
    fun eval(q: String): String? = try {
        val t = Regex("\\d+\\.?\\d*|\\.\\d+|[-+*/()]").findAll(q).map { it.value }.toList()
        require(t.joinToString("") == q.replace(Regex("\\s"), ""))
        var i = 0; var depth = 0
        lateinit var sum: () -> Double
        fun atom(): Double {
            require(++depth <= DEEPEST)
            return when (val x = t[i++]) {
                "(" -> sum().also { require(t[i++] == ")") }
                "-" -> -atom()
                else -> x.toDouble()
            }.also { depth-- }
        }
        fun product(): Double {
            var v = atom()
            while (i < t.size && (t[i] == "*" || t[i] == "/")) v = if (t[i++] == "*") v * atom() else v / atom()
            return v
        }
        sum = {
            var v = product()
            while (i < t.size && (t[i] == "+" || t[i] == "-")) v = if (t[i++] == "+") v + product() else v - product()
            v
        }
        val v = sum()
        require(i == t.size && v.isFinite())
        BigDecimal(v).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    } catch (e: RuntimeException) { null }
}

object Search {
    const val NONE = 99

    /** Lower is better. Names beat purpose words, so "ca" lists Camera before a "call" match. */
    fun rank(label: String, words: Collection<String>, query: String, aliases: Collection<String> = emptyList()): Int {
        val q = query.trim().lowercase()
        val n = label.lowercase()
        return when {
            q.isEmpty() -> NONE
            n == q -> 0
            q in aliases -> 1
            n.startsWith(q) -> 2
            n.split(' ', '-').any { it.startsWith(q) } -> 3
            n.contains(q) -> 4
            q in words -> 5
            q.length > 2 && words.any { it.startsWith(q) } -> 6
            else -> NONE
        }
    }

    /** Part of a package name to the words that should find that app. */
    private val purpose = listOf(
        "outlook" to "email mail calendar", "android.gm" to "email mail", "email" to "mail", "microsoft.teams" to "chat meeting work call",
        "spotify" to "music songs podcast", "youtube.music" to "music songs", "app.music" to "music songs", "android.youtube" to "video watch",
        "netflix" to "video tv movies watch", "chrome" to "internet browser web", "sbrowser" to "internet browser web", "firefox" to "internet browser web",
        "apps.maps" to "directions navigation gps travel", "waze" to "directions navigation gps maps", "weather" to "rain forecast temperature",
        "calculator" to "maths sum add", "calendar" to "date appointment meeting", "dialer" to "phone call dial", "contacts" to "people address phone",
        "messaging" to "text sms chat", "whatsapp" to "chat text message call", "facebook.orca" to "chat text message", "facebook.katana" to "social",
        "instagram" to "social photos", "camera" to "photo video picture", "gallery" to "photos pictures images", "apps.photos" to "gallery pictures images",
        "myfiles" to "folder documents downloads", "clock" to "alarm timer stopwatch", "android.settings" to "options wifi bluetooth sound display",
        "voicenote" to "voice audio recorder memo", "samsung.android.app.notes" to "notes memo write", "wallet" to "pay card money", "spay" to "pay card money wallet",
        "vending" to "apps install store play", "samsungapps" to "apps install store", "health" to "steps fitness exercise", "reader" to "pdf documents",
        "docs" to "documents write", "excel" to "spreadsheet", "word" to "documents write", "onedrive" to "cloud files storage", "translate" to "language",
        "authenticator" to "login code security 2fa", "bank" to "money", "commbank" to "bank money", "paypal" to "pay money", "ebay" to "shopping buy",
        "amazon.mshop" to "shopping buy", "uber" to "taxi ride food", "smartthings" to "home lights devices", "tdv" to "drawing cad viewer pdf document model",
    ).map { (k, v) -> k to v.split(' ') }

    fun words(pkg: String) = purpose.filter { pkg.lowercase().contains(it.first) }.flatMap { it.second }
}

sealed interface Cmd {
    data object Help : Cmd
    data object Apps : Cmd
    data object Icons : Cmd
    data object Unhide : Cmd
    data object Torch : Cmd
    data object Clear : Cmd
    data object Notes : Cmd
    data object Setup : Cmd
    data object Version : Cmd
    data object TimerOff : Cmd
    data object Desk : Cmd
    data object Tasks : Cmd
    data object Widgets : Cmd
    data object Palace : Cmd
    data class NewTask(val text: String) : Cmd
    data class Key(val number: Int, val command: String, val front: Boolean) : Cmd
    data class Tile(val number: Int, val command: String) : Cmd
    data class Transparency(val percent: Int, val sides: Boolean) : Cmd
    /** [page] is one of [PAGES], or empty for the list of them. */
    data class Options(val page: String = "") : Cmd
    data object Reminders : Cmd
    data class Agenda(val tomorrow: Boolean) : Cmd
    data class Say(val text: String) : Cmd
    data class Text(val who: String, val message: String) : Cmd
    data class Navigate(val place: String) : Cmd
    data class Alarm(val time: String) : Cmd
    data class Remind(val what: String) : Cmd
    data class Find(val file: String) : Cmd
    data class Switch(val what: String, val on: Boolean) : Cmd
    data class Kill(val app: String) : Cmd
    data class Media(val key: String) : Cmd
    data class Background(val mode: String) : Cmd
    data class Favourite(val app: String, val on: Boolean) : Cmd
    data class Timer(val minutes: Double) : Cmd
    data class Note(val text: String) : Cmd
    data class NoteDelete(val number: Int) : Cmd
    data class Call(val who: String) : Cmd
    data class Web(val query: String) : Cmd
    data class Alias(val word: String, val app: String) : Cmd
    data class Unalias(val word: String) : Cmd
    data class Move(val app: String, val folder: String) : Cmd
    data object Routines : Cmd
    data class NewRoutine(val word: String, val steps: List<String>) : Cmd
    data class ShowRoutine(val word: String) : Cmd
    data class DeleteRoutine(val word: String) : Cmd
    /** Never read from what was typed. The screen turns a routine's own word into this. */
    data class RunRoutine(val word: String) : Cmd
    data class Event(val what: String) : Cmd
    data class Search(val words: String) : Cmd
    data class Dict(val words: String) : Cmd
    /** What one of the lines on the watch runs. */
    data class Watch(val number: Int, val command: String) : Cmd
    /** [which] is one of [DONE]. */
    data class Done(val which: String) : Cmd
    /** Empty for every repeating task. */
    data class Streaks(val words: String) : Cmd
    /** Marks a task as done on an earlier day. */
    data class Did(val words: String) : Cmd
    data object Review : Cmd
    /** Empty for the list of quiet apps. */
    data class Quiet(val app: String, val on: Boolean) : Cmd
    data object Lists : Cmd
    data class NewList(val word: String, val items: List<String>) : Cmd
    data class ShowList(val word: String) : Cmd
    data class DeleteList(val word: String) : Cmd
    /** Like [RunRoutine], only the screen makes this. */
    data class RunList(val word: String) : Cmd
    /** The task list has been looked through. */
    data object Checked : Cmd
    /** When to ask for that each day, in minutes from midnight, or -1 for never. */
    data class Check(val minute: Int) : Cmd
    data class Log(val clear: Boolean) : Cmd
    data class Hide(val app: String) : Cmd
    data class Sum(val answer: String?) : Cmd
    data class Usage(val text: String) : Cmd
    /** Not a command, so treat it as an app name. */
    data class Open(val query: String) : Cmd

    companion object {
        const val PLATE = "weight 2400x1200x6, then steel, stainless or alu, and a quantity if you like. For a section: weight 310ub40.4 6m, or 200pfc, 100x50x3 rhs, 48.3x3.2 chs, 75x75x6 ea or 100x10 flat"
        const val TAP = "tap m12, tap m12x1.5, tap 1/2 unc or tap 10-32. M3 to M36, #4 to 1 1/2 in"
        const val BOLT = "bolt m12 or bolt 1/2. M3 to M36, 1/4 to 1 1/2 in"
        const val WATCH = 6
        const val CLEAR = "transparency 0 to 100, or transparency sidebars 0 to 100"
        const val ALARM = "alarm 6:30, or alarm 6pm"
        const val ROUTINE = "routine <word> = <command>, <command>. Use ; between them if one has a comma in it"
        const val LIST = "list <word> = <task>, <task>. Use ; between them if one has a comma in it"
        const val CHECK = "check 7am, check 6:30, or check off"
        val DONE = listOf("today", "yesterday", "week", "last week", "month")
        const val EVENT = "event fri 2pm <what>, event 12 jan 9am-11am <what>, or event tomorrow <what> for the whole day"
        const val REMIND = "remind 3pm <what>, remind tomorrow 9am <what>, or remind 20m <what>"

        /** The pages of the options, each with the words that lead to it. */
        val PAGES = mapOf(
            "look" to listOf("look", "background", "picture", "transparency", "icons", "app icons"), "home" to listOf("home", "home screen", "bluetooth", "favourites"),
            "panel" to listOf("panel", "home panel", "anki"), "buttons" to listOf("buttons", "button"), "front" to listOf("front", "front screen"), "tiles" to listOf("tiles", "tile"),
            "apps" to listOf("apps", "other apps", "assistant", "wallpaper", "screen saver"), "menus" to listOf("menus", "menu", "share"),
            "watch" to listOf("watch", "pebble"),
            "palace" to listOf("palace", "palace file"), "notes" to listOf("notes", "notes file", "notes + backup"), "check" to listOf("check", "morning check"), "backup" to listOf("backup", "settings backup"), "routines" to listOf("routines"), "lists" to listOf("lists", "checklists"),
            "licences" to listOf("licences", "licenses", "licence", "license"))

        /** Reads "<word> = <one>, <two>", or gives back null. */
        private fun named(rest: String): Pair<String, List<String>>? {
            val name = rest.substringBefore('=').trim().lowercase(); val all = rest.substringAfter('=')
            val l = all.split(if (';' in all) ';' else ',').map { it.trim() }.filter { it.isNotEmpty() }
            return if (name.isEmpty() || ' ' in name || name == "del" || l.isEmpty()) null else name to l
        }

        fun parse(raw: String): Cmd {
            val q = raw.trim()
            val word = q.substringBefore(' ').lowercase()
            val rest = q.substringAfter(' ', "").trim()
            if (rest.isEmpty()) when (word) {
                "help", "?" -> return Help
                "apps" -> return Apps
                "icons" -> return Icons
                "unhide" -> return Unhide
                "torch" -> return Torch
                "clear" -> return Clear
                "notes" -> return Notes
                "setup" -> return Setup
                "version" -> return Version
                "desk" -> return Desk
                "palace" -> return Palace
                "tasks" -> return Tasks
                "routines" -> return Routines
                "routine" -> return Usage(ROUTINE)
                "lists", "list" -> return Lists
                "search" -> return Usage("search <words>")
                "done" -> return Done("today")
                "streak", "streaks" -> return Streaks("")
                "did" -> return Did("")
                "week" -> return Review
                "quiet", "loud" -> return Quiet("", word == "quiet")
                "log" -> return Log(false)
                "checked" -> return Checked
                "check" -> return Options("check")
                "event" -> return Usage(EVENT)
                "widgets" -> return Widgets
                "button", "front" -> return Key(0, "", word == "front")
                "tile" -> return Tile(0, "")
                "task" -> return Usage("task <text>, or tasks to see them")
                "transparency" -> return Usage(CLEAR)
                "options" -> return Options()
                "play", "pause", "next", "prev" -> return Media(word)
                "background" -> return Options("look")
                "today" -> return Agenda(false)
                "tomorrow" -> return Agenda(true)
                "reminders" -> return Reminders
                "weight" -> return Usage(PLATE)
                "tap" -> return Usage(TAP)
                "bolt" -> return Usage(BOLT)
                "text" -> return Usage("text <name> <message>")
                "nav" -> return Usage("nav <address>")
                "alarm" -> return Usage(ALARM)
                "remind" -> return Usage(REMIND)
                "find" -> return Usage("find <part of a file name>")
                "wifi", "bluetooth", "data" -> return Usage("$word on, or $word off")
                "kill" -> return Usage("kill <app>")
                "fav" -> return Usage("fav <app>, or unfav <app>")
                "timer" -> return Usage("timer <minutes>, or timer off")
                "alias" -> return Usage("alias <word> = <app>")
                "move" -> return Usage("move <app> <folder>")
            } else when (word) {
                "timer" -> {
                    if (rest.lowercase() == "off") return TimerOff
                    val m = rest.toDoubleOrNull()
                    return if (m != null && m > 0 && m <= 1440) Timer(m) else Usage("timer <minutes>, up to 1440, or timer off")
                }
                "note" -> {
                    if (!rest.startsWith("del ")) return Note(rest)
                    return rest.substring(4).trim().toIntOrNull()?.let { NoteDelete(it) } ?: Note(rest)
                }
                "options" -> return PAGES.entries.firstOrNull { rest.lowercase() in it.value }?.let { Options(it.key) } ?: Usage("options, then " + PAGES.keys.joinToString(", "))
                "task" -> return NewTask(rest)
                "open" -> return Open(rest)
                "event" -> return Event(rest)
                "routine" -> {
                    if ('=' in rest) return named(rest)?.let { NewRoutine(it.first, it.second) } ?: Usage(ROUTINE)
                    if (rest.startsWith("del ", true)) return DeleteRoutine(rest.substring(4).trim().lowercase())
                    return if (' ' in rest) Usage(ROUTINE) else ShowRoutine(rest.lowercase())
                }
                "list" -> {
                    if ('=' in rest) return named(rest)?.let { NewList(it.first, it.second) } ?: Usage(LIST)
                    if (rest.startsWith("del ", true)) return DeleteList(rest.substring(4).trim().lowercase())
                    return if (' ' in rest) Usage(LIST) else ShowList(rest.lowercase())
                }
                "search" -> return Search(rest)
                "dict" -> return Dict(rest)
                // On its own, watch still finds apps, such as YouTube.
                "watch" -> rest.substringBefore(' ').toIntOrNull()?.let { n ->
                    val what = rest.substringAfter(' ', "").trim().lowercase()
                    return if (n !in 1..WATCH || what.isEmpty()) Usage("watch 1 to $WATCH, then a command") else Watch(n, what)
                }
                "streak", "streaks" -> return Streaks(rest)
                "did" -> return Did(rest)
                "quiet", "loud" -> return Quiet(rest, word == "quiet")
                "done" -> return rest.lowercase().removePrefix("this ").let { if (it in DONE) Done(it) else Usage("done, then " + DONE.joinToString(", ")) }
                // Anything else after check may be an app.
                "check" -> { if (rest.lowercase() == "off") return Check(-1); if (rest[0].isDigit()) return When.minute(rest)?.let { Check(it) } ?: Usage(CHECK) }
                "log" -> if (rest.lowercase() == "clear") return Log(true)
                "button", "front", "tile" -> {
                    val most = if (word == "button") 3 else 4
                    val n = rest.substringBefore(' ').toIntOrNull()
                    val what = (if (n == null) rest else rest.substringAfter(' ', "")).trim().lowercase()
                    return if (n != null && n !in 1..most || what.isEmpty()) Usage("$word 1 to $most, then a command or app") else if (word == "tile") Tile(n ?: 1, what) else Key(n ?: 1, what, word == "front")
                }
                "transparency" -> return rest.substringAfterLast(' ').removeSuffix("%").toIntOrNull()?.takeIf { it in 0..100 && rest.substringBeforeLast(' ', "").trim().lowercase() in listOf("", "sidebar", "sidebars") }?.let { Transparency(it, ' ' in rest) } ?: Usage(CLEAR)
                "call" -> return Call(rest)
                "web" -> return Web(rest)
                "hide" -> return Hide(rest)
                "weight" -> return (Plate.weigh(rest) ?: Sections.weigh(rest))?.let { Say(it) } ?: Usage(PLATE)
                "tap" -> return Bolts.tap(rest)?.let { Say(it) } ?: Usage(TAP)
                "bolt" -> return Bolts.bolt(rest)?.let { Say(it) } ?: Usage(BOLT)
                "text" -> return if (' ' in rest) Text(rest.substringBefore(' '), rest.substringAfter(' ').trim()) else Usage("text <name> <message>")
                "nav" -> return Navigate(rest)
                "alarm" -> return Alarm(rest)
                "remind" -> return Remind(rest)
                "find" -> return Find(rest)
                "kill" -> return Kill(rest)
                "wifi", "bluetooth", "data" -> if (rest.lowercase() in listOf("on", "off")) return Switch(word, rest.lowercase() == "on")
                "fav" -> return Favourite(rest, true)
                "unfav" -> return Favourite(rest, false)
                "background" -> return when (val m = rest.lowercase()) {
                    "black", "green", "colour", "image" -> Background(m)
                    "color" -> Background("colour")
                    else -> Usage("background black, green, colour or image")
                }
                "unalias" -> return Unalias(rest.lowercase())
                "alias" -> {
                    val p = rest.split("=", limit = 2).map { it.trim() }
                    return if (p.size == 2 && p.all { it.isNotEmpty() } && ' ' !in p[0]) Alias(p[0].lowercase(), p[1]) else Usage("alias <word> = <app>")
                }
                "move" -> {
                    val cut = rest.lastIndexOf(' ')
                    return if (cut > 0) Move(rest.take(cut).trim(), rest.substring(cut + 1).trim('/').lowercase()) else Usage("move <app> <folder>")
                }
            }
            (Units.convert(q) ?: Sections.weigh(q))?.let { return Say(it) }
            return if (Calc.looksLikeSum(q)) Sum(Calc.eval(q)) else Open(q)
        }
    }
}
