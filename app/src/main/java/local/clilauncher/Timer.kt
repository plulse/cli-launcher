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
import android.media.RingtoneManager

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
