package local.clilauncher

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import org.json.JSONObject
import java.io.File

class Cli : Application() { override fun onCreate() { super.onCreate(); Faults.watch(this); Watch.begin(this) } }

/** What went wrong, for the log command. It is kept on the phone and goes nowhere by itself. */
object Faults {
    class Fault(val at: Long, val what: String, val detail: String)
    private const val MOST = 10
    private const val LINES = 60
    private fun file(c: Context) = File(c.filesDir, "log.txt")

    fun watch(c: Context) { val next = Thread.getDefaultUncaughtExceptionHandler(); if (next !is Keeper) Thread.setDefaultUncaughtExceptionHandler(Keeper(c, next)) }
    /** Writes a crash down, then lets Android deal with it as usual. */
    class Keeper(private val c: Context, private val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) { runCatching { note(c, e) }; next?.uncaughtException(t, e) }
    }

    @Synchronized fun note(c: Context, e: Throwable, now: Long = System.currentTimeMillis()) {
        val trace = e.stackTraceToString().lines().let { l -> l.take(LINES).joinToString("\n") { it.take(300) } }
        val one = JSONObject().put("at", now).put("what", "stopped: ${e.javaClass.simpleName}").put("detail", "version ${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}\n$trace").toString()
        file(c).writeText((listOf(one) + saved(c)).take(MOST).joinToString("\n"))
    }
    private fun saved(c: Context) = runCatching { file(c).readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())

    /** The newest first. Android itself remembers when an app froze, or was stopped by a mistake outside its own code. */
    fun all(c: Context): List<Fault> {
        val own = saved(c).mapNotNull { l -> runCatching { JSONObject(l).let { Fault(it.getLong("at"), it.getString("what"), it.getString("detail")) } }.getOrNull() }
        val seen = runCatching { c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 20) }.getOrDefault(emptyList()).mapNotNull { x ->
            val what = when (x.reason) { ApplicationExitInfo.REASON_ANR -> "froze"; ApplicationExitInfo.REASON_CRASH_NATIVE -> "stopped, outside the app's own code"; ApplicationExitInfo.REASON_CRASH -> "stopped"; ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "could not start"; else -> return@mapNotNull null }
            if (x.reason == ApplicationExitInfo.REASON_CRASH && own.any { Math.abs(it.at - x.timestamp) < 60_000 }) null
            else Fault(x.timestamp, what, listOfNotNull(x.description, if (x.reason == ApplicationExitInfo.REASON_ANR) main(x) else null).joinToString("\n").ifEmpty { "Android gave no reason." })
        }
        val from = Store(c).logFrom
        return (own + seen).filter { it.at > from }.sortedByDescending { it.at }.take(MOST)
    }
    /** What the screen's own thread was doing, out of the long list Android keeps. */
    private fun main(x: ApplicationExitInfo) = runCatching { x.traceInputStream?.bufferedReader()?.useLines { l -> l.dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }.take(LINES).joinToString("\n") } }.getOrNull()?.ifEmpty { null }

    fun clear(c: Context) { file(c).delete(); Store(c).logFrom = System.currentTimeMillis() }
}
