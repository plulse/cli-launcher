package local.clilauncher

import android.os.SystemClock
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// The street of folders: each folder on the phone is a building. Its own files are on the ground floor, each folder in it is a
// floor above, and the folders in those are rooms on that floor. Reading can be slow, so all of this runs in the background.

/** A folder as it was when it was first looked into. Hidden ones, whose names start with a dot, are left out. */
class Folder(val at: File, val up: Folder?) {
    val name get() = if (up == null) "~" else at.name
    private val inside by lazy { at.listFiles()?.filter { !it.name.startsWith(".") }?.partition { it.isDirectory } }
    /** Android shuts apps out of some, such as Android/data. */
    val locked get() = inside == null
    val dirs: List<Folder> by lazy { inside?.first.orEmpty().sortedBy { it.name.lowercase() }.map { Folder(it, this) } }
    /** The newest first, unless there are so many that asking each for its day takes long. */
    val files: List<File> by lazy { inside?.second.orEmpty().let { l -> if (l.size > 3000) l.sortedByDescending { it.name.lowercase() } else l.map { it to it.lastModified() }.sortedByDescending { it.second }.map { it.first } } }
    /** From the building down to this one. */
    val chain: List<Folder> get() = if (up == null) emptyList() else up.chain + this
    val path get() = "~" + chain.joinToString("") { "/" + it.name }
    override fun equals(other: Any?) = other is Folder && other.at == at
    override fun hashCode() = at.hashCode()

    /** The folder at the end of some names, or the first that isn't there. */
    fun find(names: List<String>): Pair<Folder, String?> {
        var n = this
        for (p in names) n = when (p) { "." -> n; ".." -> n.up ?: n; else -> n.dirs.let { l -> l.firstOrNull { it.name == p } ?: l.firstOrNull { it.name.equals(p, true) } ?: l.firstOrNull { it.name.startsWith(p, true) } } ?: return n to p }
        return n to null
    }
    fun to(f: File): Folder? { val base = at.path + "/"; return if (f == at) this else if (!f.path.startsWith(base)) null else find(f.path.removePrefix(base).split('/')).let { (n, no) -> n.takeIf { no == null } } }
}

/** The street, or one floor of the building [b]: 0 is the ground floor. [top] is the folder whose rooms are laid out. */
class FileArea(rooms: MutableList<Room>, things: MutableList<Thing>, at: Spot, val top: Folder, val b: Folder? = null, val i: Int = 0, streetX: Float = 0f, streetZ: Float = 0f) : Area(rooms, things, at, streetX, streetZ)

object Folders {
    private const val BUILDINGS = 60
    const val FLOORS = 12
    const val ROOMS = 40
    /** How many files stand in a room. The rest are in its cabinet. */
    const val SHOWN = 6
    /** Counting the rooms of a whole phone stops after this long. */
    private const val LONG = 2500L
    private val HALF = (PI / 2).toFloat()

    /** What a file looks like, and what it is called. */
    fun look(f: File) = when (f.extension.lowercase()) {
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp" -> "frame" to "picture"
        "pdf", "doc", "docx", "odt", "rtf", "epub" -> "page" to "document"
        "txt", "md", "log", "json", "xml", "html" -> "page" to "text"
        "xls", "xlsx", "ods", "csv" -> "page" to "spreadsheet"
        "mp3", "m4a", "flac", "ogg", "wav", "opus", "aac", "amr" -> "disc" to "sound"
        "mp4", "mkv", "mov", "webm", "avi", "3gp" -> "reel" to "video"
        "apk", "apks", "xapk" -> "crate" to "app"
        else -> "crate" to "file"
    }
    fun many(n: Int, w: String) = "$n $w${if (n == 1) "" else "s"}"

    /** The room for a folder and one for each folder in it, however deep, but no more than [most]. */
    private fun rooms(n: Folder, most: Int, until: Long): Int {
        var k = 0; val q = ArrayDeque(listOf(n))
        while (q.isNotEmpty() && k < most) { val f = q.removeFirst(); k++; if (k + q.size < most && SystemClock.uptimeMillis() < until) q += f.dirs }
        return k
    }

    fun city(root: Folder): FileArea {
        val until = SystemClock.uptimeMillis() + LONG; val l = root.dirs.take(BUILDINGS); val gap = 10.5f; val hz = max(1, ceil(l.size / 2f).toInt()) * gap / 2 + 5
        val things = l.mapIndexed { i, n ->
            val left = i % 2 == 0; val z = hz - 9.5f - i / 2 * gap; val floors = listOf(1) + n.dirs.take(FLOORS - 1).map { rooms(it, 7, until) }; val side = if (left) -1 else 1
            Thing("b$i", "city", "tower", "folder", n.name, side * 7.6f, z, side * HALF, 3).apply { tower = Tower(floors, min(8f, 5 + floors.max() * .45f), 6f, n.locked); sign = n.name.let { if (it.length > 16) it.take(15) + "…" else it }; folder = n; stand = -side * 1.6f to z + 2.2f; door = side * 4.1f to z }
        }.toMutableList()
        things += Thing("back", "city", "gate", "gate", "The way back to the palace", 0f, hz - .9f, PI.toFloat(), 3).apply { sign = "palace" }
        root.files.take(SHOWN).forEachIndexed { i, f -> things += file(f, "city", 2.6f, hz - 4 - i * 1.7f, 0f, 0f) }
        if (root.files.size > SHOWN || root.dirs.size > BUILDINGS) things += more(root, "city", -2.6f, hz - 4, 0f, 0f)
        return FileArea(mutableListOf(Room("city", 0, 0, "~", "open").apply { folder = root }), things, Spot(0f, hz - 2.6f), root, streetX = 12f, streetZ = hz)
    }

    private fun file(f: File, room: String, x: Float, z: Float, cx: Float, cz: Float) = look(f).first.let { s -> Thing("$room/${f.name}", room, s, "file", f.name, x, z, atan2(x - cx, cz - z), 3, img = if (s == "frame") FILE + f.path else "").apply { file = f } }
    private fun more(n: Folder, room: String, x: Float, z: Float, cx: Float, cz: Float) = Thing("$room/more", room, "cabinet", "more", "the rest of ${n.name}", x, z, atan2(x - cx, cz - z), 3).apply { folder = n }

    /** The floor a folder is on, laid out from the folder at the top of that floor, or from the folder itself if it lies too deep for that. */
    fun area(n: Folder): FileArea {
        val c = n.chain; if (c.isEmpty()) return city(n)
        val i = if (c.size > 1) c[0].dirs.indexOf(c[1]) + 1 else 0; val a = floor(c[0], i, c[min(1, c.size - 1)])
        return if (a.rooms.any { it.folder == n }) a else floor(c[0], i, n)
    }

    private val SPOTS = listOf(-3.6f to -3.6f, 3.6f to -3.6f, -3.6f to 3.6f, -1.95f to -3.7f, 1.95f to -3.7f, -3.6f to 1.95f, 3.6f to 1.95f)

    /** One floor of a building, as rooms on the same grid the palace uses. */
    fun floor(b: Folder, i: Int, top: Folder): FileArea {
        val id = "${b.name}/$i"; val rooms = ArrayList<Room>(); val things = ArrayList<Thing>(); val taken = hashSetOf(0 to 1); val left = HashSet<Folder>()
        fun add(n: Folder, gx: Int, gz: Int, name: String = n.name): Room {
            val paper = n.files.take(30).count { look(it).first == "page" } > min(30, n.files.size) / 2
            return Room("$id/${rooms.size}", gx, gz, name.lowercase().let { if (it.length > 18) it.take(17) + "…" else it }, if (paper) "shelves" else if (Plan3.style(n.name.lowercase()) == "beams") "beams" else "plain").also { it.folder = n; rooms += it; taken += gx to gz }
        }
        fun gaps(r: Room) = listOf(Way.N, Way.W, Way.E, Way.S).filter { (r.gx + it.dx to r.gz + it.dz) !in taken }.toMutableList()
        fun join(r: Room, d: Way, n: Folder, name: String = n.name): Room { val o = add(n, r.gx + d.dx, r.gz + d.dz, name); r.doors += d; o.doors += d.back; return o }
        val queue = ArrayDeque(listOf(add(top, 0, 0)))
        while (i > 0 && queue.isNotEmpty()) {
            val r = queue.removeFirst(); var from = r; val kids = ArrayDeque(r.folder!!.dirs)
            while (kids.isNotEmpty()) {
                if (rooms.size >= ROOMS) { left += r.folder!!; break }
                var g = gaps(from); if (g.isEmpty()) { from = rooms.first { gaps(it).isNotEmpty() }; g = gaps(from) }
                // With more folders than walls, the last wall leads on to a landing with walls of its own.
                if (kids.size > g.size) { val next = g.removeAt(0); for (d in g) queue += join(from, d, kids.removeFirst()); from = join(from, next, r.folder!!, r.name + " +"); from.landing = true }
                else for (d in g.take(kids.size)) queue += join(from, d, kids.removeFirst())
            }
        }
        for (r in rooms) {
            if (r.landing) continue
            val n = r.folder!!; val spots = SPOTS.map { r.x + it.first to r.z + it.second }
            n.files.take(SHOWN).forEachIndexed { k, f -> things += file(f, r.id, spots[k].first, spots[k].second, r.x, r.z) }
            if (n.files.size > SHOWN || n in left) things += more(n, r.id, spots[SHOWN].first, spots[SHOWN].second, r.x, r.z)
        }
        if (b.dirs.isNotEmpty()) things += Thing("$id/lift", rooms[0].id, "lift", "lift", "lift", 3.5f, 3.5f, atan2(3.5f, -3.5f), 3)
        if (i == 0) things += Thing("$id/out", rooms[0].id, "gate", "gate", "The way out", 0f, 4.3f, PI.toFloat(), 3).apply { sign = "street" }
        return FileArea(rooms, things, if (i > 0) Spot(1f, 2.4f) else Spot(0f, 2.6f), top, b, i)
    }

    /** In front of the name of a picture that is a file on the phone. */
    const val FILE = "file:"
}
