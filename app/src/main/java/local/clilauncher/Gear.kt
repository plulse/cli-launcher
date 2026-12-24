package local.clilauncher

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/** A connected Bluetooth device that says how full its battery is. */
data class Gear(val name: String, val level: Int)

/** Watches the batteries of connected Bluetooth devices. [show] gets the list on the main thread whenever it is read. */
class Gears(private val c: Context, private val show: (List<Gear>) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var on = false
    private var asked = 0
    private val changed = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = look() }

    fun start() {
        if (!on) c.registerReceiver(changed, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED); addAction(BluetoothAdapter.ACTION_STATE_CHANGED); addAction(LEVEL_CHANGED)
        }, Context.RECEIVER_EXPORTED) // Bluetooth is a separate app to Android. All this does is look again, so it is safe to be open.
        on = true; look()
    }
    fun stop() { if (on) c.unregisterReceiver(changed); on = false }

    /** Asking Bluetooth can take a moment, so it is done in the background. Only the newest answer counts. */
    fun look() {
        val n = ++asked
        thread { val l = read(c); main.post { if (on && n == asked) show(l) } }
    }

    companion object {
        private const val LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        /** The two calls by name are left out of the public kit. A phone without them just shows its own battery. */
        @SuppressLint("MissingPermission")
        fun read(c: Context): List<Gear> = try {
            val b = c.getSystemService(BluetoothManager::class.java)?.adapter
            if (!allowed(c) || b == null || !b.isEnabled) emptyList() else b.bondedDevices.orEmpty().mapNotNull { d ->
                runCatching {
                    val here = BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean
                    val level = if (here) BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as Int else -1
                    if (level in 0..100) Gear(d.alias ?: d.name ?: "bluetooth", level) else null
                }.getOrNull()
            }.sortedBy { it.name.lowercase() }
        } catch (e: Exception) { emptyList() }
    }
}
