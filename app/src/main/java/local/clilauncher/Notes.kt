package local.clilauncher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class Note(val key: String, val pkg: String, val user: UserHandle, val title: String, val time: Long, val open: PendingIntent?)
class NoteGroup(val pkg: String, val user: UserHandle, val items: List<Note>)

/** The current notifications, shared between the listener, the home screen and the widget. */
object NoteFeed {
    @Volatile var groups: List<NoteGroup> = emptyList(); private set
    var service: NoteListener? = null
    val watchers = LinkedHashSet<() -> Unit>()

    fun set(list: List<Note>) {
        groups = list.groupBy { it.pkg to it.user }.map { (k, v) -> NoteGroup(k.first, k.second, v.sortedByDescending { it.time }) }
            .sortedByDescending { it.items[0].time }
        watchers.toList().forEach { it() }
    }

    fun open(c: Context, g: NoteGroup, screen: Int = 0): Boolean {
        val n = g.items[0]
        val o = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        if (screen != 0) o.setLaunchDisplayId(screen)
        return try {
            (n.open ?: return false).send(c, 0, null, null, null, null, o.toBundle())
            dismiss(listOf(n)); true
        } catch (e: PendingIntent.CanceledException) { false }
    }

    fun dismiss(items: List<Note>) { runCatching { service?.cancelNotifications(items.map { it.key }.toTypedArray()) } }
}

class NoteListener : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val refresh = Runnable { read() }

    override fun onListenerConnected() { NoteFeed.service = this; read() }
    override fun onListenerDisconnected() { NoteFeed.service = null; main.removeCallbacks(refresh); NoteFeed.set(emptyList()); CoverWidget.update(this) }
    override fun onNotificationPosted(n: StatusBarNotification?) = soon()
    override fun onNotificationRemoved(n: StatusBarNotification?) = soon()

    /** Downloads can post many times a second, so changes are gathered up. */
    private fun soon() { main.removeCallbacks(refresh); main.postDelayed(refresh, 300) }

    private fun read() {
        val now = runCatching { activeNotifications }.getOrNull() ?: return
        NoteFeed.set(pick(now.toList()))
        CoverWidget.update(this)
    }

    companion object {
        fun pick(all: List<StatusBarNotification>): List<Note> {
            val wanted = all.filter { it.isClearable }
            val grouped = wanted.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.map { it.groupKey }.toSet()
            // A summary only repeats what its group says, so it is skipped unless it stands alone.
            return wanted.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 || it.groupKey !in grouped }.map {
                val x = it.notification.extras
                val t = (x.getCharSequence(Notification.EXTRA_TITLE) ?: x.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString().trim()
                Note(it.key, it.packageName, it.user, t, it.postTime, it.notification.contentIntent)
            }
        }
    }
}
