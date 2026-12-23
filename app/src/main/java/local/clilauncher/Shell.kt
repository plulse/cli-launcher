package local.clilauncher

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Shizuku runs this in its own process with adb's permissions. It takes a list of words, so nothing typed is read by a shell. */
class ShellService : IShell.Stub() {
    override fun destroy() { exitProcess(0) }
    override fun run(command: Array<String>): String {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        if (!p.waitFor(10, TimeUnit.SECONDS)) { p.destroyForcibly(); return "it took too long" }
        val said = p.inputStream.bufferedReader().readText().trim()
        return if (p.exitValue() == 0) Shell.OK else said.ifEmpty { "error ${p.exitValue()}" }
    }
}

object Shell {
    const val OK = "ok"
    const val NOT_RUNNING = "not running"
    const val REFUSED = "refused"

    private val main = Handler(Looper.getMainLooper())
    private var service: IShell? = null
    private var waiting: ((IShell?) -> Unit)? = null
    private var asked: Shizuku.OnRequestPermissionResultListener? = null

    private val link = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder?) { service = b?.takeIf { it.pingBinder() }?.let { IShell.Stub.asInterface(it) }; waiting?.invoke(service); waiting = null }
        override fun onServiceDisconnected(n: ComponentName) { service = null }
    }

    /** Runs one command and gives back OK or what went wrong, on the main thread. */
    fun run(c: Context, command: List<String>, then: (String) -> Unit) {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) { then(NOT_RUNNING); return }
        try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) { ask(c, command, then); return }
            connect(c) { s ->
                if (s == null) { then("Shizuku did not answer"); return@connect }
                thread { val r = try { s.run(command.toTypedArray()) } catch (e: Exception) { service = null; e.message ?: "Shizuku stopped" }; main.post { then(r) } }
            }
        } catch (e: Exception) { then(e.message ?: "Shizuku failed") }
    }

    private fun ask(c: Context, command: List<String>, then: (String) -> Unit) {
        if (Shizuku.shouldShowRequestPermissionRationale()) { then(REFUSED); return }
        asked?.let { Shizuku.removeRequestPermissionResultListener(it) }
        val l = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(code: Int, result: Int) {
                Shizuku.removeRequestPermissionResultListener(this); asked = null
                main.post { if (result == PackageManager.PERMISSION_GRANTED) run(c, command, then) else then(REFUSED) }
            }
        }
        asked = l
        Shizuku.addRequestPermissionResultListener(l); Shizuku.requestPermission(1)
    }

    private fun connect(c: Context, then: (IShell?) -> Unit) {
        service?.takeIf { it.asBinder().pingBinder() }?.let { then(it); return }
        waiting = then
        main.postDelayed({ if (waiting === then) { waiting = null; then(null) } }, 8000)
        Shizuku.bindUserService(args(c.packageName), link)
    }

    private fun args(pkg: String) = Shizuku.UserServiceArgs(ComponentName(pkg, ShellService::class.java.name)).daemon(false).processNameSuffix("shell").version(BuildConfig.VERSION_CODE)

    /** The activity is going away, so stop holding on to it. */
    fun forget() { waiting = null; asked?.let { l -> runCatching { Shizuku.removeRequestPermissionResultListener(l) } }; asked = null }
}
