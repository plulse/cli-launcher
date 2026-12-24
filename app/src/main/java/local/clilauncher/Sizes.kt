package local.clilauncher

import android.text.TextPaint
import android.text.style.MetricAffectingSpan

/** Text at [part] of the size around it, but never below [least] pixels. */
class Sized(val part: Float, private val least: Float) : MetricAffectingSpan() {
    override fun updateMeasureState(p: TextPaint) { p.textSize = maxOf(p.textSize * part, minOf(least, p.textSize)) }
    override fun updateDrawState(p: TextPaint) = updateMeasureState(p)
}

/**
 * Finds how large each part of a card is meant to be, from sizes on the tags and in the card's style sheet.
 * It understands plain rules, such as .word { font-size: 50px }, and leaves out anything cleverer.
 */
object Sizes {
    /** Letters from here on, which mean nothing in any language, say "this many pixels from here". */
    private const val MARK = 0xE100
    private const val MOST = 0x3FF
    private const val PLAIN = 16f
    private class Spot(val tag: String, val id: String, val classes: Set<String>, val px: Float)
    private class Rule(val steps: List<String>, val size: String, val weight: Int)

    private val ALL = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val PIECE = Regex("<!--.*?-->|<(style|script)\\b.*?</\\1>|</?[a-z][^>]*>|[^<]+|<", ALL)
    private val SIZE = Regex("(?:^|[;{\\s])font-size\\s*:\\s*([^;}!]+)", ALL)
    private val EMPTY = setOf("br", "img", "hr", "input", "wbr", "source", "col", "link", "meta")
    private val HEADS = mapOf("h1" to 2f, "h2" to 1.5f, "h3" to 1.17f, "h4" to 1f, "h5" to .83f, "h6" to .67f, "big" to 1.2f, "small" to .83f, "sup" to .83f, "sub" to .83f)
    private val WORDS = mapOf("xx-small" to 9f, "x-small" to 10f, "small" to 13f, "medium" to 16f, "large" to 18f, "x-large" to 24f, "xx-large" to 32f)
    private val FONT = listOf(10f, 13f, 16f, 18f, 24f, 32f, 48f)
    /** AnkiDroid gives the whole page these names. */
    private val PAGE = setOf("card", "mobile", "android")

    private fun attribute(tag: String, name: String) = Regex("\\s$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", ALL).find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }.orEmpty()

    private fun pixels(s: String, around: Float): Float? {
        val v = s.trim().lowercase()
        WORDS[v]?.let { return it }
        if (v == "smaller") return around * .83f
        if (v == "larger") return around * 1.2f
        val m = Regex("([\\d.]+)\\s*(px|pt|rem|em|%)").matchEntire(v) ?: return null
        val n = m.groupValues[1].toFloatOrNull() ?: return null
        return when (m.groupValues[2]) { "px" -> n; "pt" -> n * 4 / 3; "rem" -> n * PLAIN; "em" -> n * around; else -> n * around / 100 }
    }

    private fun rules(css: String): List<Rule> {
        // Blocks inside others are for special screens, so they are dropped with what holds them.
        val flat = css.replace(Regex("/\\*.*?\\*/", ALL), "").replace(Regex("@[^{;]*\\{(?:[^{}]*\\{[^{}]*\\})*[^{}]*\\}"), "").replace(Regex("@[^;{]*;"), "")
        return Regex("([^{}]+)\\{([^{}]*)\\}").findAll(flat).flatMap { m ->
            val size = SIZE.findAll(m.groupValues[2]).lastOrNull()?.groupValues?.get(1) ?: return@flatMap emptySequence()
            m.groupValues[1].split(',').asSequence().map { it.trim() }.filter { it.isNotEmpty() && it.none { c -> c in ":[*+~" } }.map { s ->
                Rule(s.replace(">", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }, size, s.count { it == '#' } * 100 + s.count { it == '.' } * 10 + 1)
            }
        }.toList().sortedBy { it.weight }
    }

    private fun Spot.fits(step: String): Boolean = Regex("([.#]?)([\\w-]+)").findAll(step).all { m -> val n = m.groupValues[2]; when (m.groupValues[1]) { "." -> n in classes; "#" -> n == id; else -> n.equals(tag, true) } }

    private fun size(rules: List<Rule>, up: List<Spot>, me: Spot): Float? = rules.lastOrNull { r ->
        if (!me.fits(r.steps.last())) return@lastOrNull false
        var at = up.size - 1
        r.steps.dropLast(1).asReversed().all { step -> while (at >= 0 && !up[at].fits(step)) at--; at-- >= 0 }
    }?.let { pixels(it.size, me.px) }

    /** Puts a mark in front of the words wherever the size changes, and again after the line above the answer, where the card is cut in two. */
    fun mark(html: String, css: String): String {
        val rules = runCatching { rules(css) }.getOrDefault(emptyList())
        val page = Spot("body", "", PAGE, PLAIN)
        val open = arrayListOf(Spot("body", "", PAGE, size(rules, emptyList(), page) ?: 20f))
        val out = StringBuilder(); var last = -1
        for (piece in PIECE.findAll(html)) {
            val s = piece.value
            if (!s.startsWith("<") || s == "<") {
                val i = s.indexOfFirst { !it.isWhitespace() }; val px = open.last().px.toInt().coerceIn(1, MOST)
                // A reading's own size comes from the word below it.
                if (i < 0 || px == last || open.any { it.tag == "rt" || it.tag == "rp" }) out.append(s) else { out.append(s, 0, i).append((MARK + px).toChar()).append(s, i, s.length); last = px }
                continue
            }
            out.append(s)
            val name = Regex("^</?([a-z][a-z0-9]*)", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.lowercase() ?: continue
            if (name == "hr") last = -1
            if (name in EMPTY || name == "style" || name == "script" || s.endsWith("/>")) continue
            if (s.startsWith("</")) { val i = open.indexOfLast { it.tag == name }; if (i > 0) while (open.size > i) open.removeLast(); continue }
            val around = open.last().px
            val me = Spot(name, attribute(s, "id"), attribute(s, "class").split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet(), around)
            val px = SIZE.find(attribute(s, "style"))?.let { pixels(it.groupValues[1], around) } ?: size(rules, open, me)
                ?: (if (name == "font") attribute(s, "size").toIntOrNull()?.let { FONT.getOrNull(it - 1) } else null) ?: HEADS[name]?.let { it * around } ?: around
            open += Spot(name, me.id, me.classes, px)
        }
        return out.toString()
    }

    /** Takes the marks out again and sizes the text, with the largest part of it at full size. */
    fun apply(s: android.text.SpannableStringBuilder, least: Float) {
        val runs = ArrayList<Pair<Int, Int>>(); var i = 0
        while (i < s.length) { val k = s[i].code - MARK; if (k in 1..MOST) { runs += i to k; s.delete(i, i + 1) } else i++ }
        if (runs.isEmpty()) return
        // Android's own guesses for headings and the like are replaced.
        s.getSpans(0, s.length, android.text.style.RelativeSizeSpan::class.java).forEach { s.removeSpan(it) }
        val used = runs.mapIndexed { n, (from, px) -> Triple(from, runs.getOrNull(n + 1)?.first ?: s.length, px) }.filter { (a, b, _) -> (a until b).any { !s[it].isWhitespace() } }
        val most = used.maxOfOrNull { it.third } ?: return
        used.filter { it.third < most }.forEach { (a, b, px) -> s.setSpan(Sized(px.toFloat() / most, least), a, b, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
}
