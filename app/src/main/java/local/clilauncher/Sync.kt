package local.clilauncher

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Keeps the notes in step with one file the user picked, usually in a cloud drive's app.
 * That app uploads after the file is closed and does not say whether it worked. So a change only
 * counts as saved once a later read of the file has it, and until then it is written again.
 */
object Sync {
    private const val SOON = 1_500L
    private const val CONFIRM = 20_000L
    private const val TOO_LONG = 45_000L
    private const val BIGGEST = 5_000_000
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private var busy = false
    private var again = false
    private var writes = 0
    private var last = 0L
    private var due: Runnable? = null
    private val finished = ArrayList<() -> Unit>()
    private const val HOURLY = 1
    /** Called on the main thread when the notes or the status may have changed. */
    var watch: (() -> Unit)? = null

    fun use(c: Context, uri: Uri) {
        val s = Store(c)
        c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (s.syncFile != uri.toString()) forget(c)
        s.syncName = runCatching { c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: "notes file"
        s.syncFile = uri.toString(); s.syncDirty = true; writes = 0; hourly(c)
        check(c)
    }

    /** Stops using the file. It stays where it is, and so do the notes on the phone. */
    fun forget(c: Context) {
        val s = Store(c)
        if (s.syncFile.isNotEmpty()) runCatching { c.contentResolver.releasePersistableUriPermission(Uri.parse(s.syncFile), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        s.syncFile = ""; s.syncError = ""; s.syncSaved = 0; s.syncDirty = false; wait(null); hourly(c)
    }

    /** Waits a moment, so ticking three tasks is one save. */
    fun changed(c: Context) { val s = Store(c); if (s.syncFile.isEmpty()) return; s.syncDirty = true; writes = 0; later(c, SOON) }

    /** Coming back to the home screen tries again if something was never confirmed, but not over and over. */
    fun retry(c: Context) { if (Store(c).syncDirty && !busy && due == null && SystemClock.elapsedRealtime() - last > 60_000) { writes = 0; check(c) } }

    /** Back at the home screen. What was changed on the computer may have a time that this phone has to ring for. */
    fun home(c: Context) { if (!busy && (last == 0L || SystemClock.elapsedRealtime() - last > 5 * 60_000)) { writes = 0; check(c) } }

    /** Checks the file about once an hour while the phone is in a pocket. Android can put it off while the phone lies still for long. */
    fun hourly(c: Context) {
        val jobs = c.getSystemService(JobScheduler::class.java)
        if (Store(c).let { it.syncFile.isEmpty() && it.palaceFile.isEmpty() }) jobs.cancel(HOURLY)
        else if (jobs.getPendingJob(HOURLY) == null) jobs.schedule(JobInfo.Builder(HOURLY, ComponentName(c, NotesJob::class.java)).setPeriodic(60 * 60_000L).build())
    }
    /** Gives back false if there is no file. Otherwise [then] is called once it has been read. */
    fun quietly(c: Context, then: () -> Unit): Boolean { if (Store(c).syncFile.isEmpty()) return false; finished += then; if (!busy) { writes = 0; check(c) }; return true }

    /** The list was opened. */
    fun look(c: Context) { if (!busy && (last == 0L || SystemClock.elapsedRealtime() - last > 15_000)) { writes = 0; check(c) } }

    fun status(c: Context): String? {
        val s = Store(c)
        return when {
            s.syncFile.isEmpty() -> null
            busy -> "checking ${s.syncName}..."
            s.syncError.isNotEmpty() && !s.syncDirty -> "could not check ${s.syncName}: ${s.syncError}. Nothing is waiting to be saved"
            s.syncError.isNotEmpty() -> "not saved to ${s.syncName}: ${s.syncError}. Everything is still on this phone"
            s.syncDirty -> "saving to ${s.syncName}..."
            else -> "${s.syncName} saved, checked ${SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(s.syncSaved)).lowercase()}"
        }
    }

    fun check(c: Context) {
        val app = c.applicationContext; val s = Store(app); val file = s.syncFile
        if (file.isEmpty()) return
        wait(null)
        if (busy) { again = true; return }
        busy = true; last = SystemClock.elapsedRealtime(); watch?.invoke()
        val uri = Uri.parse(file)
        inBackground({ Notebook.parse(read(app, uri)) }) { got ->
            if (s.syncFile != file) { done(app); return@inBackground }
            val theirs = got.getOrElse { failed(app, s, it); return@inBackground }
            val all = Notebook(s).join(theirs)
            if (all.toSet() == theirs.toSet()) { s.syncError = ""; s.syncSaved = System.currentTimeMillis(); s.syncDirty = false; writes = 0; done(app); return@inBackground }
            if (writes >= 3) { failed(app, s, NotOurs("the file did not keep the changes")); return@inBackground }
            writes++; s.syncDirty = true
            inBackground({ write(app, uri, Notebook.write(all)) }) { put ->
                put.exceptionOrNull()?.let { if (s.syncFile == file) { failed(app, s, it); return@inBackground } }
                if (s.syncFile == file) { s.syncError = ""; if (!again) later(app, CONFIRM * writes) }
                done(app)
            }
        }
    }

    private fun failed(c: Context, s: Store, e: Throwable) {
        s.syncError = when (e) { is NotOurs -> e.message!!; is SecurityException -> "choose the file again in options notes"; else -> "the file could not be reached" }
        done(c)
    }

    private fun done(c: Context) { busy = false; if (again) { again = false; later(c, SOON) }; watch?.invoke(); finished.toList().also { finished.clear() }.forEach { it() } }
    private fun later(c: Context, ms: Long) { val app = c.applicationContext; wait(Runnable { due = null; check(app) }); main.postDelayed(due!!, ms) }
    private fun wait(r: Runnable?) { due?.let { main.removeCallbacks(it) }; due = r }

    private fun <T> inBackground(f: () -> T, then: (Result<T>) -> Unit) = work.execute { val r = runCatching(f); main.post { then(r) } }

    private fun <T> open(c: Context, uri: Uri, mode: String, use: (ParcelFileDescriptor) -> T): T {
        val stop = CancellationSignal(); val giveUp = Runnable { stop.cancel() }
        main.postDelayed(giveUp, TOO_LONG)
        try { return use(c.contentResolver.openFileDescriptor(uri, mode, stop) ?: error("nothing there")) } finally { main.removeCallbacks(giveUp) }
    }

    private fun read(c: Context, uri: Uri) = open(c, uri, "r") { d ->
        ParcelFileDescriptor.AutoCloseInputStream(d).use { i -> i.readNBytes(BIGGEST + 1).also { if (it.size > BIGGEST) throw NotOurs("that file is not a notes file") }.decodeToString() }
    }
    private fun write(c: Context, uri: Uri, s: String) = open(c, uri, "wt") { d -> ParcelFileDescriptor.AutoCloseOutputStream(d).use { it.write(s.toByteArray()) } }
}

class NotesJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        var left = 1; fun one() { if (--left == 0) jobFinished(p, false) }
        if (Sync.quietly(this) { one() }) left++
        if (PalaceSync.quietly(this) { one() }) left++
        // Both answer later, on this thread.
        return --left > 0
    }
    override fun onStopJob(p: JobParameters) = false
}
