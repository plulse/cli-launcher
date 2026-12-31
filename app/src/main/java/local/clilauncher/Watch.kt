package local.clilauncher

import android.Manifest
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.client.DefaultPebbleAndroidAppPicker
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.client.PebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.TimelineLayout
import io.rebble.pebblekit2.common.model.TimelineLayoutType
import io.rebble.pebblekit2.common.model.TimelinePin
import io.rebble.pebblekit2.common.model.TimelineResult
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.time.Instant

/** What CLI Watch and the launcher say to each other, as watch/messages.md has it. No Android in this part. */
object WatchTalk {
    const val VERSION = 1
    const val KIND = 1; const val RULES = 2; const val ID = 3; const val DONE = 4; const val MINUTES = 5; const val TIMER = 6; const val COMMAND = 7; const val LINES = 8; const val SAID = 9; const val WORDS = 10
    const val HELLO = 1; const val TICK = 2; const val SET_TIMER = 3; const val RUN = 4; const val SPEAK = 5; const val CHOOSE = 6; const val STATE = 10; const val ANSWER = 11; const val HEARD = 12
    const val LONGEST_COMMAND = 30
    const val LONGEST_ANSWER = 60
    const val LONGEST_WORDS = 500
    const val LONGEST_CHOICE = 90
    private const val MOST_TASKS = 30
    private const val MOST_BYTES = 4000

    fun bytes(s: String) = s.toByteArray().size
    /** On one line and short enough, but never cut inside a letter. */
    fun fit(s: String, most: Int): String {
        val l = s.replace(Regex("\\s+"), " ").trim(); if (bytes(l) <= most) return l
        val out = StringBuilder(); var n = 3; var i = 0
        while (i < l.length) { val c = l.codePointAt(i); val one = String(Character.toChars(c)); n += bytes(one); if (n > most) break; out.append(one); i += one.length }
        return out.toString().trimEnd() + "..."
    }

    /** What a task is called on the watch. It changes with when the task is due, so an old message about one that has moved on finds nothing. */
    fun id(t: Item) = MessageDigest.getInstance("SHA-256").digest("${t.id}|${t.due}".toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /** Late ones, those due today, then those ticked today. */
    fun tasks(l: List<Item>, now: LocalDateTime): List<Item> {
        val today = now.toLocalDate(); val all = Notebook.live(l, false)
        val (ticked, open) = all.partition { it.ticked(today) }
        return open.filter { t -> t.due(today)?.let { !it.at.toLocalDate().isAfter(today) } == true }.sortedBy { it.due(today)!!.at } + ticked.filter { today in it.days }
    }

    fun lines(l: List<Item>, commands: List<String>, now: LocalDateTime): String {
        val today = now.toLocalDate(); val head = "S\n" + commands.joinToString("") { "C\t$it\n" }
        val open = Notebook.live(l, false).count { !it.ticked(today) }
        var left = open; var out = head; var n = 0
        for (t in tasks(l, now)) {
            val done = t.ticked(today); val due = t.due(today); val late = !done && due!!.late(now)
            val goal = t.progress(today)?.let { (n, of) -> "$n/$of" }
            val at = if (goal != null && (done || due?.timed != true)) goal else if (done || due == null) "" else if (due.at.toLocalDate() == today) (if (due.timed) due.at.format(DateTimeFormatter.ofPattern("HH:mm")) else "") else due.words(now).substringAfter(' ').let { if (due.timed) it.substringBeforeLast(' ') else it }
            val line = "T\t${id(t)}\t${if (done) "d" else if (late) "l" else ""}\t${fit(at, 20)}\t${fit(t.text, 120)}\n"
            // Room is kept for the last line.
            if (n == MOST_TASKS || bytes(out) + bytes(line) > MOST_BYTES - 12) break
            out += line; n++; if (!done) left--
        }
        return if (left > 0) "${out}M\t$left\n" else out
    }

    /** Task id to when it is due and its words, for the open ones with a time from yesterday on. */
    fun pins(l: List<Item>, now: LocalDateTime, zone: ZoneId): Map<String, String> = Notebook.live(l, false).filter { t -> !t.done && t.due?.let { it.timed && it.at > now.minusDays(1) && it.at < now.plusYears(1) } == true }
        .associate { it.id to "${it.due!!.at.atZone(zone).toInstant().toEpochMilli()}|${fit(it.text, 120)}" }
}

/** Keeps a Pebble watch up to date and does what is pressed there. The Pebble app on the phone carries it over Bluetooth, so the launcher still needs no internet. */
object Watch {
    val APP: UUID = UUID.fromString("ef524b80-8723-4fef-86e3-692678ab2369")
    /** Tests put their own here. */
    var sender: (Context) -> PebbleSender = { DefaultPebbleSender(it) }
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** One thing at a time, so that an older list can't arrive after a newer one. */
    private val turn = Mutex()
    private var next: Runnable? = null
    /** Whether CLI Watch is open, because only then can it be told anything. */
    private var open = false

    private fun picker(c: Context) = DefaultPebbleAndroidAppPicker.getInstance(c.applicationContext)
    /** PebbleKit would trust any app that says it is the Pebble app. Here only the one the user chose sees tasks or runs commands. */
    fun begin(c: Context) { picker(c).enableAutoSelect = false }
    fun apps(c: Context): List<String> = picker(c).getAllEligibleApps()

    fun use(c: Context, app: String) = go(c) { s -> picker(c).selectApp(app); s.watch = app; s.watchError = ""; s.watchPins = emptyMap(); changed(c) }
    fun stop(c: Context) {
        val s = Store(c); s.watch = ""; s.watchError = ""; open = false
        go(c) { if (s.watch.isEmpty()) { val old = s.watchPins.keys; s.watchPins = emptyMap(); if (old.isNotEmpty()) with(c) { p -> for (id in old) if (p.deleteTimelinePin(APP, id) == TimelineResult.FailedNoPebbleApp) break }; picker(c).selectApp(null) } }
    }

    private fun go(c: Context, f: suspend (Store) -> Unit) {
        val app = c.applicationContext; val s = Store(app)
        // Whatever goes wrong with the watch, the home screen stays up.
        scope.launch { turn.withLock { try { f(s) } catch (e: CancellationException) { throw e } catch (e: Exception) { s.watchError = "that did not work: ${e.message ?: e.javaClass.simpleName}" } }; Sync.watch?.invoke() }
    }
    private suspend fun <T> with(c: Context, f: suspend (PebbleSender) -> T): T { val p = sender(c.applicationContext); try { return f(p) } finally { runCatching { p.close() } } }

    /** Tasks or the timer changed. Waits a moment, so that several changes are sent once. */
    fun changed(c: Context) {
        if (Store(c).watch.isEmpty()) return
        val app = c.applicationContext
        main.post { next?.let { main.removeCallbacks(it) }; next = Runnable { next = null; go(app) { update(app, it) } }.also { main.postDelayed(it, 200) } }
    }

    private suspend fun update(c: Context, s: Store) {
        if (s.watch.isEmpty()) return
        val items = Notebook(s).items; val now = LocalDateTime.now()
        val pins = WatchTalk.pins(items, now, ZoneId.systemDefault()); val had = s.watchPins
        if (!open && pins == had) return
        with(c) { p ->
            if (open) send(p, s, mapOf(WatchTalk.KIND to number(WatchTalk.STATE), WatchTalk.RULES to number(WatchTalk.VERSION),
                WatchTalk.TIMER to number(s.timerEnd.let { if (it > System.currentTimeMillis()) it / 1000 else 0 }), WatchTalk.LINES to PebbleDictionaryItem.Text(WatchTalk.lines(items, s.watchCommands, now))))
            // Each one is written down as it is sent, so that after a failure only the rest is tried again.
            for (id in had.keys - pins.keys) { val r = p.deleteTimelinePin(APP, id); if (r == TimelineResult.Success || r == TimelineResult.FailedUnknownPin) s.watchPins = s.watchPins - id else { s.watchError = wrong(r); return@with } }
            for ((id, v) in pins) if (had[id] != v) { val r = p.insertTimelinePin(APP, pin(id, v)); if (r == TimelineResult.Success) s.watchPins = s.watchPins + (id to v) else { s.watchError = wrong(r); return@with } }
            if (pins != had) s.watchError = ""
        }
    }

    private fun number(n: Number) = PebbleDictionaryItem.UInt32(n.toLong().toUInt())
    private suspend fun send(p: PebbleSender, s: Store, m: Map<Int, PebbleDictionaryItem>) {
        val r = p.sendDataToPebble(APP, m.mapKeys { it.key.toUInt() })
        if (r == null) s.watchError = wrong(TimelineResult.FailedNoPebbleApp)
        else if (r.values.any { it == TransmissionResult.Success }) s.watchError = ""
        else if (TransmissionResult.FailedNoPermissions in r.values) s.watchError = wrong(TimelineResult.FailedNoPermissions)
    }
    private fun wrong(r: TimelineResult) = when (r) {
        TimelineResult.FailedNoPebbleApp -> "the Pebble app did not answer"
        TimelineResult.FailedNoPermissions -> "the Pebble app refused. Check there that CLI Watch is installed, and that it may use the timeline and CLI Launcher"
        TimelineResult.FailedUnsupportedAction -> "this Pebble app can't show tasks on the timeline"
        else -> "the Pebble app gave no reason"
    }
    /** The launcher's own notification already rings on the watch, so a pin has no reminder. */
    private fun pin(id: String, v: String) = TimelinePin(id = id, startTime = Instant.fromEpochMilliseconds(v.substringBefore('|').toLong()),
        layout = TimelineLayout(type = TimelineLayoutType.GENERIC_PIN, title = v.substringAfter('|'), subtitle = "task", tinyIcon = "system://images/NOTIFICATION_REMINDER"))

    // ---- from the watch

    fun opened(c: Context, on: Boolean) { open = on; if (on) changed(c) }

    /** Gives back false for something the launcher can't use. The answer is sent afterwards, because the watch waits for this first. */
    fun receive(c: Context, m: PebbleDictionary): Boolean {
        val s = Store(c); if (s.watch.isEmpty()) return false
        fun n(k: Int) = when (val v = m[k.toUInt()]?.value) { is UInt -> v.toLong(); is Int -> v.toLong(); is UByte -> v.toLong(); is Byte -> v.toLong(); is UShort -> v.toLong(); is Short -> v.toLong(); else -> null }
        fun t(k: Int) = m[k.toUInt()]?.value as? String
        open = true
        when (n(WatchTalk.KIND)?.toInt()) {
            WatchTalk.HELLO -> {}
            WatchTalk.TICK -> {
                val id = t(WatchTalk.ID) ?: return false; val done = when (n(WatchTalk.DONE)) { 1L -> true; 0L -> false; else -> return false }
                val book = Notebook(s); val now = LocalDateTime.now()
                book.tasks.firstOrNull { WatchTalk.id(it) == id }?.takeIf { it.ticked(now.toLocalDate()) != done }?.let { book.tick(it.id, now) }
            }
            WatchTalk.SET_TIMER -> { val min = n(WatchTalk.MINUTES)?.takeIf { it in 0..999 } ?: return false; Timer.set(c, if (min == 0L) 0 else System.currentTimeMillis() + min * 60_000) }
            WatchTalk.RUN -> {
                val q = t(WatchTalk.COMMAND)?.takeIf { it in s.watchCommands } ?: return false
                scope.launch {
                    val said = try { run(c, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { "that did not work" }
                    go(c) { with(c) { p -> send(p, it, mapOf(WatchTalk.KIND to number(WatchTalk.ANSWER), WatchTalk.SAID to PebbleDictionaryItem.Text(WatchTalk.fit(said, WatchTalk.LONGEST_ANSWER)))) } }
                }
            }
            WatchTalk.SPEAK -> {
                val id = t(WatchTalk.ID)?.takeIf { it.isNotEmpty() } ?: return false; val words = t(WatchTalk.WORDS)?.takeIf { it.isNotBlank() } ?: return false
                // The same words sent again, because the watch didn't hear that they had arrived, are answered again but not done again.
                if (id != spoken) { spoken = id; offered = emptyMap(); reply = null; hear(c, s, words) }
                reply?.let { tell(c, it) }
            }
            WatchTalk.CHOOSE -> {
                val id = t(WatchTalk.ID) ?: return false
                if (id != chosen) { val f = offered[id]; offered = emptyMap(); chosen = id; reply = null
                    // A text takes a while. Until it is known what became of it, there is nothing to tell.
                    scope.launch { val r = Reply(if (f == null) "That was a while ago. Say it again." else try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { "that did not work" }); if (chosen == id) reply = r; tell(c, r) } }
                else reply?.let { tell(c, it) }
            }
            else -> return false
        }
        changed(c); return true
    }

    // ---- what was said there

    /** What to show, and what can be chosen under it. */
    private class Reply(val words: String, val choices: List<Pair<String, String>> = emptyList())
    private var spoken = ""
    private var chosen = ""
    private var reply: Reply? = null
    private var offered = emptyMap<String, suspend () -> String>()

    private fun tell(c: Context, r: Reply) = go(c) { with(c) { p -> send(p, it, mapOf(WatchTalk.KIND to number(WatchTalk.HEARD), WatchTalk.WORDS to PebbleDictionaryItem.Text(WatchTalk.fit(r.words, if (r.choices.isEmpty()) WatchTalk.LONGEST_WORDS else WatchTalk.LONGEST_CHOICE)),
        WatchTalk.LINES to PebbleDictionaryItem.Text(r.choices.joinToString("") { (id, words) -> "O\t$id\t${WatchTalk.fit(words, WatchTalk.LONGEST_CHOICE)}\n" }))) } }
    private fun offer(words: String, l: List<Pair<String, suspend () -> String>>) { val all = l.mapIndexed { i, (what, f) -> Triple("$spoken.$i", what, f) }; offered = all.associate { it.first to it.third }; reply = Reply(words, all.map { it.first to it.second }) }

    private const val PHONE = "Calls and texts are off. Allow them on the phone: options, watch. Keep it?"
    private const val EMERGENCY = "The watch can't call for help. Use the phone."
    /** A choice left open on the watch must not call or text anyone much later. */
    private fun soonOnly(f: suspend () -> String): suspend () -> String { val at = SystemClock.elapsedRealtime(); return { if (SystemClock.elapsedRealtime() - at > 120_000) "That was a while ago. Say it again." else f() } }

    /** Only one of the owner's own commands that does nothing more than the rest that can be said. So not clear, wifi off or a routine with those in it. */
    private fun sayable(s: Store, q: String): Boolean = when (q) { in s.routines -> s.routines.getValue(q).lines().all { it.lowercase() !in s.routines && sayable(s, it) }; in s.lists -> true; else -> Cmd.parse(q).let { alone(it) && it !is Cmd.Clear && it !is Cmd.Switch } }

    /** Anyone can speak to a watch and speech is easily misheard, so this adds things and answers, but deletes nothing, changes no settings, and calls or texts only who is then picked on the watch. What it doesn't understand is offered as a task or note, so that nothing said is lost. */
    private fun hear(c: Context, s: Store, words: String) {
        val q = words.trim().trimEnd('.', '!', '?').lowercase(); val own = q.removePrefix("run ").trim()
        if (own in s.watchCommands && (own in s.routines || own in s.lists) && sayable(s, own)) { scope.launch { reply = Reply(try { run(c, own) } catch (e: CancellationException) { throw e } catch (e: Exception) { "that did not work" }); tell(c, reply!!) }; return }
        val now = LocalDateTime.now(); val book = Notebook(s)
        fun task(p: Plan): String { book.add(false, p.text, p.due, p.repeat); return "task added: ${p.text}" + p.words(now).let { if (it.isEmpty()) "" else ", $it" } }
        fun note(t: String): String { book.add(true, t); return "note saved: $t" }
        fun keep(why: String) = offer(why, listOf("add as a task" to { task(Speech.plan(words, now)) }, "save as a note" to { note(words.trim()) }))
        reply = Reply(when (val h = Speech.read(words, now)) {
            is Heard.Task -> task(h.plan)
            is Heard.Note -> note(h.text)
            is Heard.Timer -> { Timer.set(c, if (h.minutes == 0.0) 0 else System.currentTimeMillis() + (h.minutes * 60_000).toLong()); if (h.minutes == 0.0) "timer off" else "timer set, until " + now.plusSeconds((h.minutes * 60).toLong()).format(DateTimeFormatter.ofPattern("HH:mm")) }
            is Heard.Torch -> when (if (h.on == null) Torch.flip(c) else Torch.set(c, h.on)) { true -> "torch on"; false -> "torch off"; null -> "the torch is in use" }
            is Heard.Music -> { Music(c) {}.press(when (h.key) { "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; else -> KeyEvent.KEYCODE_MEDIA_PLAY }); "music: ${h.key}" }
            is Heard.Answer -> h.text
            is Heard.Call -> { val n = People.number(h.who); val l = if (n != null) listOf(People.Person("", "", n)) else People.find(c, h.who, false).take(4)
                when { People.missing(c).any { it != Manifest.permission.SEND_SMS } -> return keep(PHONE); n != null && People.emergency(c, n) -> EMERGENCY; l.isEmpty() -> return keep("No contact matches ${h.who}. Keep it?")
                    // There is room to offer both ways.
                    else -> return offer("Call?", (if (h.speaker) listOf(true) else if (l.size > 2) listOf(false) else listOf(false, true)).flatMap { loud -> l.map { p -> (if (loud) "on speaker: " else "") + p.label to soonOnly { if (People.emergency(c, p.number)) EMERGENCY else People.call(c, p, loud) } } }) } }
            is Heard.Text -> { if (People.missing(c).any { it != Manifest.permission.CALL_PHONE }) return keep(PHONE)
                val ways = Speech.splits(h.words); fun people(l: List<Pair<String, String>>, exactly: Boolean) = l.firstNotNullOfOrNull { (said, m) -> val who = said.trimEnd('.', '!', '?'); (People.number(who)?.let { listOf(People.Person("", "", it)) } ?: People.find(c, who, exactly)).takeIf { it.isNotEmpty() }?.to(m) }
                // The longest name that is one, or else the first word as the start of one.
                val (l, message) = people(ways, true) ?: people(listOf(ways.first(), ways.last()), false) ?: (emptyList<People.Person>() to "")
                when { l.isEmpty() -> return keep("No contact matches that. Keep it?"); message.none { it.isLetterOrDigit() } -> "Say the message too, such as: text ${l[0].name.substringBefore(' ').ifEmpty { "Sam" }} I'm on my way."
                    else -> return offer("Send \"${WatchTalk.fit(message, 70)}\" to?", l.take(4).map { p -> p.label to soonOnly { People.text(c, p, message) } }) } }
            is Heard.Tick -> { val l = Speech.find(h.words, book.tasks.filter { !it.ticked(now.toLocalDate()) }).take(4)
                return if (l.isEmpty()) keep("No open task has that. Keep it?") else offer("Which one is done?", l.map { i -> i.short(now.toLocalDate()) to {
                    // It may have been ticked on the phone in the meantime.
                    val open = book.tasks.firstOrNull { it.id == i.id && it.due == i.due && !it.ticked(LocalDate.now()) }
                    if (open == null) "that one is not open any more" else book.tick(open.id).let { next -> "done: ${open.text}" + if (next == null) "" else ", $next" } } }) }
            Heard.Unknown -> return keep("I can't do that. Keep it?")
        })
    }

    // ---- commands that need no screen

    val choices = listOf("torch", "timer 5", "timer 10", "timer 30", "timer off", "play", "pause", "next", "prev", "clear", "wifi off", "bluetooth off")

    /** Whether it can run while the phone is in a pocket. */
    fun works(s: Store, q: String): Boolean = when (q) { in s.routines -> s.routines.getValue(q).lines().all { it.lowercase() !in s.routines && works(s, it) }; in s.lists -> true; else -> alone(Cmd.parse(q)) }
    private fun alone(c: Cmd) = c is Cmd.Torch || c is Cmd.Timer || c is Cmd.TimerOff || c is Cmd.Media || c is Cmd.Clear || c is Cmd.Switch || c is Cmd.NewTask || c is Cmd.Note

    /** Does it and gives back a few words about it. */
    suspend fun run(c: Context, q: String): String {
        val s = Store(c)
        if (!works(s, q)) return "$q needs the phone's screen"
        s.routines[q]?.let { r -> val said = r.lines().map { run(c, it) }; return if (said.size == 1) said[0] else "$q: " + said.joinToString(", ") }
        if (q in s.lists) return Lists.add(s, q).second
        return when (val x = Cmd.parse(q)) {
            Cmd.Torch -> when (Torch.flip(c)) { true -> "torch on"; false -> "torch off"; null -> "the torch is in use" }
            is Cmd.Timer -> { Timer.set(c, System.currentTimeMillis() + (x.minutes * 60_000).toLong()); "timer set" }
            Cmd.TimerOff -> { Timer.set(c, 0); "timer off" }
            is Cmd.Media -> { Music(c) {}.press(when (x.key) { "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE }); "music: ${x.key}" }
            Cmd.Clear -> if (NoteFeed.service == null) "notification access is off" else { NoteFeed.dismiss(NoteFeed.groups.flatMap { it.items }); "notifications cleared" }
            is Cmd.Switch -> { val on = if (x.on) "on" else "off"
                when (val r = suspendCancellableCoroutine { k -> Shell.run(c, listOf("svc", x.what, if (x.on) "enable" else "disable")) { if (k.isActive) k.resume(it) } }) { Shell.OK -> "${x.what} $on"; Shell.NOT_RUNNING -> "Shizuku is not running"; Shell.REFUSED -> "Shizuku does not allow it"; else -> r } }
            is Cmd.NewTask -> { val now = LocalDateTime.now(); val p = Plan.split(x.text, now); Notebook(s).add(false, p.text, p.due, p.repeat); "task added" }
            is Cmd.Note -> { Notebook(s).add(true, x.text); "note saved" }
            else -> "$q needs the phone's screen"
        }
    }
}

/** The Pebble app holds on to this while CLI Watch is open, which also keeps the launcher awake for it. */
class WatchService : BasePebbleListenerService() {
    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) { if (watchappUUID == Watch.APP) Watch.opened(this, true) }
    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) { if (watchappUUID == Watch.APP) Watch.opened(this, false) }
    override suspend fun onMessageReceived(watchappUUID: UUID, data: PebbleDictionary, watch: WatchIdentifier): ReceiveResult =
        if (watchappUUID == Watch.APP && runCatching { Watch.receive(applicationContext, data) }.getOrDefault(false)) ReceiveResult.Ack else ReceiveResult.Nack
}
