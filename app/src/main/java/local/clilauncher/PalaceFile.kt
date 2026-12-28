package local.clilauncher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The palace on this phone, apart from the notes: one small file for the rooms and things, and one for each picture, named after
 * what is in it. A file for elsewhere has the pictures inside, in the same form the browser's version of the palace reads.
 */
object PalaceFile {
    const val NAME = "cli-palace.json"
    const val BIGGEST = 40_000_000L
    private const val DATA = "data:image/"
    private val work = Executors.newSingleThreadExecutor()

    fun folder(c: Context) = File(c.filesDir, "palace").apply { mkdirs() }
    private fun own(c: Context) = File(folder(c), "palace.json")
    private fun old(c: Context) = File(folder(c), "palace.old.json")
    fun picture(c: Context, src: String) = File(folder(c), src.removePrefix(World.PIC))

    /** Null if there is none yet. Throws if it can't be read, and then it must be left alone. */
    fun load(c: Context): World? { val f = own(c); return if (f.exists()) World.read(JSONObject(f.readText())) else null }

    /** The file is written beside the old one and then takes its place, so half a palace is never kept. */
    fun save(c: Context, w: World) { val s = w.write().toString(); val app = c.applicationContext; work.execute { put(own(app), s) } }
    private fun put(f: File, s: String) { val part = File(f.path + ".part"); part.outputStream().use { it.write(s.toByteArray()); it.fd.sync() }; check(part.renameTo(f)) }
    /** Waits for what is still being written. For tests, and before the file for elsewhere is made. */
    fun finish() { work.submit {}.get() }

    /** Keeps the palace that is about to be replaced. */
    fun keep(c: Context, w: World) { val s = w.write().toString(); val app = c.applicationContext; work.execute { put(old(app), s) } }
    /** Sets aside a palace that can't be read, so that a new one can start. */
    fun aside(c: Context) { own(c).renameTo(File(folder(c), "palace.broken.json")) }

    /** Takes away pictures that nothing shows any more. */
    fun sweep(c: Context, w: World) {
        val app = c.applicationContext; val used = w.pictures.map { it.removePrefix(World.PIC) }.toSet(); val before = System.currentTimeMillis() - 24 * 60 * 60_000L
        work.execute {
            val also = listOf(old(app), File(folder(app), "palace.broken.json")).filter { it.exists() }.joinToString("") { it.readText() }
            folder(app).listFiles()?.filter { PICTURE.matches(it.name) && it.name !in used && it.lastModified() < before && it.name !in also }?.forEach { it.delete() }
        }
    }
    private val PICTURE = Regex("[0-9a-f]{32}")

    fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Keeps a picture, and gives back its name. */
    fun add(c: Context, b: ByteArray): String {
        val name = hash(b).take(32); val f = File(folder(c), name)
        if (!f.exists()) { val part = File(folder(c), "$name.part"); part.writeBytes(b); check(part.renameTo(f)) } else f.setLastModified(System.currentTimeMillis())
        return World.PIC + name
    }
    fun add(c: Context, b: Bitmap, photo: Boolean) = add(c, ByteArrayOutputStream().also { b.compress(if (photo) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 80, it) }.toByteArray())

    // ---- the file for elsewhere

    /** Writes it bit by bit, because all pictures at once could be more than an app may hold. */
    fun export(c: Context, palace: JSONObject, saved: Long, to: OutputStream) {
        val w = JsonWriter(to.bufferedWriter())
        fun put(v: Any?) { when (v) {
            is JSONObject -> { w.beginObject(); for (k in v.keys()) { w.name(k); put(v.get(k)) }; w.endObject() }
            is JSONArray -> { w.beginArray(); for (i in 0 until v.length()) put(v.get(i)); w.endArray() }
            is String -> if (v.startsWith(World.PIC) && PICTURE.matches(v.removePrefix(World.PIC))) { val b = picture(c, v).readBytes(); w.value("$DATA${if (b[0] == 0xFF.toByte()) "jpeg" else "png"};base64," + Base64.getEncoder().encodeToString(b)) } else w.value(v)
            is Number -> w.value(v); is Boolean -> w.value(v); else -> w.nullValue()
        } }
        w.beginObject(); w.name("app").value("cli-palace"); w.name("version").value(1); w.name("by").value("cli-launcher"); w.name("saved").value(saved); w.name("palace"); put(palace); w.endObject(); w.flush()
    }

    class Read(val saved: Long, val palace: World, val theirs: Boolean)

    /** Reads such a file and checks all of it. Its pictures are kept at once, which harms nothing if it isn't used in the end. */
    fun import(c: Context, from: InputStream): Read {
        val all = try { value(c, JsonReader(from.bufferedReader()), 0) as? JSONObject } catch (e: NotOurs) { throw e } catch (e: Exception) { throw NotOurs("it is damaged, or not a palace file") } ?: throw NotOurs("that is not a palace file")
        if (all.optString("app") != "cli-palace") throw NotOurs("that is not a palace file"); if (all.optInt("version") != 1) throw NotOurs("that file is from a newer version")
        return try { val theirs = all.optString("by") != "cli-launcher"; Read(all.getLong("saved"), World.read(all.getJSONObject("palace"), theirs), theirs) } catch (e: NotOurs) { throw e } catch (e: Exception) { throw NotOurs("part of it is missing") }
    }
    private fun value(c: Context, r: JsonReader, deep: Int): Any {
        if (deep > 20) throw NotOurs("it is damaged")
        return when (r.peek()) {
            JsonToken.BEGIN_OBJECT -> JSONObject().also { o -> r.beginObject(); while (r.hasNext()) o.put(r.nextName(), value(c, r, deep + 1)); r.endObject() }
            JsonToken.BEGIN_ARRAY -> JSONArray().also { a -> r.beginArray(); while (r.hasNext()) a.put(value(c, r, deep + 1)); r.endArray() }
            JsonToken.STRING -> r.nextString().let { if (it.startsWith(DATA)) add(c, image(it)) else it }
            JsonToken.NUMBER -> r.nextString().let { s -> s.toLongOrNull() ?: s.toDouble() }
            JsonToken.BOOLEAN -> r.nextBoolean()
            else -> { r.skipValue(); JSONObject.NULL }
        }
    }
    private fun image(s: String): ByteArray {
        val b = Regex("^data:image/(png|jpeg);base64,").find(s)?.let { runCatching { Base64.getDecoder().decode(s.substring(it.range.last + 1)) }.getOrNull() } ?: throw NotOurs("a picture is damaged")
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth !in 1..2048 || o.outHeight !in 1..2048) throw NotOurs("a picture is damaged"); return b
    }

    /** Such as: 4 rooms, 12 things, 3 pictures. */
    fun inside(w: World) = listOf(Folders.many(w.rooms.size, "room"), Folders.many(w.things.count { it.kind !in listOf("gate", "bench") }, "thing"), Folders.many(w.rooms.sumOf { it.walls.size } + w.things.count { it.img.isNotEmpty() }, "picture")).joinToString(", ")
    fun date(ms: Long): String = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()).format(Date(ms)).lowercase()
    fun size(n: Long) = if (n < 1_000_000) "${maxOf(1, n / 1000)} KB" else "%.1f MB".format(n / 1e6)
}

/**
 * Keeps a copy of the palace in one file the user picked, usually in a cloud drive's app. Unlike the notes it only goes one way:
 * the phone's palace is the real one. So the file is only written over if it is empty or was written by this phone. As with the notes,
 * it counts as saved once a later look at the file finds it there.
 */
object PalaceSync {
    private const val CONFIRM = 20_000L
    private const val TOO_LONG = 60_000L
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private var busy = false; private var again = false; private var writes = 0; private var last = 0L
    private var due: Runnable? = null
    private val finished = ArrayList<() -> Unit>()
    var watch: (() -> Unit)? = null

    /** [over] writes over whatever palace is in the file. */
    fun use(c: Context, uri: Uri, over: Boolean = false) {
        val s = Store(c); c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (s.palaceFile != uri.toString()) forget(c)
        s.palaceName = runCatching { c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: "palace file"
        s.palaceFile = uri.toString(); s.palaceDirty = true; writes = 0; Sync.hourly(c); check(c, over)
    }
    /** Stops using the file. It stays where it is. */
    fun forget(c: Context) {
        val s = Store(c); if (s.palaceFile.isNotEmpty()) runCatching { c.contentResolver.releasePersistableUriPermission(Uri.parse(s.palaceFile), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        s.palaceFile = ""; s.palaceError = ""; s.palaceSaved = 0; s.palaceDirty = false; s.palaceOther = false; s.palaceWrote = emptyList(); wait(null); Sync.hourly(c)
    }

    /** Something other than where you stand has changed. It is written once you leave. */
    fun changed(c: Context) { val s = Store(c); s.palaceChanged = System.currentTimeMillis(); if (s.palaceFile.isNotEmpty()) s.palaceDirty = true }
    /** You left the palace or the launcher, or came back to the home screen, or an hour has passed. */
    fun save(c: Context) { val s = Store(c); if (s.palaceFile.isNotEmpty() && s.palaceDirty && !s.palaceOther && !busy && due == null) { writes = 0; check(c) } }
    fun retry(c: Context) { if (SystemClock.elapsedRealtime() - last > 60_000) save(c) }
    /** For the hourly job. False if there is nothing to do. */
    fun quietly(c: Context, then: () -> Unit): Boolean { val s = Store(c); if (s.palaceFile.isEmpty() || !s.palaceDirty || s.palaceOther) return false; finished += then; if (!busy) { writes = 0; check(c) }; return true }

    fun status(c: Context): String? { val s = Store(c); return when {
        s.palaceFile.isEmpty() -> null
        busy -> "checking ${s.palaceName}..."
        s.palaceOther -> "${s.palaceName} holds a different palace. Nothing was written to it"
        s.palaceError.isNotEmpty() -> "not saved to ${s.palaceName}: ${s.palaceError}. Everything is still on this phone"
        s.palaceDirty -> if (due != null) "written to ${s.palaceName}, checking it soon" else "waiting to be saved to ${s.palaceName}. That happens when you leave"
        else -> "${s.palaceName} saved, checked ${PalaceFile.date(s.palaceSaved)}"
    } }

    private class Found(val hash: String, val what: Int)
    private const val EMPTY = 0; private const val PALACE = 1; private const val OTHER = 2

    fun check(c: Context, over: Boolean = false) {
        val app = c.applicationContext; val s = Store(app); val file = s.palaceFile; if (file.isEmpty()) return
        wait(null); if (busy) { again = true; return }
        busy = true; last = SystemClock.elapsedRealtime(); watch?.invoke(); val uri = Uri.parse(file); val wrote = s.palaceWrote; val changed = s.palaceChanged; val confirming = writes > 0
        inBackground({
            val found = look(app, uri, wrote)
            // Once it is seen in the file, what was written counts as saved, unless something changed since.
            if (confirming && found.hash == wrote.lastOrNull()) return@inBackground SAVED
            if (found.hash !in wrote && !over) { if (found.what == PALACE) return@inBackground DIFFERENT; if (found.what == OTHER) throw NotOurs("that file is something else, so it was left alone") }
            if (writes >= 3) throw NotOurs("the file did not keep the palace")
            PalaceFile.finish(); val own = PalaceFile.load(app) ?: return@inBackground SAVED; val copy = File(app.cacheDir, "palace-copy.json")
            try {
                copy.outputStream().use { PalaceFile.export(app, own.write(), changed, it) }
                if (copy.length() > PalaceFile.BIGGEST) throw NotOurs("it is too big, ${PalaceFile.size(copy.length())}")
                val h = hash(copy.inputStream()); if (h == found.hash) return@inBackground SAVED
                // Known before it is written, so a write that is cut off can't lock the phone out of its own file.
                s.palaceWrote = (wrote - h + h).takeLast(8)
                open(app, uri, "wt") { d -> ParcelFileDescriptor.AutoCloseOutputStream(d).use { o -> copy.inputStream().use { it.copyTo(o) } } }
            } finally { copy.delete() }
            WRITTEN
        }) { got ->
            if (s.palaceFile == file) got.fold({ r ->
                s.palaceError = ""; s.palaceOther = r == DIFFERENT
                if (r == SAVED) { s.palaceSaved = System.currentTimeMillis(); writes = 0; if (s.palaceChanged <= (if (confirming) wroteAt else changed)) s.palaceDirty = false else again = true }
                if (r == WRITTEN) { writes++; wroteAt = changed; if (!again) later(app, CONFIRM * writes) }
            }) { e -> writes = 0; s.palaceError = when (e) { is NotOurs -> e.message!!; is SecurityException -> "choose the file again"; is org.json.JSONException -> "the palace on this phone could not be read"; else -> "the file could not be reached" } }
            busy = false; if (again) { again = false; later(app, 1500) }; watch?.invoke(); finished.toList().also { finished.clear() }.forEach { it() }
        }
    }
    private var wroteAt = 0L
    private const val SAVED = 0; private const val WRITTEN = 1; private const val DIFFERENT = 2

    /** What is in the file now. Half of a palace counts as empty, because the phone has a whole one. */
    private fun look(c: Context, uri: Uri, wrote: List<String>): Found {
        val part = File(c.cacheDir, "palace-seen.json")
        try {
            open(c, uri, "r") { d -> ParcelFileDescriptor.AutoCloseInputStream(d).use { i -> part.outputStream().use { o -> val b = ByteArray(65536); var n = 0L; while (true) { val k = i.read(b); if (k < 0) break; n += k; if (n > PalaceFile.BIGGEST) throw NotOurs("that file is something else, so it was left alone"); o.write(b, 0, k) } } } }
            val h = hash(part.inputStream()); if (h in wrote) return Found(h, PALACE)
            val start = part.inputStream().use { it.readNBytes(200) }.decodeToString(); if (start.isBlank() && part.length() < 200) return Found(h, EMPTY)
            if (!Regex("^\\s*\\{\\s*\"app\"\\s*:\\s*\"cli-palace\"").containsMatchIn(start)) return Found(h, OTHER)
            val whole = runCatching { JsonReader(part.bufferedReader()).use { it.skipValue(); true } }.getOrDefault(false)
            return Found(h, if (whole) PALACE else EMPTY)
        } finally { part.delete() }
    }
    /** Reads a palace out of a file the user picked, or out of the one that is kept up to date. */
    fun read(c: Context, uri: Uri): PalaceFile.Read = open(c, uri, "r") { d -> if (d.statSize > PalaceFile.BIGGEST) throw NotOurs("that is not a palace file"); ParcelFileDescriptor.AutoCloseInputStream(d).use { PalaceFile.import(c, it) } }

    private fun hash(i: InputStream): String { val d = MessageDigest.getInstance("SHA-256"); DigestInputStream(i, d).use { val b = ByteArray(65536); while (it.read(b) >= 0) Unit }; return d.digest().joinToString("") { "%02x".format(it) } }
    private fun later(c: Context, ms: Long) { wait(Runnable { due = null; check(c) }); main.postDelayed(due!!, ms) }
    private fun wait(r: Runnable?) { due?.let { main.removeCallbacks(it) }; due = r }
    private fun <T> inBackground(f: () -> T, then: (Result<T>) -> Unit) = work.execute { val r = runCatching(f); main.post { then(r) } }
    private fun <T> open(c: Context, uri: Uri, mode: String, use: (ParcelFileDescriptor) -> T): T {
        val stop = CancellationSignal(); val giveUp = Runnable { stop.cancel() }; main.postDelayed(giveUp, TOO_LONG)
        try { return use(c.contentResolver.openFileDescriptor(uri, mode, stop) ?: error("nothing there")) } finally { main.removeCallbacks(giveUp) }
    }
}
