package local.clilauncher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.math.BigDecimal

/** The cases in answers/, which CLI Desktop and CLI Keyboard have to pass too. */
@RunWith(RobolectricTestRunner::class)
class AnswersTest {
    private fun all(name: String) = JSONArray(File("../answers/$name.json").readText()).let { a -> assertTrue(a.length() > 5); List(a.length()) { a.getJSONObject(it) } }
    private fun JSONObject.text(k: String) = if (isNull(k)) null else getString(k)
    private fun check(name: String, f: (String) -> String?) = all(name).forEach { assertEquals(it.getString("ask"), it.text("answer"), f(it.getString("ask"))) }
    private fun plain(n: Any) = BigDecimal("$n").stripTrailingZeros().toPlainString()

    @Test fun sums() = check("sums", Calc::eval)
    @Test fun units() = check("units", Units::convert)
    @Test fun weights() = check("weights") { Plate.weigh(it) ?: Sections.weigh(it) }
    @Test fun threads() = check("threads") { q -> q.substringAfter(' ').let { if (q.startsWith("tap ")) Bolts.tap(it) else Bolts.bolt(it) } }
    @Test fun sizesInText() = all("sizes").forEach { c -> assertEquals(c.getString("ask"), c.getJSONArray("answer").let { a -> List(a.length()) { a.getString(it) } }, Units.common(c.getString("ask"))) }

    @Test fun everySection() = all("sections").forEach { val n = it.getString("name"); assertEquals("${plain(it.get("kg"))} kg/m ($n)", Sections.weigh(n)) }

    @Test fun everyBolt() = all("bolts").forEach { b ->
        val m = b.getString("size"); fun mm(k: String) = "${plain(b.get(k))} mm"
        assertEquals("$m x ${plain(b.get("pitch"))}: ${mm("drill")} drill", Bolts.tap(m))
        b.getJSONObject("fine").let { f -> f.keys().forEach { assertEquals("$m x $it: ${plain(f.get(it))} mm drill", Bolts.tap("${m}x$it")) } }
        val other = listOf("older", "structural").filter { b.has("$it spanner") }.joinToString(", ") { "$it ${mm("$it spanner")}" }
        assertEquals("$m: ${mm("spanner")} spanner" + (if (other.isEmpty()) "" else " ($other)") + ", ${mm("hole")} hole" + (if (b.has("structural hole") && mm("structural hole") != mm("hole")) " (structural ${mm("structural hole")})" else ""), Bolts.bolt(m))
    }

    @Test fun everyInchThread() = all("inch").forEach { b ->
        val s = b.getString("size"); val both = listOf("unc", "unf").map { "$s-${b.get(it)} ${it.uppercase()}: ${plain(b.get("$it drill"))} mm drill" }
        assertEquals(both[0], Bolts.tap("$s unc")); assertEquals(both[1], Bolts.tap("$s-${b.get("unf")}")); assertEquals(both.joinToString(", "), Bolts.tap(s + if ('#' in s || '/' in s) "" else " in"))
        val bolt = Bolts.bolt("$s unc")
        if (!b.has("spanner")) assertEquals(null, bolt)
        else assertTrue("$bolt", bolt!!.startsWith("$s in: ${b.getString("spanner")} in spanner" + (if (b.has("structural spanner")) " (structural ${b.getString("structural spanner")} in)" else "") + ", ${b.getString("hole")} in hole ("))
    }

    @Test fun commands() {
        assertEquals(Cmd.Say("242.4 kg (310UB40.4, 40.4 kg/m)"), Cmd.parse("310ub40.4 6m")); assertEquals(Cmd.Say("242.4 kg (310UB40.4, 40.4 kg/m)"), Cmd.parse("Weight 310UB40.4 6m"))
        assertEquals(Cmd.Say("M12 x 1.75: 10.2 mm drill"), Cmd.parse("Tap M12")); assertTrue(Cmd.parse("bolt m20") is Cmd.Say); assertEquals(Cmd.Say("1/2-13 UNC: 10.8 mm drill"), Cmd.parse("Tap 1/2 UNC")); assertEquals(Cmd.Say("#10-32 UNF: 4.1 mm drill"), Cmd.parse("tap #10-32"))
        assertEquals(Cmd.Usage(Cmd.TAP), Cmd.parse("tap")); assertEquals(Cmd.Usage(Cmd.TAP), Cmd.parse("tap m13")); assertEquals(Cmd.Usage(Cmd.BOLT), Cmd.parse("bolt")); assertEquals(Cmd.Usage(Cmd.PLATE), Cmd.parse("weight 310ub40.4 cheese"))
        assertEquals(Cmd.Open("2400x1200x6"), Cmd.parse("2400x1200x6"))
    }

    /** Pasted by mistake, a very long number must get no answer and not close the app. */
    @Test fun numbersTooLongToWorkWith() {
        val long = "9".repeat(400); val half = "9".repeat(200); val deep = "(".repeat(20_000)
        val asked = listOf("$long mm in", "-$long c f", "weight ${long}x1200x6", "weight ${half}x${half}x6", "weight 100x$long flat", "weight ${half}x$half flat", "weight ${long}x100x5 rhs", "weight ${long}x5 chs", "weight ${half}x${half}x5 ea",
            "310ub40.4 ${long}m", "310ub$long", "${long}ub40", "$long*2", long, deep + "1", deep + "1" + ")".repeat(20_000), "-".repeat(20_000) + "1", "tap m$long", "tap m12x$long", "tap $long-13", "bolt $long",
            "timer $long", "alarm $long", "alarm $long:30", "remind ${long}pm tea", "event $long jan tea", "task tea every $long days", "task tea $long/1", "transparency $long", "key $long torch", "text $long hi")
        val bad = asked.mapNotNull { q -> try { Cmd.parse(q); null } catch (e: Throwable) { "${q.replace(Regex("(.)\\1{20,}"), "$1..")}: ${e.javaClass.simpleName}" } }
        assertEquals("", bad.joinToString("\n"))
        assertEquals(listOf("25 mm = 0.98425 in"), Units.common("$long mm and 25 mm")); assertEquals(null, Units.convert("$long mm in")); assertEquals(null, Calc.eval(deep + "1" + ")".repeat(20_000)))
        assertEquals("7", Calc.eval("(".repeat(50) + "7" + ")".repeat(50)))
    }
}
