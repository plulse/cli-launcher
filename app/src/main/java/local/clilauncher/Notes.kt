package local.clilauncher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class Note(val key: String, val pkg: String, val user: UserHandle, val title: String, val time: Long, val open: PendingIntent?, val text: String = "", val reply: Notification.Action? = null, val check: Boolean = false)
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

    /** How [Store.quiet] names an app. */
    fun name(pkg: String, user: UserHandle) = pkg + if (user == Process.myUserHandle()) "" else "#${user.hashCode()}"
    /** The apps that show as usual, then the quiet ones. */
    fun split(s: Store): Pair<List<NoteGroup>, List<NoteGroup>> { val q = s.quiet; return groups.partition { name(it.pkg, it.user) !in q } }
    /** For the front screen, where only the first few fit. */
    fun inOrder(c: Context) = split(Store(c)).let { (loud, quiet) -> loud + quiet }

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

/** Answers a message through the app that sent the notification. The app does the sending. */
object Reply {
    private fun box(a: Notification.Action) = a.remoteInputs?.firstOrNull { it.allowFreeFormInput }

    /** The notification's own reply button. Some apps only offer it to watches. */
    fun action(n: Notification): Notification.Action? {
        val all = (n.actions?.toList().orEmpty() + Notification.WearableExtender(n).actions).filter { it.actionIntent != null && box(it) != null }
        return all.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY } ?: all.firstOrNull()
    }

    /** False if the app no longer takes the answer, such as when the message has been deleted. */
    fun send(c: Context, a: Notification.Action, text: String): Boolean = try {
        val b = box(a)!!; val i = Intent()
        RemoteInput.addResultsToIntent(a.remoteInputs, i, Bundle().apply { putCharSequence(b.resultKey, text) })
        RemoteInput.setResultsSource(i, RemoteInput.SOURCE_FREE_FORM_INPUT)
        val o = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        a.actionIntent.send(c, 0, i, null, null, null, o.toBundle()); true
    } catch (e: PendingIntent.CanceledException) { false }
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
            // The morning check can't be cleared, but it belongs on the home screen too.
            fun check(n: StatusBarNotification) = n.packageName == BuildConfig.APPLICATION_ID && n.id == Check.ID
            val wanted = all.filter { it.isClearable || check(it) }
            val grouped = wanted.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.map { it.groupKey }.toSet()
            // A summary only repeats what its group says, so it is skipped unless it stands alone.
            return wanted.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 || it.groupKey !in grouped }.map {
                val x = it.notification.extras
                val t = (x.getCharSequence(Notification.EXTRA_TITLE) ?: x.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString().trim()
                Note(it.key, it.packageName, it.user, t, it.postTime, it.notification.contentIntent, (x.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString().trim(), Reply.action(it.notification), check(it))
            }
        }
    }
}
