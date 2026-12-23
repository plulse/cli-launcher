package local.clilauncher

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews

/** The front screen. It shows app names and counts only, because it can be seen while locked. */
open class CoverWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = m.updateAppWidget(ids, views(c))

    companion object {
        fun update(c: Context) {
            val m = AppWidgetManager.getInstance(c) ?: return
            val ids = m.getAppWidgetIds(ComponentName(c, CoverWidget::class.java)) + m.getAppWidgetIds(ComponentName(c, CoverWidgetLarge::class.java))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(c))
        }

        fun views(c: Context) = RemoteViews(c.packageName, R.layout.cover).apply {
            val charge = c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            setTextViewText(R.id.battery, if (charge in 0..100) "$charge%" else "")
            val left = Store(c).timerEnd - System.currentTimeMillis()
            setViewVisibility(R.id.timer, if (left > 0) View.VISIBLE else View.GONE)
            setChronometer(R.id.timer, SystemClock.elapsedRealtime() + left, "timer %s", left > 0)
            setChronometerCountDown(R.id.timer, true)
            val rows = listOf(Triple(R.id.row1, R.id.name1, R.id.count1), Triple(R.id.row2, R.id.name2, R.id.count2), Triple(R.id.row3, R.id.name3, R.id.count3))
            val groups = NoteFeed.groups
            rows.forEachIndexed { i, (row, name, count) ->
                val g = groups.getOrNull(i)
                setViewVisibility(row, if (g == null) View.GONE else View.VISIBLE)
                if (g != null) {
                    setTextViewText(name, label(c, g.pkg))
                    setTextViewText(count, g.items.size.toString())
                    c.packageManager.getLaunchIntentForPackage(g.pkg)?.let {
                        setOnClickPendingIntent(row, open(c, i, it))
                    }
                }
            }
            setOnClickPendingIntent(R.id.head, open(c, 30, Intent(c, CoverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
            val fav = favourites(c)
            val slots = listOf(R.id.fav1, R.id.fav2, R.id.fav3, R.id.fav4, R.id.fav5, R.id.fav6, R.id.fav7, R.id.fav8)
            // Three notifications leave room for three rows of favourites.
            setViewVisibility(R.id.favs3, if (fav.size > 4) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.favs4, if (fav.size > 6 && groups.size < 3) View.VISIBLE else View.GONE)
            slots.forEachIndexed { i, v ->
                val f = fav.getOrNull(i)
                setViewVisibility(v, if (f == null) View.INVISIBLE else View.VISIBLE)
                if (f != null) {
                    setTextViewText(v, f.first)
                    setOnClickPendingIntent(v, open(c, 10 + i, f.second))
                }
            }
            setTextViewText(R.id.empty, if (NoteFeed.service == null) "notifications not connected" else "no notifications")
            setViewVisibility(R.id.empty, if (BuildConfig.NOTES && groups.isEmpty()) View.VISIBLE else View.GONE)
        }

        /** Samsung wants the screen named: 0 is the main one, 1 the front. */
        private fun open(c: Context, code: Int, i: Intent): PendingIntent = PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, ActivityOptions.makeBasic().setLaunchDisplayId(1).toBundle())

        fun favourites(c: Context) = Store(c).run { val h = hidden; favourites.filter { '#' !in it && it !in h } }.mapNotNull { shortcut(c, it) }

        private fun shortcut(c: Context, key: String): Pair<String, Intent>? {
            val n = ComponentName.unflattenFromString(key) ?: return null
            val name = runCatching { c.packageManager.getActivityInfo(n, 0).loadLabel(c.packageManager).toString().lowercase() }.getOrNull() ?: return null
            return name to Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(n).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }

        fun label(c: Context, pkg: String) = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)) }.toString().lowercase() }.getOrDefault(pkg)
    }
}

/** The same widget, asking Samsung for more room. Kept separate in case its size is refused. */
class CoverWidgetLarge : CoverWidget()
