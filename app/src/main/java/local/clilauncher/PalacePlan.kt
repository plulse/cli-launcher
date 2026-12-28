package local.clilauncher

import org.json.JSONArray
import org.json.JSONObject
import java.util.EnumMap
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

// The plan of the palace: its rooms and things, how they are saved, and where you can walk. No Android in this file.
// One unit is about a metre. X runs east, Z runs south and Y runs up.

/** Half a room's width, from one room to the next, half a doorway, the top of a door, a room's height, your eyes, and the closest that is drawn. */
object Size { const val HALF = 5f; const val PITCH = 15f; const val DOOR = .95f; const val LINTEL = 3f; const val TOP = 4.2f; const val EYE = 1.6f; const val NEAR = .06f }

enum class Way(val dx: Int, val dz: Int, val says: String) {
    N(0, -1, "north"), E(1, 0, "east"), S(0, 1, "south"), W(-1, 0, "west");
    val key = name.lowercase()
    val back get() = entries[(ordinal + 2) % 4]
    /** Which way you look to face this wall. */
    val yaw get() = atan2(dx.toFloat(), -dz.toFloat())

    companion object {
        fun of(k: String) = entries.firstOrNull { it.key == k } ?: throw NotOurs("there is no wall $k")
        fun facing(yaw: Float) = entries[Math.floorMod((yaw / (PI / 2)).roundToInt(), 4)]
    }
}

/** A picture on a wall: [b] is how bright, [whole] shows all of it in place of filling the wall, [z] is its size in percent of the largest that fits, and [x] and [y] are its middle if it was moved. */
data class Hung(val src: String, val b: Int = 50, val whole: Boolean = false, val z: Int? = null, val x: Float? = null, val y: Float? = null, val more: JSONObject? = null)

class Room(val id: String, val gx: Int, val gz: Int, var name: String, val style: String, val doors: LinkedHashSet<Way> = LinkedHashSet(), val walls: EnumMap<Way, Hung> = EnumMap(Way::class.java), val more: JSONObject? = null) {
    val x get() = gx * Size.PITCH
    val z get() = gz * Size.PITCH
    val open get() = style == "open"
    /** The folder it stands for, and whether it only leads on to more rooms of the same one. */
    var folder: Folder? = null
    var landing = false
}

/** Something that stands in a room. [of] is the note or task it holds, from the launcher's own list, in place of words of its own. */
class Thing(val id: String, var room: String, val shape: String, var kind: String = "note", var text: String = "", var x: Float = 0f, var z: Float = 0f, var r: Float = 0f, var s: Int = 1, var k: Float = 1f,
            var mark: String = "", var img: String = "", var url: String = "", var of: String = "", val more: JSONObject? = null) {
    var born = 0L
    var held = false
    var sign = ""
    /** For a building: the windows on each floor, and how wide and deep it is. */
    var tower: Tower? = null
    /** Where to stand to open it, if that isn't simply in front. */
    var stand: Pair<Float, Float>? = null
    /** Walking here goes through it. */
    var door: Pair<Float, Float>? = null
    var folder: Folder? = null
    var file: java.io.File? = null
    val solid get() = tower != null
}
class Tower(val floors: List<Int>, val w: Float, val d: Float, val shut: Boolean) { var hw = d / 2; var hd = w / 2 }
class Spot(val x: Float, val z: Float, val yaw: Float = 0f)

/** A part of the world with its own rooms: the palace, the street of folders, or one floor of a building. */
open class Area(val rooms: MutableList<Room>, val things: MutableList<Thing>, var at: Spot, val streetX: Float = 0f, val streetZ: Float = 0f) {
    val street get() = streetX > 0
    fun room(id: String) = rooms.firstOrNull { it.id == id }
    fun beside(r: Room, d: Way) = rooms.firstOrNull { it.gx == r.gx + d.dx && it.gz == r.gz + d.dz }
}

/** What you built. [me] is where you left. [cut] are the repeating tasks whose plant was taken away. */
class World(rooms: MutableList<Room>, things: MutableList<Thing>, me: Spot, val cut: LinkedHashSet<String> = LinkedHashSet(), val more: JSONObject? = null) : Area(rooms, things, me) {
    val pictures get() = (rooms.flatMap { r -> r.walls.values.map { it.src } } + things.map { it.img }).filter { it.startsWith(PIC) }.toSet()

    fun write(): JSONObject {
        fun own(m: JSONObject?) = JSONObject(m?.toString() ?: "{}")
        return own(more).put("v", 2).put("me", JSONObject().put("x", num(at.x)).put("z", num(at.z)).put("yaw", num(at.yaw))).put("cut", JSONArray(cut))
            .put("rooms", JSONArray(rooms.map { r ->
                own(r.more).put("id", r.id).put("gx", r.gx).put("gz", r.gz).put("name", r.name).put("style", r.style).put("doors", JSONArray(r.doors.map { it.key })).apply {
                    if (r.walls.isNotEmpty()) put("walls", JSONObject().also { w -> r.walls.forEach { (d, p) -> w.put(d.key, own(p.more).put("src", p.src).put("b", p.b).put("fit", if (p.whole) "whole" else "fill").apply { p.z?.let { put("z", it) }; p.x?.let { put("x", num(it)) }; p.y?.let { put("y", num(it)) } }) } })
                }
            }))
            .put("items", JSONArray(things.map { t ->
                own(t.more).put("id", t.id).put("room", t.room).put("shape", t.shape).put("kind", t.kind).put("text", t.text).put("x", num(t.x)).put("z", num(t.z)).put("r", num(t.r)).put("s", t.s).apply {
                    if (t.k != 1f) put("k", num(t.k)); for ((k, v) in listOf("mark" to t.mark, "img" to t.img, "url" to t.url, "of" to t.of)) if (v.isNotEmpty()) put(k, v)
                    if (t.kind == "gate") put("to", "city").put("sign", "files"); if (t.kind == "streak") put("n", ((t.k - .35f) / .15f).roundToInt()); if (t.kind == "task") put("done", false)
                }
            }))
            // The browser's version needs its own list of tasks. The launcher's are in the notes file.
            .put("tasks", JSONArray())
    }

    companion object {
        /** In place of a picture, which is kept on its own. */
        const val PIC = "pic:"
        const val STYLES = "beams shelves open plain"
        private fun num(v: Float) = (v * 1000.0).let { Math.round(it) / 1000.0 }
        fun id() = UUID.randomUUID().toString().take(13)

        /** The first three rooms, for someone who starts here. */
        fun fresh() = World(mutableListOf(
            Room("r1", 0, 0, "workshop", "beams", linkedSetOf(Way.N, Way.E)), Room("r2", 1, 0, "library", "shelves", linkedSetOf(Way.W)), Room("r3", 0, -1, "garden", "open", linkedSetOf(Way.S))),
            mutableListOf(Thing("bench", "r1", "bench", "bench", "open tasks", 2.9f, -3.6f, -.25f, 3)), Spot(.3f, 3.6f, -.05f)).also { it.ready() }

        private val ROOM = setOf("id", "gx", "gz", "name", "style", "doors", "walls")
        private val THING = setOf("id", "room", "shape", "kind", "text", "x", "z", "r", "s", "k", "mark", "img", "url", "of", "to", "sign", "n", "done")
        private val ALL = setOf("v", "me", "cut", "rooms", "items", "tasks", "plain", "saved")
        private val WALL = setOf("src", "b", "fit", "z", "x", "y")
        /** What a newer version wrote, so that going back to an older one loses nothing. */
        private fun rest(o: JSONObject, known: Set<String>) = o.keys().asSequence().filter { it !in known }.toList().let { l -> if (l.isEmpty()) null else JSONObject().apply { l.forEach { put(it, o.get(it)) } } }

        /** Reads a palace and checks all of it. Throws if any part is not what it should be. [theirs] is true for one from the browser, whose tasks and plants were made up. */
        fun read(o: JSONObject, theirs: Boolean = false): World {
            fun need(ok: Boolean, what: String) { if (!ok) throw NotOurs(what) }
            fun JSONObject.number(k: String, from: Double, to: Double): Float { val v = getDouble(k); need(v in from..to, "$k is out of range"); return v.toFloat() }
            fun JSONObject.words(k: String, most: Int = 5000): String { val v = if (has(k)) get(k) else ""; need(v is String && v.length <= most, "$k is not text"); return v as String }
            fun pic(s: String): String { need(s == "" || s == "sample" || s == "hills" || Regex("pic:[0-9a-f]{8,64}").matches(s), "a picture is not one"); return s }
            fun list(k: String, most: Int) = o.getJSONArray(k).let { a -> need(a.length() <= most, "there are too many $k"); List(a.length()) { a.getJSONObject(it) } }
            val ids = HashSet<String>(); fun id(i: JSONObject) = i.words("id", 60).also { need(it.isNotEmpty() && ids.add(it), "two have the same id") }
            val rooms = list("rooms", 500).map { r ->
                val doors = r.getJSONArray("doors").let { a -> List(a.length()) { Way.of(a.getString(it)) } }; val style = r.words("style", 20); need(style in STYLES.split(' '), "there is no room like $style")
                Room(id(r), r.number("gx", -999.0, 999.0).toInt(), r.number("gz", -999.0, 999.0).toInt(), r.words("name", 40), style, LinkedHashSet(doors), more = rest(r, ROOM)).also { room ->
                    r.optJSONObject("walls")?.let { w -> for (k in w.keys()) w.getJSONObject(k).let { p ->
                        room.walls[Way.of(k)] = Hung(pic(p.words("src")).also { need(it.isNotEmpty(), "a picture is missing") }, p.number("b", 10.0, 100.0).toInt(), p.optString("fit") == "whole", if (p.has("z")) p.number("z", 20.0, 100.0).toInt() else null,
                            if (p.has("x")) p.number("x", -5.0, 5.0) else null, if (p.has("y")) p.number("y", 0.0, 4.2) else null, rest(p, WALL))
                    } }
                }
            }
            need(rooms.isNotEmpty(), "it has no rooms"); need(rooms.map { it.gx to it.gz }.toSet().size == rooms.size, "two rooms are in the same place")
            // A door has a room behind it, with a door back.
            for (r in rooms) for (d in r.doors) need(rooms.any { it.gx == r.gx + d.dx && it.gz == r.gz + d.dz && d.back in it.doors }, "a door leads nowhere")
            val things = list("items", 5000).mapNotNull { i ->
                val kind = i.words("kind", 20).ifEmpty { "note" }; val url = i.words("url"); need(url.isEmpty() || url.startsWith("https://"), "a link is not a web address")
                val room = i.words("room", 60); need(rooms.any { it.id == room }, "something is in no room")
                val shape = i.words("shape", 20); need(Regex("[a-z]{1,20}").matches(shape), "there is no shape like $shape")
                val t = Thing(id(i), room, shape, if (theirs && kind == "task") "note" else kind, i.words("text"), i.number("x", -1e5, 1e5), i.number("z", -1e5, 1e5), i.number("r", -100.0, 100.0), i.number("s", 0.0, 3.0).toInt(),
                    if (i.has("k")) i.number("k", .2, 3.0) else 1f, i.words("mark", 20), pic(i.words("img")), url, i.words("of", 60), rest(i, THING + if (theirs) setOf("due") else emptySet()))
                if (theirs && kind == "streak") null else t
            }
            val me = o.getJSONObject("me").let { Spot(it.number("x", -1e5, 1e5), it.number("z", -1e5, 1e5), it.number("yaw", -1e4, 1e4)) }
            val cut = o.optJSONArray("cut")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
            return World(rooms.toMutableList(), things.toMutableList(), me, LinkedHashSet(cut), rest(o, ALL)).also { it.ready() }
        }
    }

    /** Every palace has one bench for the open tasks and one gate to the folders. */
    private fun ready() {
        val r = rooms.first(); val plan = Plan3(this)
        if (things.none { it.kind == "gate" }) { val at = plan.spot(r, r.x - 4, r.z - 2.1f) ?: (r.x to r.z); things += Thing("gate", r.id, "gate", "gate", "The way to the files", at.first, at.second, (-PI / 2).toFloat(), 3) }
        things.filter { it.kind == "gate" }.forEach { it.sign = "files" }
        if (things.none { it.kind == "bench" }) plan.spot(r, r.x + 2.9f, r.z - 3.6f)?.let { things += Thing("bench", r.id, "bench", "bench", "open tasks", it.first, it.second, -.25f, 3) }
        if (Plan3(this).at(at.x, at.z) == null) at = Spot(r.x, r.z + 3)
    }
}

/** A doorway of a room or corridor: [nx] and [nz] point inwards, [ux] and [uz] along the wall. */
class Door(val way: Way?, val x: Float, val z: Float, val nx: Float, val nz: Float, val ux: Float, val uz: Float, val to: Room?) { var into: Space? = null }
/** Words painted over a door. */
class Sign(val words: String, val x: Float, val y: Float, val z: Float, val ux: Float, val uz: Float, val size: Float, val room: String)

/** A room or a corridor, as the lines it is drawn with. */
class Space(val id: String, val room: Room?, val x1: Float, val x2: Float, val z1: Float, val z2: Float, val open: Boolean = false) {
    val x = (x1 + x2) / 2; val z = (z1 + z2) / 2
    val doors = ArrayList<Door>()
    val signs = ArrayList<Sign>()
    /** Eight numbers for each line: both ends, how bright, and 1 if it is overhead and left out of the map. */
    var lines = FloatArray(1024); private set
    var used = 0; private set
    /** While it is being dug it grows out of a doorway. */
    var born = 0L; var fromX = 0f; var fromZ = 0f
    val hall get() = room == null

    /** Long lines are cut up, so that each piece can fade with its own distance. */
    fun add(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, b: Float, over: Boolean = false, piece: Float = 2.6f) {
        val n = max(1, ceil(hypot(hypot(x2 - x1, y2 - y1), z2 - z1) / piece).toInt())
        if (used + n * 8 > lines.size) lines = lines.copyOf(max(lines.size * 2, used + n * 8))
        for (i in 0 until n) { val p = i / n.toFloat(); val q = (i + 1) / n.toFloat()
            for (v in floatArrayOf(x1 + (x2 - x1) * p, y1 + (y2 - y1) * p, z1 + (z2 - z1) * p, x1 + (x2 - x1) * q, y1 + (y2 - y1) * q, z1 + (z2 - z1) * q, b, if (over) 1f else 0f)) lines[used++] = v }
    }
}

/** The same numbers every time for the same words, so books and grass stay where they are. */
class Dice(seed: String) {
    private var a = seed.fold(7) { n, c -> n * 31 + c.code }
    fun next(): Float { a += 0x6D2B79F5; var t = (a xor (a ushr 15)) * (1 or a); t = (t + (t xor (t ushr 7)) * (61 or t)) xor t; return ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296f }
}

/** An area as something to walk through and draw. */
class Plan3(val area: Area, before: Plan3? = null) {
    val spaces = ArrayList<Space>()

    init {
        if (area.street) street() else {
            val rooms = area.rooms.associateBy { it.gx to it.gz }
            area.rooms.forEach { spaces += lay(it, rooms) }
            for (a in spaces.toList()) for (d in listOf(Way.E, Way.S)) {
                val da = a.doors.firstOrNull { it.way == d } ?: continue; val b = of(da.to!!.id)!!; val db = b.doors.firstOrNull { it.way == d.back } ?: continue
                spaces += corridor(a, da, b, db, d == Way.E)
            }
        }
        before?.spaces?.forEach { o -> of(o.id)?.let { it.born = o.born; it.fromX = o.fromX; it.fromZ = o.fromZ } }
    }

    fun of(id: String) = spaces.firstOrNull { it.id == id }
    fun at(x: Float, z: Float, e: Float = .001f) = spaces.firstOrNull { x >= it.x1 - e && x <= it.x2 + e && z >= it.z1 - e && z <= it.z2 + e }

    private fun lay(r: Room, rooms: Map<Pair<Int, Int>, Room>): Space = with(Size) {
        val s = Space(r.id, r, r.x - HALF, r.x + HALF, r.z - HALF, r.z + HALF, r.open); val dice = Dice(r.id + r.style); val x0 = r.x; val z0 = r.z
        var i = -HALF; while (i <= HALF) { s.add(x0 + i, 0f, z0 - HALF, x0 + i, 0f, z0 + HALF, .34f); s.add(x0 - HALF, 0f, z0 + i, x0 + HALF, 0f, z0 + i, .34f); i += if (r.open) 2.5f else 1f }
        if (r.open) repeat(70) { val x = x0 + (dice.next() * 2 - 1) * (HALF - .2f); val z = z0 + (dice.next() * 2 - 1) * (HALF - .2f); val h = .08f + dice.next() * .2f; s.add(x, 0f, z, x - .05f, h, z, .6f); s.add(x, 0f, z, x + .06f, h * .8f, z + .03f, .6f) }
        for (d in Way.entries) {
            val ux = -d.dz.toFloat(); val uz = d.dx.toFloat() // Along the wall, left to right when you face it.
            fun on(k: Float, y: Float, k2: Float, y2: Float, b: Float, over: Boolean = false, inn: Float = 0f) { val w = HALF - inn; s.add(x0 + d.dx * w + ux * k, y, z0 + d.dz * w + uz * k, x0 + d.dx * w + ux * k2, y2, z0 + d.dz * w + uz * k2, b, over) }
            val door = if (d in r.doors) rooms[r.gx + d.dx to r.gz + d.dz] else null
            for ((a, b) in if (door != null) listOf(-HALF to -DOOR, DOOR to HALF) else listOf(-HALF to HALF)) {
                on(a, 0f, b, 0f, 1f)
                if (r.open) {
                    on(a, .55f, b, .55f, .7f); on(a, 1f, b, 1f, .8f); val n = ((b - a) / 1.3f).roundToInt(); for (k in 0..n) { val x = a + (b - a) * k / n; on(x, 0f, x, 1.15f, .7f) }
                } else if (r.style == "shelves") {
                    for ((p, q) in listOf(max(a, -HALF + .5f) to min(b, -1.3f), max(a, 1.3f) to min(b, HALF - .5f))) if (q > p) {
                        for (y in SHELVES) on(p, y, q, y, .75f, inn = .3f); on(p, 0f, p, 2.95f, .75f, inn = .3f); on(q, 0f, q, 2.95f, .75f, inn = .3f)
                        for (y in SHELVES.dropLast(1)) { var k = p + .1f; while (k < q - .3f) {
                            val w = .09f + dice.next() * .13f; val h = .38f + dice.next() * .22f; if (dice.next() < .16f) { k += .3f; continue }
                            on(k, y, k, y + h, .5f, inn = .3f); on(k, y + h, k + w, y + h, .5f, inn = .3f); on(k + w, y + h, k + w, y, .5f, inn = .3f); k += w
                        } }
                    }
                } else { var k = a + 1.25f; while (k < b - .3f) { on(k, 0f, k, TOP, .26f); k += 1.25f } }
            }
            if (!r.open) { on(-HALF, TOP, HALF, TOP, .9f, true); on(-HALF, 0f, -HALF, TOP, 1f) }
            if (door != null) {
                on(-DOOR, 0f, -DOOR, LINTEL, 1f); on(DOOR, 0f, DOOR, LINTEL, 1f); on(-DOOR, LINTEL, DOOR, LINTEL, 1f)
                s.doors += Door(d, x0 + d.dx * HALF, z0 + d.dz * HALF, -d.dx.toFloat(), -d.dz.toFloat(), ux, uz, door)
                s.signs += Sign(door.name, x0 + d.dx * (HALF - .02f), LINTEL + .22f, z0 + d.dz * (HALF - .02f), ux, uz, .34f, door.id)
            }
        }
        if (r.style == "beams") for (z in listOf(-3f, 0f, 3f)) {
            s.add(x0 - HALF, TOP - .55f, z0 + z, x0 + HALF, TOP - .55f, z0 + z, .6f, true); s.add(x0 - HALF, TOP, z0 + z, x0 + HALF, TOP, z0 + z, .6f, true)
            for (n in 0 until 10) s.add(x0 - HALF + n, TOP - if (n % 2 == 1) 0f else .55f, z0 + z, x0 - HALF + n + 1, TOP - if (n % 2 == 1) .55f else 0f, z0 + z, .5f, true)
        }
        if (r.style == "shelves") for (n in -4..4 step 2) s.add(x0 + n, TOP, z0 - HALF, x0 + n, TOP, z0 + HALF, .3f, true)
        s
    }

    private fun corridor(a: Space, da: Door, b: Space, db: Door, east: Boolean): Space = with(Size) {
        val s = if (east) Space("${a.id}-${b.id}", null, da.x, db.x, da.z - DOOR, da.z + DOOR) else Space("${a.id}-${b.id}", null, da.x - DOOR, da.x + DOOR, da.z, db.z)
        fun on(t: Float, k: Float, y: Float, t2: Float, k2: Float, y2: Float, b: Float, over: Boolean = false) = if (east) s.add(da.x + t, y, da.z + k, da.x + t2, y2, da.z + k2, b, over) else s.add(da.x + k, y, da.z + t, da.x + k2, y2, da.z + t2, b, over)
        val long = PITCH - 2 * HALF
        for (k in listOf(-DOOR, DOOR)) { on(0f, k, 0f, long, k, 0f, .9f); on(0f, k, LINTEL, long, k, LINTEL, .8f, true) }
        for (n in 1 until long.toInt()) { val t = n.toFloat(); on(t, -DOOR, 0f, t, DOOR, 0f, .5f); on(t, -DOOR, 0f, t, -DOOR, LINTEL, .45f); on(t, DOOR, 0f, t, DOOR, LINTEL, .45f); on(t, -DOOR, LINTEL, t, DOOR, LINTEL, .45f, true) }
        for ((door, sp) in listOf(da to a, db to b)) { door.into = s; s.doors += Door(null, door.x, door.z, -door.nx, -door.nz, door.ux, door.uz, null).also { it.into = sp } }
        s
    }

    /** The street of folders is one wide open space. */
    private fun street() {
        val r = area.rooms[0]; val hx = area.streetX; val hz = area.streetZ; val s = Space(r.id, r, -hx, hx, -hz, hz, true)
        fun add(x: Float, z: Float, x2: Float, z2: Float, b: Float) = s.add(x, 0f, z, x2, 0f, z2, b, piece = 4f)
        for (x in listOf(-hx, hx)) add(x, -hz, x, hz, .7f); for (z in listOf(-hz, hz)) add(-hx, z, hx, z, .7f); for (x in listOf(-3.4f, 3.4f)) add(x, -hz, x, hz, 1f)
        var z = -hz; while (z < hz) { add(0f, z + .4f, 0f, z + 1.4f, .8f); add(-hx, z, -3.4f, z, .3f); add(3.4f, z, hx, z, .3f); z += 2 }
        var x = 5.4f; while (x < hx) { add(x, -hz, x, hz, .26f); add(-x, -hz, -x, hz, .26f); x += 2 }
        spaces += s
    }

    // ---- walking

    private fun inTower(x: Float, z: Float) = area.things.any { val t = it.tower; t != null && abs(x - it.x) < t.hw + .4f && abs(z - it.z) < t.hd + .4f }
    fun free(x: Float, z: Float) = !inTower(x, z) && spaces.any { s ->
        val e = .4f; if (x >= s.x1 + e && x <= s.x2 - e && z >= s.z1 + e && z <= s.z2 - e) return@any true
        if (!s.hall) return@any false
        val ew = s.x2 - s.x1 > s.z2 - s.z1; val a = if (ew) .5f else -.3f; val b = if (ew) -.3f else .5f; x >= s.x1 - a && x <= s.x2 + a && z >= s.z1 - b && z <= s.z2 + b
    }

    /** Where a step ends: walls stop you, and things are walked around. */
    fun step(x0: Float, z0: Float, dx: Float, dz: Float): Pair<Float, Float> {
        var x = x0 + dx; var z = z0 + dz
        for (o in area.things) { if (o.solid || o.kind == "gate") continue; val d = hypot(x - o.x, z - o.z); val r = .95f; if (d < r && d > .001f) { val ax = (x - o.x) / d; val az = (z - o.z) / d; x = o.x + ax * r; z = o.z + az * r
            // Slide round it rather than stop dead.
            val side = sign(ax * dz - az * dx).let { if (it == 0f) 1f else it }; x += az * side * .03f; z -= ax * side * .03f } }
        val nx = if (free(x, z0)) x else x0
        return nx to if (free(nx, z)) z else z0
    }

    /** The doorways on the way to a room, as points, or null if there is no way. */
    fun route(x: Float, z: Float, to: String): List<Pair<Float, Float>>? {
        val from = at(x, z, .4f) ?: return null; val seen = HashMap<Space, Pair<Space, Door>?>(); seen[from] = null; val q = ArrayDeque(listOf(from))
        while (q.isNotEmpty()) { val s = q.removeFirst(); if (s.id == to) break; for (d in s.doors) { val n = d.into ?: continue; if (n !in seen) { seen[n] = s to d; q += n } } }
        val goal = of(to) ?: return null; if (goal !in seen) return null
        val out = ArrayDeque<Pair<Float, Float>>(); var k = seen[goal]
        while (k != null) { val d = k.second; out.addFirst(d.x - d.nx * .7f to d.z - d.nz * .7f); out.addFirst(d.x + d.nx * .7f to d.z + d.nz * .7f); k = seen[k.first] }
        return out
    }

    /** The free spot nearest to a point: inside the room, off the doorways, away from other things and from you. */
    fun spot(r: Room, x: Float, z: Float, skip: Thing? = null, me: Pair<Float, Float>? = null): Pair<Float, Float>? {
        var best: Pair<Float, Float>? = null; var least = Float.MAX_VALUE; val l = Size.HALF - .9f; val own = area.things.filter { it !== skip && it.room == r.id }
        var i = -l; while (i <= l) { var k = -l; while (k <= l) {
            val px = r.x + i; val pz = r.z + k; val d = hypot(px - x, pz - z)
            if (d < least && Way.entries.none { hypot(px - r.x - it.dx * Size.HALF, pz - r.z - it.dz * Size.HALF) < 1.9f } && own.none { hypot(it.x - px, it.z - pz) < 1.5f } && (me == null || hypot(me.first - px, me.second - pz) >= 1.7f)) { least = d; best = px to pz }
            k += .3f }; i += .3f }
        return best
    }

    companion object {
        private val SHELVES = listOf(.15f, .85f, 1.55f, 2.25f, 2.95f)
        /** Opens a wall of [r] into the room behind it, or into a new one. Gives back that room. */
        fun dig(a: Area, r: Room, d: Way, name: String, style: String): Room {
            val n = a.beside(r, d) ?: Room(World.id(), r.gx + d.dx, r.gz + d.dz, name, style).also { a.rooms += it }
            r.doors += d; n.doors += d.back; return n
        }
        /** What a room with such a name probably looks like. */
        fun style(name: String) = when { Regex("garden|yard|park|beach|roof|field|forest").containsMatchIn(name) -> "open"; Regex("library|study|archive|school").containsMatchIn(name) -> "shelves"; Regex("shop|shed|garage").containsMatchIn(name) -> "beams"; else -> "plain" }
        /** The shorter way round. */
        fun near(a: Float): Float { var v = a; while (v > PI) v -= (2 * PI).toFloat(); while (v < -PI) v += (2 * PI).toFloat(); return v }
        fun ahead(yaw: Float, by: Float) = sin(yaw) * by to -cos(yaw) * by
    }
}

/** Where a picture hangs on its wall: from [k1] to [k2] along it and [y1] to [y2] up it, and which part of the picture shows. */
class Place(val k1: Float, val k2: Float, val y1: Float, val y2: Float, val sx: Float, val sy: Float, val sw: Float, val sh: Float) {
    val mid get() = (k1 + k2) / 2; val high get() = (y1 + y2) / 2; val w get() = k2 - k1; val h get() = y2 - y1

    companion object {
        /** The scale at which all of a picture just fits its wall, or the part of the wall beside a door. */
        fun largest(w: Int, h: Int, door: Boolean) = min((if (door) Size.HALF - Size.DOOR - .7f else 2 * Size.HALF - 1.2f) / w, 3.9f / h)

        /** Keeps a picture on its wall, and to one side of a door or above it. */
        fun settle(k: Float, y: Float, w: Float, h: Float, door: Boolean): Pair<Float, Float> = with(Size) {
            fun keep(v: Float, a: Float, b: Float) = if (a > b) (a + b) / 2 else v.coerceIn(a, b)
            val g = .1f; val up = keep(y, h / 2 + g, TOP - h / 2 - g); var at = keep(k, w / 2 + g - HALF, HALF - w / 2 - g)
            if (door && abs(at) < w / 2 + DOOR + g && up - h / 2 < LINTEL + g) at = (if (at > 0) 1 else -1) * keep(abs(at), DOOR + g + w / 2, HALF - g - w / 2)
            at to up
        }

        fun of(p: Hung, w: Int, h: Int, door: Boolean): Place = with(Size) {
            if (!p.whole) { val a = 2 * HALF / TOP; val sw = min(w.toFloat(), h * a); val sh = sw / a; return Place(-HALF, HALF, 0f, TOP, (w - sw) / 2, (h - sh) / 2, sw, sh) }
            val most = largest(w, h, door); val k = p.z?.let { most * it / 100 } ?: min(most, 2.9f / h); val pw = w * k; val ph = h * k
            val (mid, y) = settle(p.x ?: if (door) -(HALF + DOOR) / 2 else 0f, p.y ?: (1.95f + .15f * ph / 3.9f), pw, ph, door)
            Place(mid - pw / 2, mid + pw / 2, y - ph / 2, y + ph / 2, 0f, 0f, w.toFloat(), h.toFloat())
        }
    }
}
