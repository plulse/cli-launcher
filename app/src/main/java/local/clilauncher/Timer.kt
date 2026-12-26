package local.clilauncher

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.graphics.drawable.Icon
import android.media.RingtoneManager
import android.net.Uri
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

object Timer {
    private fun alarm(c: Context) = PendingIntent.getBroadcast(c, 1, Intent(c, TimerReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun set(c: Context, end: Long) {
        Store(c).timerEnd = end
        c.getSystemService(NotificationManager::class.java).cancel(1)
        schedule(c)
        CoverWidget.update(c)
    }

    /** Also called when the launcher starts, because a restart clears alarms. */
    fun schedule(c: Context) {
        val end = Store(c).timerEnd
        val am = c.getSystemService(AlarmManager::class.java)
        if (end > System.currentTimeMillis()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarm(c)) else am.cancel(alarm(c))
    }

    fun text(end: Long, now: Long): String {
        if (end == 0L) return "off"
        val s = (end - now + 999) / 1000
        return if (s <= 0) "done" else if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}

/** Reminders ring once, then remove themselves. */
object Reminders {
    class One(val id: Int, val at: Long, val what: String)

    fun all(c: Context) = Store(c).reminders.map { (k, v) -> One(k.toInt(), v.substringBefore('|').toLong(), v.substringAfter('|')) }.sortedBy { it.at }

    fun add(c: Context, at: Long, what: String) {
        val s = Store(c)
        val id = (s.reminders.keys.maxOfOrNull { it.toInt() } ?: 99) + 1
        s.reminders = s.reminders + (id.toString() to "$at|$what")
        schedule(c)
    }

    fun remove(c: Context, id: Int) {
        val s = Store(c); s.reminders = s.reminders - id.toString()
        c.getSystemService(AlarmManager::class.java).cancel(intent(c, id))
    }

    /** Also called when the launcher starts. One that was missed while the phone was off rings straight away. */
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        all(c).forEach { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at, intent(c, it.id)) }
    }

    private fun intent(c: Context, id: Int) = PendingIntent.getBroadcast(c, id, Intent(c, ReminderReceiver::class.java).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

/** Notifies when a task with a time comes due. One alarm is set, for whichever is next. */
object Dues {
    private const val ID = 2
    private const val DONE = "done"
    private const val LATER = "later"

    /** The address only tells the buttons of one task from those of another. */
    private fun key(c: Context, t: Item, what: String, name: String) = Notification.Action.Builder(null as Icon?, name, PendingIntent.getBroadcast(c, 0,
        Intent(what, Uri.fromParts("task", t.id, null), c, DueReceiver::class.java).putExtra("due", t.due.toString()), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

    /** A button on a notification. If the task has changed since, for example on the computer, it is left alone. */
    fun press(c: Context, i: Intent) {
        val id = i.data?.schemeSpecificPart ?: return; val book = Notebook(Store(c))
        if (book.tasks.any { it.id == id && !it.done && it.due.toString() == i.getStringExtra("due") }) {
            if (i.action == DONE) book.tick(id) else book.due(id, Due(LocalDateTime.now().plusHours(1).truncatedTo(ChronoUnit.MINUTES), true))
        }
        c.getSystemService(NotificationManager::class.java).cancel(id, ID); Sync.watch?.invoke()
    }

    private fun alarm(c: Context) = PendingIntent.getBroadcast(c, 2, Intent(c, DueReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun open(c: Context) = Notebook.live(Notebook.parse(Store(c).items), false).filter { !it.done }.mapNotNull { t -> t.due?.takeIf { it.timed }?.let { t to it.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() } }

    /** Called when tasks change and when the launcher starts. One missed while the phone was off comes up straight away. */
    fun schedule(c: Context) {
        val s = Store(c); val nm = c.getSystemService(NotificationManager::class.java); val am = c.getSystemService(AlarmManager::class.java)
        if (s.dueSeen == 0L) s.dueSeen = System.currentTimeMillis()
        val l = if (s.dueAlerts) open(c) else emptyList()
        // Ticked, deleted or moved to later, here or on the computer.
        nm.activeNotifications.filter { n -> n.id == ID && l.none { it.first.id == n.tag && it.second <= System.currentTimeMillis() } }.forEach { nm.cancel(it.tag, ID) }
        val next = l.map { it.second }.filter { it > s.dueSeen }.minOrNull()
        if (next == null) am.cancel(alarm(c)) else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm(c))
    }

    fun ring(c: Context) {
        val s = Store(c); val now = System.currentTimeMillis(); val nm = c.getSystemService(NotificationManager::class.java)
        if (s.dueAlerts) open(c).filter { it.second in s.dueSeen + 1..now }.forEach { (t, _) ->
            nm.createNotificationChannel(NotificationChannel("reminder", "Reminders", NotificationManager.IMPORTANCE_HIGH))
            nm.notify(t.id, ID, Notification.Builder(c, "reminder").setSmallIcon(R.drawable.ic_fg).setContentTitle(t.text).setContentText("due now").setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true)
                .addAction(key(c, t, DONE, "done")).addAction(key(c, t, LATER, "in 1 hour")).build())
        }
        s.dueSeen = now; schedule(c)
    }
}

class DueReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = if (i.action == null) Dues.ring(c) else Dues.press(c, i) }

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val r = Reminders.all(c).find { it.id == i.getIntExtra("id", 0) } ?: return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("reminder", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(r.id, Notification.Builder(c, "reminder").setSmallIcon(R.drawable.ic_fg).setContentTitle(r.what)
            .setCategory(Notification.CATEGORY_REMINDER).setContentIntent(open).setAutoCancel(true).build())
        Reminders.remove(c, r.id)
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("timer", "Timer", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            enableVibration(true)
        })
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(1, Notification.Builder(c, "timer").setSmallIcon(R.drawable.ic_fg).setContentTitle("Timer done")
            .setCategory(Notification.CATEGORY_ALARM).setContentIntent(open).setAutoCancel(true).build())
        CoverWidget.update(c)
    }
}
