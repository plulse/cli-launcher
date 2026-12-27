package local.clilauncher

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Asks every morning for the task list to be looked through, and stays until it is marked as checked. Android lets people swipe
 * any notification away, so a swiped one is put back without a sound.
 */
object Check {
    const val ID = 3
    private const val DONE = "checked"
    private const val GROUP = "check"

    fun words(minute: Int) = if (minute < 0) "off" else "%d:%02d".format(minute / 60, minute % 60)

    /** The latest day whose check has come up by [now]. */
    fun latest(now: LocalDateTime, minute: Int): LocalDate = now.toLocalDate().let { if (now.toLocalTime() < LocalTime.of(minute / 60, minute % 60)) it.minusDays(1) else it }

    /** Whether the list still has to be checked. A day far ahead comes from a clock that was wrong, and doesn't count. */
    fun waiting(now: LocalDateTime, minute: Int, checked: LocalDate?): Boolean = minute >= 0 && checked != null && latest(now, minute).let { checked < it || checked > now.toLocalDate().plusDays(1) }

    private fun day(s: Store) = runCatching { LocalDate.parse(s.checked) }.getOrNull()
    fun waiting(c: Context) = Store(c).let { waiting(LocalDateTime.now(), it.checkAt, day(it)) }

    /** Yesterday's, marked before this morning's comes up, leaves this morning's to come. */
    fun mark(c: Context) {
        val s = Store(c); val now = LocalDateTime.now()
        s.checked = (if (waiting(c)) latest(now, s.checkAt) else now.toLocalDate()).toString(); schedule(c); Sync.watch?.invoke()
    }

    /** From the next time it comes round, so that choosing a time that has passed doesn't ring at once. One that is waiting goes on waiting. */
    fun set(c: Context, minute: Int) {
        val s = Store(c); val now = LocalDateTime.now(); val open = waiting(c)
        s.checkAt = minute
        if (minute >= 0) latest(now, minute).let { s.checked = "${if (open) it.minusDays(1) else it}"; if (open) s.checkRung = "$it" }
        schedule(c)
    }

    private fun alarm(c: Context) = PendingIntent.getBroadcast(c, 3, Intent(c, CheckReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Such as: 9 open, 2 due today, 1 overdue. */
    fun summary(c: Context, now: LocalDateTime): String {
        val today = now.toLocalDate(); val open = Notebook(Store(c)).tasks.count { !it.ticked(today) }
        val (late, due) = Agenda.due(c, false).partition { it.due(today)!!.late(now) }
        return if (open == 0) "no open tasks" else listOfNotNull("$open open", due.size.takeIf { it > 0 }?.let { "$it due today" }, late.size.takeIf { it > 0 }?.let { "$it overdue" }).joinToString(", ")
    }

    /** Sets the next alarm, and shows, updates or takes away the notification. Called when tasks change, when the launcher starts, when the clock changes, by the alarm and after a swipe. It only makes a sound once a day. */
    fun schedule(c: Context) {
        val s = Store(c); val nm = c.getSystemService(NotificationManager::class.java); val am = c.getSystemService(AlarmManager::class.java)
        val now = LocalDateTime.now(); val minute = s.checkAt
        if (minute < 0) { am.cancel(alarm(c)); nm.cancel(ID); return }
        val last = latest(now, minute)
        // New here, so it starts with the next morning.
        if (day(s) == null) s.checked = last.toString()
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, last.plusDays(1).atTime(minute / 60, minute % 60).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), alarm(c))
        if (!waiting(now, minute, day(s))) { nm.cancel(ID); return }
        val loud = s.checkRung != last.toString(); val text = summary(c, now)
        if (!loud && nm.activeNotifications.any { it.id == ID && it.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == text }) return
        nm.createNotificationChannel(NotificationChannel("check", "Morning check", NotificationManager.IMPORTANCE_DEFAULT))
        fun press(what: String) = PendingIntent.getBroadcast(c, 0, Intent(what, null, c, CheckReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(c, 3, Intent(MainActivity.TASKS, null, c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(ID, Notification.Builder(c, "check").setSmallIcon(R.drawable.ic_fg).setContentTitle("Check your tasks").setContentText(text).setCategory(Notification.CATEGORY_REMINDER)
            .setOngoing(true).setContentIntent(open).setDeleteIntent(press("swiped"))
            .addAction(Notification.Action.Builder(null as Icon?, DONE, press(DONE)).build())
            // A group whose summary should make the sound, and that has none, is silent.
            .apply { if (!loud) setGroup(GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }.build())
        s.checkRung = last.toString()
    }

    fun press(c: Context, i: Intent) { if (i.action == DONE) mark(c) else { schedule(c); Sync.watch?.invoke() } }
}

class CheckReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Check.press(c, i) }
