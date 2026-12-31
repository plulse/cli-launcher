package local.clilauncher

import java.time.LocalDateTime

/** What some spoken words ask for. */
sealed interface Heard {
    data class Task(val plan: Plan) : Heard
    data class Note(val text: String) : Heard
    /** The task that has these words is done. Nothing is ticked before the user has said which. */
    data class Tick(val words: String) : Heard
    /** Null when it wasn't said whether on or off. */
    data class Torch(val on: Boolean?) : Heard
    /** In minutes, or 0 for off. */
    data class Timer(val minutes: Double) : Heard
    data class Music(val key: String) : Heard
    data class Answer(val text: String) : Heard
    /** Nobody is called or texted before the user has said who is meant. */
    data class Call(val who: String, val speaker: Boolean) : Heard
    /** A name and then the message, which only the contacts can tell apart. See [Speech.splits]. */
    data class Text(val words: String) : Heard
    data object Unknown : Heard
}

/**
 * Reads speech that the Pebble app turned into text. People say it in many ways, with capitals and full stops that nobody typed, so this is looser than [Cmd.parse].
 * It only knows what is safe while the phone is locked, and calls and texts, which are asked about first. Everything else is [Heard.Unknown], and the user is asked whether to keep it. No Android in this part.
 */
object Speech {
    private fun re(s: String) = Regex(s, RegexOption.IGNORE_CASE)
    private val polite = re("^(?:(?:ok|okay|hey|please|could you|can you|cli)[, ]+)+|[, ]+please$")
    private val note = re("(?:(?:add|make|take|save|write|create|new)(?: down)? )?(?:an? )?(?:new )?note(?: down)?(?: that| saying| to self)?[:,.]? (.+)|(?:write down|remember that) (.+)")
    private val task = re("(?:(?:add|make|create|set|new) )?(?:an? |the )?(?:new )?(?:task|to-?do|to do|reminder)[:,.]? (.+)|(?:remind me|remember)(?=.* )[:,]? (.+)|add (.+) to (?:my |the )?(?:tasks?|task list|to-?do(?: list)?|to do(?: list)?|list)")
    private val linking = re("(?:to|about|that|for) (.+)")
    private val tick = re("(?:tick|cross|check)(?: off)? (.+?)(?: off)?|mark (.+?)(?: off)?(?: as)? (?:done|complete|completed|finished)|(?:i(?:'ve| have)? )?(?:done|did|finished|completed|complete|finish)(?: with)? (.+)|(.+?) (?:is|are) (?:done|finished|complete|completed)")
    private val torch = re("(?:(?:turn|switch|put) )?(?:(on|off) )?(?:the |my )?(?:torch|flashlight|flash light)(?: (on|off))?")
    private val music = listOf(
        re("(?:play|resume|start|continue)(?: the| my)?(?: music| song| track| playback)?") to "play", re("(?:pause|stop)(?: the| my)?(?: music| song| track| playback)?") to "pause",
        re("(?:play )?(?:the )?(?:next|skip)(?: this| the)?(?: song| track| one)?") to "next", re("(?:play )?(?:the )?(?:prev|previous)(?: song| track| one)?") to "prev")
    private val stop = re("(?:cancel|stop|end|clear|turn off)(?: the| my)? timer|timer (?:off|stop)")
    private const val N = "(\\d+(?:\\.\\d+)?)"
    private const val LONG = "(?:$N hours?)?(?:(?: and)? ?$N minutes?)?(?:(?: and)? ?$N seconds?)?"
    private val timers = listOf(re("(?:(?:set|start|make) )?(?:an? |the |my )?timer(?: for| to| of)? $LONG"), re("(?:(?:set|start|make) )?(?:an? |the |my )?$LONG timer"), re("(?:set )?timer()(?: for)? $N()"))

    private val call = re("(?:make a (?:phone )?call to|give(?= .+ a (?:call|ring)$)|call|ring|phone|dial)(?: up)? (.+?)(?: a (?:call|ring))?( on (?:the )?(?:speaker|speakerphone|loudspeaker))?")
    private val text = re("(?:send )?(?:an? )?(?:new )?(?:text|sms|message)(?: message)?(?: to)?[:,]? (.+)|send (.+?) an? (?:text|sms|message)(?: message)?[:,]? (.+)")
    private val saying = re("(.+?)[:,]? (?:saying|to say|and say)(?: that)?[:,]? (.+)")

    /** Every way to part a name from a message, the likeliest first. An empty message means that only a name was said. */
    fun splits(words: String): List<Pair<String, String>> {
        saying.matchEntire(words)?.takeIf { it.groupValues[1].count { c -> c == ' ' } < 4 }?.let { return listOf(it.groupValues[1] to it.groupValues[2]) }
        People.number(words)?.let { return listOf(words to "") }
        val w = words.split(' ')
        // Digits at the start are a number, up to the first word that isn't one.
        w.takeWhile { People.number("0$it 0") != null }.let { if (it.isNotEmpty() && People.number(it.joinToString(" ")) != null) return listOf(it.joinToString(" ").trimEnd(',') to w.drop(it.size).joinToString(" ")) }
        // A pause after the name can be written as a comma, but the first comma can also be in the message.
        val pause = w.take(4).indexOfFirst { it.endsWith(',') || it.endsWith(':') }.let { if (it < 0) emptyList() else listOf(w.take(it + 1).joinToString(" ").trimEnd(',', ':') to w.drop(it + 1).joinToString(" ")) }
        return pause + (minOf(w.size, 4) downTo 1).map { k -> w.take(k).joinToString(" ").trimEnd(',', ':') to w.drop(k).joinToString(" ").replace(re("^that (?=.)"), "") }
    }

    fun read(said: String, now: LocalDateTime): Heard {
        val s = said.trim().replace(Regex("\\s+"), " ").replace('’', '\''); val q = tidy(s)
        fun Regex.of() = matchEntire(q)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
        note.of()?.let { t -> return Heard.Note(if (s.endsWith(q)) t else t + s.takeLastWhile { it in "?!" }) }
        task.of()?.let { return Heard.Task(plan(it, now)) }
        timer(q)?.let { return Heard.Timer(it) }
        torch.matchEntire(q)?.let { m -> return Heard.Torch(m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { it.lowercase() == "on" }) }
        music.firstOrNull { it.first.matches(q) }?.let { return Heard.Music(it.second) }
        answer(q)?.let { return Heard.Answer(it) }
        call.matchEntire(q)?.destructured?.let { (who, loud) -> return Heard.Call(who, loud.isNotEmpty()) }
        text.matchEntire(q)?.destructured?.let { (a, who, b) -> return Heard.Text((if (who.isEmpty()) a else "$who, $b") + s.takeLastWhile { it in "?!." }.take(1)) }
        tick.of()?.let { return Heard.Tick(it) }
        return Heard.Unknown
    }

    private fun tidy(s: String): String { var q = s.trim(' ', '.', '!', '?', ',', '。'); while (true) { val n = q.replace(polite, "").trim(' ', ',', '.'); if (n == q || n.isEmpty()) return q; q = n } }

    // ---- tasks

    /** A task with the time it was said to be due, which can be at either end. Unclear times stay in its words. */
    fun plan(said: String, now: LocalDateTime): Plan {
        val s = tidy(said); val w = s.split(' ')
        for (i in minOf(w.size - 2, 8) downTo 1) if (w[i].lowercase() in listOf("to", "about", "that")) timing(w.take(i).joinToString(" "), now)?.let { return it.copy(text = w.drop(i + 1).joinToString(" ")) }
        val l = (linking.matchEntire(s)?.groupValues?.get(1) ?: s).split(' ')
        for (i in 1 until l.size) timing(l.drop(i).joinToString(" "), now)?.let { return it.copy(text = l.take(i).joinToString(" ").trimEnd(',')) }
        return Plan(l.joinToString(" "), null, null)
    }

    private val dot = re("(?<=\\d) ?([ap])\\.? ?m\\b\\.?")
    private val span = re("in $N (minute|hour|day|week)s?")
    private val timeFirst = re("(?:at )?(\\d{1,2}(?:[:.]\\d{2})?[ap]m) (.+)")
    /** Reads a timing that is all of [said], or gives back null. */
    private fun timing(said: String, now: LocalDateTime): Plan? {
        var s = halves(digits(said.replace(",", ""))).replace(dot, "$1m").replace(re("\\b(?:noon|midday)\\b"), "12pm").replace(re("\\bthis (?=(?:mon|tues|wednes|thurs|fri|satur|sun)day\\b)"), "").replace(re("\\b(?:tonight|this (?:morning|afternoon|evening))\\b"), "today")
            .replace(re("^(?:by|due|for) "), "").lowercase()
        span.matchEntire(s)?.destructured?.let { (n, unit) ->
            val k = n.toDouble(); if (k <= 0 || k > 999) return null
            return when (unit) { "minute" -> Plan("", Due.minute(now.plusSeconds((k * 60).toLong())), null); "hour" -> Plan("", Due.minute(now.plusSeconds((k * 3600).toLong())), null)
                else -> if (k % 1 != 0.0) null else Plan("", Due(now.toLocalDate().plusDays(k.toLong() * if (unit == "week") 7 else 1).atStartOfDay(), false), null) }
        }
        timeFirst.matchEntire(s)?.destructured?.let { (time, day) -> s = "$day $time" }
        return Plan.typed(s, now)?.takeIf { it.due != null }
    }

    /** The open tasks that have the most of these words, best first. */
    fun find(words: String, tasks: List<Item>): List<Item> {
        fun cut(s: String) = Regex("[\\p{L}\\p{N}]+").findAll(s.lowercase()).map { it.value }.toSet()
        val w = cut(words) - setOf("the", "a", "an", "my", "to", "of", "task"); if (w.isEmpty()) return emptyList()
        return tasks.map { t -> t to cut(t.text).let { has -> w.count { it in has } } }.filter { it.second * 2 >= w.size }.sortedByDescending { it.second }.map { it.first }
    }

    // ---- numbers

    private val small = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(' ')
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(' ')
    private val word = (small + tens + listOf("hundred", "thousand")).joinToString("|")
    private val spoken = re("\\b(?:a (?=hundred|thousand))?(?:$word)(?:(?:[ -]| and )(?:$word))*\\b")
    /** With twenty-five as 25 and one point five as 1.5. */
    fun digits(s: String): String = s.replace(spoken) { m ->
        // Said one after another, as in one two, they are separate numbers.
        val out = ArrayList<Int>(); var all = 0; var part = -1; var last = 0
        for (x in m.value.lowercase().split(' ', '-').filter { it != "and" && it != "a" }) {
            val n = small.indexOf(x).takeIf { it >= 0 } ?: tens.indexOf(x).takeIf { it >= 0 }?.let { (it + 2) * 10 }
            if (n == null) { val by = if (x == "hundred") 100 else 1000; part = maxOf(part, 1) * by; if (by == 1000) { all += part; part = 0 }; last = by; continue }
            if (part >= 0 && !(last >= 100 || last in 20..90 && n in 1..9)) { out += all + part; all = 0; part = 0 }
            part = maxOf(part, 0) + n; last = n
        }
        (out + (all + maxOf(part, 0))).joinToString(" ")
    }.replace(re("(\\d+) point ((?:\\d ?)+)(?!\\d)")) { m -> m.groupValues[1] + "." + m.groupValues[2].replace(" ", "") + if (m.value.endsWith(" ")) " " else "" }

    /** Half an hour as 30 minutes, and an hour as 1 hour. */
    private fun halves(s: String) = s.replace(re("\\b(?:an|1) hour and a half\\b"), "90 minutes").replace(re("\\b(\\d+) and a half (hour|minute)s?\\b"), "$1.5 $2s").replace(re("\\b(\\d+) hours and a half\\b"), "$1.5 hours")
        .replace(re("\\bhalf an hour\\b|\\bhalf hour\\b"), "30 minutes").replace(re("\\b(?:a )?quarter of an hour\\b"), "15 minutes").replace(re("\\ban? (?=(?:hour|minute)\\b)|(?<=\\bin )an? (?=(?:day|week)\\b)"), "1 ").replace(re("(?<=\\d)-(?=hour|minute)"), " ").replace(re("(?<=\\d) ?mins?\\b"), " minutes").replace(re("(?<=\\d) ?hrs?\\b"), " hours")

    private fun timer(q: String): Double? {
        if (stop.matches(q)) return 0.0
        val s = halves(digits(q)); for (t in timers) t.matchEntire(s)?.groupValues?.drop(1)?.map { it.toDoubleOrNull() ?: 0.0 }?.let { (h, m, sec) -> val all = h * 60 + m + sec / 60; if (all > 0 && all <= 1440) return all }
        return null
    }

    // ---- sums, units and steel

    private val ask = re("^(?:what(?:'s| is| are)|how much is|calculate|work out|convert) ")
    private val units = listOf("kilomet(?:re|er)s? (?:per|an) hour" to "kmh", "miles? (?:per|an) hour" to "mph", "millimet(?:re|er)s?" to "mm", "centimet(?:re|er)s?" to "cm", "kilomet(?:re|er)s?" to "km", "met(?:re|er)s?" to "m", "yards?" to "yd", "miles?" to "mi",
        "kilonewtons?" to "kn", "newtons?" to "n", "megapascals?" to "mpa", "kilopascals?" to "kpa", "kilograms?|kilos?" to "kg", "grams?" to "g", "pounds?" to "lb", "ounces?" to "oz", "millilit(?:re|er)s?" to "ml", "lit(?:re|er)s?" to "l", "gallons?" to "gal",
        "(?:degrees? )?celsius" to "c", "(?:degrees? )?fahrenheit" to "f", "tons?" to "tonnes").map { (a, b) -> re("\\b(?:$a)\\b") to b }
    private val signs = listOf("times|multiplied by" to "*", "divided by|over" to "/", "plus" to "+", "minus" to "-").map { (a, b) -> re(" (?:$a) ") to " $b " }
    private val howMany = re("how many (\\S+) (?:(?:are|is)(?: there)? )?(?:in )?($N ?\\S+)")
    private fun answer(q: String): String? {
        var s = digits(q).replace(re("(?<=\\d),(?=\\d{3}(?!\\d))"), "").replace(ask, "").lowercase()
        for ((a, b) in units) s = s.replace(a, b)
        s = s.replace(re("\\ban? (?=(?:inch|foot|mm|cm|m|km|yd|mi|kg|g|lb|oz|l|gal)\\b)"), "1 ").replace(re("(?<=\\d)( ?mm)? (?:by|x|×) (?=\\d)"), "x").replace(" into ", " to ").replace("×", "x")
        howMany.matchEntire(s)?.destructured?.let { (to, from) -> s = "$from to $to" }
        s = s.replace(re("^(?:the )?(?:tapping )?(?:drill|tap)(?: size)? for (?:an? )?"), "tap ").replace(re("^(?:the )?(?:spanner|hole)(?: size)? for (?:an? )?"), "bolt ").replace(re("\\bm (?=\\d)"), "m")
        s = s.replace(re("^(?:the )?weight (?:of )?(?:an? )?"), "weight ").replace(re("^(?:how heavy is|how much does) (?:an? )?(.+?)(?: weigh)?$"), "weight $1")
        if (s.startsWith("weight ")) s = s.replace(re("(\\d) ?mm\\b"), "$1").replace(re("(\\d) ?(ub|uc|pfc|wb|wc) ?(?=\\d|$|\\s)"), "$1$2").replace(re("(\\d) m\\b"), "$1m")
        for ((a, b) in signs) s = s.replace(a, b)
        s = s.replace(re("(?<=\\d) ?x ?(?=\\d)")) { if (s.startsWith("weight ") || s.startsWith("tap ")) "x" else "*" }
        return when (val c = Cmd.parse(s)) { is Cmd.Say -> c.text; is Cmd.Sum -> c.answer?.takeIf { Regex("\\d ?[-+*/(]").containsMatchIn(s) }?.let { "${s.replace(Regex(" ?([-+*/]) ?"), " $1 ")} = $it" }; else -> null }
    }
}
