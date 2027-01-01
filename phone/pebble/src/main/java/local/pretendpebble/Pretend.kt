package local.pretendpebble

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.TimelinePin
import io.rebble.pebblekit2.common.model.TimelineResult
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import io.rebble.pebblekit2.server.BasePebbleSenderReceiver
import io.rebble.pebblekit2.server.DefaultPebbleListenerConnector
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** Everything that happens goes to the log as one line of JSON, which phone/test.py reads. */
private fun say(what: String, vararg more: Pair<String, Any?>) { Log.i("PretendPebble", JSONObject(mapOf("what" to what, *more)).toString()) }
private val WATCH = WatchIdentifier("pretend")

/** What the launcher sends to the watch. */
class Sender : BasePebbleSenderReceiver() {
    override suspend fun sendDataToPebble(callingPackage: String?, watchappUUID: UUID, data: PebbleDictionary, watches: List<WatchIdentifier>?): Map<WatchIdentifier, TransmissionResult> {
        say("message", "from" to callingPackage, "app" to "$watchappUUID", "data" to JSONObject(data.entries.associate { "${it.key}" to "${it.value.value}" }))
        return mapOf(WATCH to TransmissionResult.Success)
    }
    override suspend fun startAppOnTheWatch(watchappUUID: UUID, watches: List<WatchIdentifier>?) = mapOf(WATCH to TransmissionResult.Success)
    override suspend fun stopAppOnTheWatch(watchappUUID: UUID, watches: List<WatchIdentifier>?) = mapOf(WATCH to TransmissionResult.Success)
    override suspend fun insertTimelinePin(callingPackage: String?, watchappUUID: UUID, timelinePin: TimelinePin): TimelineResult {
        say("pin", "id" to timelinePin.id, "title" to timelinePin.layout.title, "at" to timelinePin.startTime.toEpochMilliseconds()); return TimelineResult.Success
    }
    override suspend fun deleteTimelinePin(callingPackage: String?, watchappUUID: UUID, id: String): TimelineResult { say("unpin", "id" to id); return TimelineResult.Success }
}

/** Presses on the watch: am broadcast -a open, close or send, with the numbers of messages.md as --ei 1 2 or --es 3 text. */
class Hand : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val done = goAsync(); val to = link ?: DefaultPebbleListenerConnector(c.applicationContext, listOf("local.clilauncher")).also { link = it }
        MainScope().launch {
            val r = when (i.action) {
                "open" -> to.sendOnAppOpened(APP, WATCH)
                "close" -> to.sendOnAppClosed(APP, WATCH).also { to.close(); link = null }
                else -> to.sendOnMessageReceived(APP, i.extras!!.let { b -> b.keySet().associate { k ->
                    @Suppress("DEPRECATION") val v = b.get(k)
                    k.toUInt() to if (v is Int) PebbleDictionaryItem.UInt32(v.toUInt()) else PebbleDictionaryItem.Text("$v")
                } }, WATCH)
            }
            say("answer", "to" to i.action, "is" to "$r"); done.finish()
        }
    }
    private companion object { val APP: UUID = UUID.fromString("ef524b80-8723-4fef-86e3-692678ab2369"); var link: DefaultPebbleListenerConnector? = null }
}

/** Made the owner of the virtual phone, it forbids pictures of the screen. Android saves one of any app that is left, which can crash emulator 37.3. */
class Owner : DeviceAdminReceiver() {
    override fun onEnabled(c: Context, i: Intent) { val m = getManager(c); m.setScreenCaptureDisabled(getWho(c), true); say("owner", "pictures" to !m.getScreenCaptureDisabled(getWho(c))) }
}
