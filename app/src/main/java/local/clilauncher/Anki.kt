package local.clilauncher

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

data class Deck(val id: Long, val name: String, val new: Int, val learning: Int, val due: Int)
/** The card AnkiDroid would show next, and how long each of its four grades would put it off for. */
data class Card(val note: Long, val ord: Int, val question: String, val answer: String, val waits: List<String>, val css: String = "")

/** AnkiDroid's own interface for other apps. Every call can be slow, so none belong on the main thread. */
object Anki {
    const val PKG = "com.ichi2.anki"
    const val ALLOW = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
    private val ROOT: Uri = Uri.parse("content://com.ichi2.anki.flashcards")
    private val SCHEDULE: Uri = Uri.withAppendedPath(ROOT, "schedule")

    fun installed(c: Context) = runCatching { c.packageManager.getPackageInfo(PKG, 0) }.isSuccess
    fun allowed(c: Context) = c.checkSelfPermission(ALLOW) == PackageManager.PERMISSION_GRANTED

    private fun <T> ask(c: Context, uri: Uri, columns: Array<String>, which: String? = null, args: Array<String>? = null, f: (Cursor) -> T): T =
        (c.contentResolver.query(uri, columns, which, args, null) ?: error("AnkiDroid did not answer")).use(f)

    fun decks(c: Context): List<Deck> = ask(c, Uri.withAppendedPath(ROOT, "decks"), arrayOf("deck_id", "deck_name", "deck_count")) { q ->
        List(q.count) { q.moveToPosition(it); val n = JSONArray(q.getString(2)); Deck(q.getLong(0), q.getString(1), n.optInt(2), n.optInt(0), n.optInt(1)) }
    }

    /** Which card is next, without its words. */
    private fun next(c: Context, deck: Long): Triple<Long, Int, List<String>>? = ask(c, SCHEDULE, arrayOf("note_id", "ord", "next_review_times"), "limit=?, deckID=?", arrayOf("1", "$deck")) { q ->
        if (!q.moveToFirst()) null else Triple(q.getLong(0), q.getInt(1), JSONArray(q.getString(2)).let { a -> List(a.length()) { i -> a.getString(i).filter { it !in '\u2066'..'\u2069' } } })
    }

    /** The style sheet of a card, or nothing. A card can be shown without it. */
    private fun style(c: Context, note: Long) = runCatching {
        val kind = ask(c, Uri.withAppendedPath(ROOT, "notes/$note"), arrayOf("mid")) { q -> if (q.moveToFirst()) q.getLong(0) else 0 }
        ask(c, Uri.withAppendedPath(ROOT, "models/$kind"), arrayOf("css")) { q -> if (q.moveToFirst()) q.getString(0) else null }
    }.getOrNull().orEmpty()

    fun card(c: Context, deck: Long): Card? = next(c, deck)?.let { (note, ord, waits) ->
        ask(c, Uri.withAppendedPath(ROOT, "notes/$note/cards/$ord"), arrayOf("question", "answer")) { q -> if (q.moveToFirst()) Card(note, ord, q.getString(0), q.getString(1), waits, style(c, note)) else error("AnkiDroid did not give the card") }
    }

    /**
     * Grades from 1 (again) to 4 (easy). False means another card has come up since, for example from studying
     * in AnkiDroid itself. It has to be checked here, because AnkiDroid drops such a grade without saying so.
     */
    fun grade(c: Context, deck: Long, card: Card, grade: Int, ms: Long): Boolean {
        val now = next(c, deck)
        if (now?.first != card.note || now.second != card.ord) return false
        val n = c.contentResolver.update(SCHEDULE, ContentValues().apply { put("note_id", card.note); put("ord", card.ord); put("answer_ease", grade); put("time_taken", ms) }, null, null)
        if (n < 1) error("AnkiDroid did not take the grade")
        return true
    }

    /** Gives the bytes of a picture or sound, or null. AnkiDroid only gives out names, and its folder is closed to other apps unless Shizuku reads it. */
    fun media(c: Context, name: String): ByteArray? {
        if (name.isEmpty() || '/' in name || name == "..") return null
        val spots = spots(name)
        spots.firstOrNull { it.canRead() }?.let { f -> return runCatching { f.readBytes() }.getOrNull() }
        return spots.firstNotNullOfOrNull { Shell.read(c, it.path) }
    }
    private fun spots(name: String) = listOf("AnkiDroid", "Android/data/$PKG/files/AnkiDroid").map { File(Environment.getExternalStorageDirectory(), "$it/collection.media/$name") }

    /** Whether a file is out of reach only because Shizuku is not running or not allowed. */
    fun shut(name: String) = !Shell.ready() && spots(name).none { it.canRead() }
}

/** Turns a card's web page into text in the launcher's own style. */
object CardText {
    private fun String.cut(r: String, by: String = "") = replace(Regex(r, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), by)
    private val IMG = Regex("<img\\b[^>]*?\\bsrc\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))[^>]*>", RegexOption.IGNORE_CASE)
    private const val BRIGHT = "#C8FFD5"

    /** An answer usually repeats the question, then a line, then the rest. This gives the parts between such lines. */
    fun parts(html: String) = html.split(Regex("<hr[^>]*\\bid\\s*=\\s*[\"']?answer[\"']?[^>]*>", RegexOption.IGNORE_CASE))

    // A word and its reading are marked with letters that mean nothing, because Android's own reader drops these tags.
    private const val BASE = '\uE000'
    private const val OVER = '\uE001'
    private const val END = '\uE002'
    private val RUBY = Regex("<ruby\\b[^>]*>(.*?)</ruby>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val PAIR = Regex("(.*?)<rt\\b[^>]*>(.*?)(?:</rt>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val MARKED = Regex("$BASE([^$BASE$OVER$END]*)$OVER([^$BASE$OVER$END]*)$END")

    fun tidy(html: String) = html
        .cut("<style\\b.*?</style>").cut("<script\\b.*?</script>").cut("<!--.*?-->")
        .cut("\\[\\[type:.*?]]").cut("\\[anki:tts.*?\\[/anki:tts]").cut("\\[anki:play.*?]", "[speech]")
        .cut("<rp\\b.*?</rp>").let { RUBY.replace(it) { m -> PAIR.replace(m.groupValues[1].cut("</?(rb|rtc)\\b[^>]*>")) { p -> "$BASE${p.groupValues[1].trim()}$OVER${p.groupValues[2].cut("<[^>]*>").trim()}$END" } } }.cut("<rt\\b[^>]*>(.*?)</rt>", "($1)")
        .cut("</t[dh]>", "&nbsp; ").cut("</tr>", "<br>").cut("<hr\\b[^>]*>", "<br>--------<br>")
        // Indents and bullets at the margin don't suit centred text, so a list becomes lines that start with a dot.
        .cut("<li\\b[^>]*>", "<br>• ").cut("</li>").cut("<[uo]l\\b[^>]*>").cut("</[uo]l>", "<br>").cut("</?(blockquote|center|dl|dt|dd)\\b[^>]*>", "<br>")
        .cut("\\\\[()\\[\\]]")
        .cut("<span\\b[^>]*\\bclass\\s*=\\s*[\"']?cloze\\b[^>]*>", "<span style=\"color:$BRIGHT\">")

    private val SOUND = Regex("\\[sound:([^\\[\\]]*)]")
    /** The file names of the sounds in a card. */
    fun sounds(html: String) = SOUND.findAll(html).map { Html.fromHtml(it.groupValues[1], 0).toString().trim() }.toList()

    /** The file names of the pictures in a card. */
    fun pictures(html: String) = IMG.findAll(html).map { Uri.decode(Html.fromHtml(it.groupValues.drop(1).first { g -> g.isNotEmpty() || it.groupValues.drop(1).all(String::isEmpty) }, 0).toString()) }.toList()

    /** [draw] gives a picture by name. Without one its place is marked with [missing]. The card's own colours are dropped, as they were chosen for a white page. */
    fun show(html: String, missing: String = "[picture]", least: Float = 0f, draw: (String) -> Drawable?): CharSequence {
        val found = HashMap<String, Drawable>()
        // Each sound has a button under the text instead.
        val marked = IMG.replace(SOUND.replace(tidy(html), "")) { m ->
            val name = pictures(m.value).firstOrNull().orEmpty(); val d = draw(name)
            if (d == null) missing else { found["p${found.size}"] = d; "<img src=\"p${found.size - 1}\">" }
        }
        val s = SpannableStringBuilder(Html.fromHtml(marked, Html.FROM_HTML_MODE_COMPACT, { found[it] }, null))
        s.getSpans(0, s.length, ForegroundColorSpan::class.java).forEach { if (it.foregroundColor != HI) s.removeSpan(it) }
        s.getSpans(0, s.length, BackgroundColorSpan::class.java).forEach { s.removeSpan(it) }
        s.getSpans(0, s.length, URLSpan::class.java).forEach { s.removeSpan(it) }
        s.getSpans(0, s.length, android.text.style.AlignmentSpan::class.java).forEach { s.removeSpan(it) }
        Sizes.apply(s, least)
        MARKED.findAll(s).toList().asReversed().forEach { m ->
            val from = m.range.first; val base = m.groups[1]!!.range; val word = m.groupValues[1]; val over = m.groupValues[2].trim()
            s.delete(base.last + 1, m.range.last + 1); s.delete(from, from + 1)
            if (over.isNotEmpty() && word.isNotEmpty()) s.setSpan(Reading(over), from, from + word.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            else if (word.isEmpty()) s.insert(from, over)
        }
        // Many cards join their words with spaces that forbid a new line, which would then cut words in half at the edge.
        for (i in s.length - 1 downTo 0) when (s[i]) { '\u00a0', '\u202f' -> s.replace(i, i + 1, " "); '\u2060', '\ufeff' -> s.delete(i, i + 1) }
        // A line that only held a sound or a picture is now empty.
        for (m in Regex("\\n[ \\t]+(?=\\n)").findAll(s).toList().asReversed()) s.delete(m.range.first + 1, m.range.last + 1)
        for (i in s.length - 3 downTo 0) if (s[i] == '\n' && s[i + 1] == '\n' && s[i + 2] == '\n') s.delete(i, i + 1)
        var from = 0; var to = s.length
        while (from < to && s[from].isWhitespace()) from++
        while (to > from && s[to - 1].isWhitespace()) to--
        return s.subSequence(from, to) as Spanned
    }
}

/** The Anki page: the current card of one deck, always there to answer. */
@SuppressLint("ViewConstructor")
class AnkiPage(private val a: MainActivity, private val store: Store) : LinearLayout(a) {
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private class Shown(val card: Card, val question: Part, val answer: List<Part>, val shut: Boolean)
    private companion object { const val SMALL = 17 }
    private class Part(val text: CharSequence, val sounds: List<String>)
    private val sounds = Sounds(a, { Anki.media(a, it) }) { a.tell("That sound could not be played.", WARN) }
    /** The user has just moved on to the next card here, so its sound may start by itself. Coming home must stay silent. */
    private var acted = false
    private var shown: Shown? = null
    private var turned = false
    private var since = 0L
    /** Only the latest request may change what is shown. */
    private var turn = 0
    private var sending = false
    private var waiting = false

    init { orientation = VERTICAL }

    fun close() { turn++; work.shutdown(); sounds.close() }
    /** The page is no longer in view. */
    fun quiet() { acted = false; sounds.stop() }

    /** Starts the clock again, so time away from the screen is not counted as thinking. */
    fun back() { since = SystemClock.elapsedRealtime(); refresh() }
    /** Cards just learnt come back after some minutes. */
    fun minute() { if (waiting) refresh() }

    fun refresh(note: String? = null) {
        waiting = false
        if (!Anki.installed(a)) { say("AnkiDroid is not installed."); return }
        if (!Anki.allowed(a)) { removeAllViews(); addView(a.row("tap to allow AnkiDroid") { a.ask(Anki.ALLOW, "AnkiDroid. You can turn it on in the app info for CLI Launcher") { refresh() } }); return }
        if (sending) return
        if (store.deck == 0L) { pick(); return }
        load(note)
    }

    private fun say(s: String, tap: (() -> Unit)? = null) { shown = null; removeAllViews(); addView(if (tap == null) a.text(s, DIM) else a.row(s, "try again", tap = tap)) }

    private fun <T> later(f: () -> T, then: (T) -> Unit) {
        val mine = ++turn
        work.execute {
            val r = runCatching(f)
            main.post { if (mine == turn && !a.isDestroyed) r.fold(then) { sending = false; say("AnkiDroid did not answer") { refresh() } } }
        }
    }

    fun pick() {
        if (sending) return
        if (!Anki.installed(a) || !Anki.allowed(a)) { refresh(); return }
        quiet()
        later({ Anki.decks(a) }) { l ->
            shown = null; removeAllViews()
            addView(a.text("choose a deck", DIM))
            l.forEach { d -> addView(a.row(d.name.replace("::", " / "), "${d.new + d.learning + d.due}", d.id == store.deck) { store.deck = d.id; acted = true; load(null) }) }
        }
    }

    private fun load(note: String?) {
        val id = store.deck; val images = store.deckImages; val wide = room()
        if (childCount == 0) addView(a.text("loading...", DIM))
        later({
            val deck = Anki.decks(a).firstOrNull { it.id == id }
            val card = if (deck == null) null else Anki.card(a, id)
            deck to card?.let { c ->
                var shut = false
                fun draw(name: String): Drawable? {
                    if (!images) return null
                    val b = Anki.media(a, name)
                    if (b == null) { if (!Shell.ready()) shut = true; return null }
                    return scaled(b, wide)
                }
                fun part(html: String) = Part(CardText.show(html, if (images) "[picture]" else "", 12 * resources.displayMetrics.scaledDensity, ::draw), CardText.sounds(html))
                val q = part(Sizes.mark(c.question, c.css))
                Shown(c, q, CardText.parts(Sizes.mark(c.answer, c.css)).map(::part).filter { it.text.isNotEmpty() || it.sounds.isNotEmpty() }, shut || CardText.sounds(c.answer + c.question).any(Anki::shut))
            }
        }) { (deck, s) ->
            if (deck == null) { store.deck = 0; pick(); return@later }
            if (s == null || s.card.note != shown?.card?.note || s.card.ord != shown?.card?.ord) { turned = false; since = SystemClock.elapsedRealtime(); sounds.stop(); if (acted && s != null) auto(s.question.sounds) }
            acted = false; shown = s; draw(deck, note)
        }
    }

    private fun room() = (width - paddingLeft - paddingRight).takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - a.dp(56))

    /** The largest size, up to twice the normal one, at which the words take no more than about three large lines and none is cut in half. */
    private fun fit(t: android.widget.TextView, wide: Int) {
        val s = t.text; val spanned = s as? Spanned
        val pictures = spanned?.getSpans(0, s.length, android.text.style.ImageSpan::class.java)?.sumOf { it.drawable.bounds.height() } ?: 0
        // Japanese and Chinese may start a new line anywhere, so only other words have to fit whole.
        val words = Regex("\\S+").findAll(s).filter { w -> w.value.none { it.code >= 0x2E80 } }.map { it.range }.toList()
        for (size in SMALL * 2 downTo SMALL) {
            t.textSize = size.toFloat()
            if (size == SMALL) return
            val high = android.text.StaticLayout.Builder.obtain(s, 0, s.length, t.paint, wide).build().height - pictures
            if (high <= SMALL * 2 * 3.6f * resources.displayMetrics.scaledDensity && words.all { android.text.Layout.getDesiredWidth(s, it.first, it.last + 1, t.paint) <= wide }) return
        }
    }

    private fun centred(t: android.widget.TextView) = t.apply { gravity = Gravity.CENTER_HORIZONTAL }

    private fun scaled(b: ByteArray, wide: Int): Drawable? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val scale = minOf(resources.displayMetrics.density, wide / o.outWidth.toFloat(), a.dp(280) / o.outHeight.toFloat())
        o.inJustDecodeBounds = false; o.inSampleSize = 1
        while (scale * o.inSampleSize * 2 <= 1) o.inSampleSize *= 2
        val m = BitmapFactory.decodeByteArray(b, 0, b.size, o) ?: return null
        val w = (o.outWidth * o.inSampleSize * scale).toInt().coerceAtLeast(1); val h = (o.outHeight * o.inSampleSize * scale).toInt().coerceAtLeast(1)
        return BitmapDrawable(resources, m).apply { setBounds(0, 0, w, h) }
    }

    private fun draw(deck: Deck, note: String?) {
        removeAllViews()
        // On two lines, so that a long name can't push the counts off the side.
        addView(a.column().apply {
            minimumHeight = a.dp(44); setPadding(0, a.dp(4), 0, a.dp(4)); background = pressable(); contentDescription = "${deck.name}, change deck"; setOnClickListener { pick() }
            addView(centred(a.text(deck.name.substringAfterLast("::")))); addView(centred(a.text("${deck.new} new, ${deck.learning} learning, ${deck.due} due", DIM, 13f)))
        })
        note?.let { addView(centred(a.text(it, WARN))) }
        val s = shown
        if (s == null) { waiting = true; addView(centred(a.text("Nothing left to study in this deck for now.")).apply { setPadding(0, a.dp(8), 0, a.dp(8)) }); return }
        fun outlined(b: android.widget.TextView) = b.apply { background = android.graphics.drawable.LayerDrawable(arrayOf(pressable(), a.outline())); textSize = 13f }
        fun part(p: Part) {
            if (p.text.isNotEmpty()) addView(centred(a.text(p.text)).apply { fit(this, room()); setPadding(0, a.dp(8), 0, a.dp(8)); setOnClickListener { turn(deck) } })
            p.sounds.withIndex().chunked(4).forEach { l -> addView(LinearLayout(a).apply { gravity = Gravity.CENTER; l.forEach { (i, n) ->
                addView(outlined(a.button(if (p.sounds.size > 1) "play ${i + 1}" else "play") { sounds.play(listOf(n)) }).apply { minWidth = a.dp(76) }, LayoutParams(WRAP, WRAP).apply { marginStart = a.dp(3); marginEnd = a.dp(3); topMargin = a.dp(4); bottomMargin = a.dp(6) })
            } }) }
        }
        if (!turned) part(s.question)
        else s.answer.forEachIndexed { i, t -> if (i > 0) addView(a.line()); part(t) }
        if (s.shut) addView(a.row("pictures and sounds need Shizuku", "allow", indent = 0) { a.allowShell { refresh() } })
        val keys = LinearLayout(a)
        fun key(t: String, tap: () -> Unit) = keys.addView(outlined(a.button(t, tap = tap)).apply { gravity = Gravity.CENTER; minHeight = a.dp(52) }, LayoutParams(0, WRAP, 1f).apply { if (keys.childCount > 0) marginStart = a.dp(6) })
        if (!turned) key("show answer") { turn(deck) }
        else listOf("again", "hard", "good", "easy").forEachIndexed { i, n -> key(n + s.card.waits.getOrNull(i)?.let { "\n$it" }.orEmpty()) { grade(s.card, i + 1) } }
        addView(keys, LayoutParams(MATCH, WRAP).apply { topMargin = a.dp(4); bottomMargin = a.dp(4) })
    }

    private fun auto(l: List<String>) { if (store.deckSounds && l.none(Anki::shut)) sounds.play(l) }

    private fun turn(deck: Deck) {
        val s = shown ?: return
        if (turned || sending) return
        turned = true; draw(deck, null); sounds.stop()
        // The question's own sounds were already heard, so only what the answer adds is played.
        auto(s.answer.flatMap { it.sounds } - s.question.sounds.toSet())
    }

    private fun grade(card: Card, n: Int) {
        if (sending) return
        sending = true; sounds.stop(); acted = true
        for (i in 0 until childCount) getChildAt(i).alpha = .5f
        val id = store.deck; val ms = (SystemClock.elapsedRealtime() - since).coerceIn(0, 60_000)
        later({ Anki.grade(a, id, card, n, ms) }) { ok ->
            sending = false; shown = null
            refresh(if (ok) null else "The card had changed in AnkiDroid, so that grade was not used.")
        }
    }
}
