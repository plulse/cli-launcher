package local.clilauncher

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.CalendarContract
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale

/** Used by both the main and the front screen, so that they agree on whether it is lit. */
object Torch {
    private var on = false

    /** Whether it is now on, or null if the camera is busy. */
    fun flip(c: Context): Boolean? = set(c, !on)
    fun set(c: Context, to: Boolean): Boolean? = try {
        val m = c.getSystemService(CameraManager::class.java)
        m.setTorchMode(m.cameraIdList.first { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }, to)
        on = to; on
    } catch (e: Exception) { null }
}

object Agenda {
    /** Opens the calendar with a new appointment filled in. Without a day it is only named. */
    fun create(e: Booking.Slot?, what: String): Intent {
        val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, what)
        fun at(t: LocalDateTime, z: ZoneId) = t.atZone(z).toInstant().toEpochMilli()
        // Android keeps whole days in UTC.
        if (e != null) if (e.end == null) i.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, at(e.start, ZoneOffset.UTC))
        else i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, at(e.start, ZoneId.systemDefault())).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, at(e.end, ZoneId.systemDefault()))
        return i
    }

    /** Tasks for a day. Today also has the ones that should have been done already. */
    fun due(c: Context, tomorrow: Boolean): List<Item> {
        val today = LocalDate.now(); val day = today.plusDays(if (tomorrow) 1 else 0)
        return Notebook(Store(c)).tasks.filter { t -> !t.done && t.due(today)?.at?.toLocalDate()?.let { if (tomorrow) it == day else !it.isAfter(day) } == true }.sortedBy { it.due(today)!!.at }
    }

    class Event(val time: String, val title: String, val uri: Uri)

    /** A day's appointments in order, or null if the calendar can't be read. */
    fun read(c: Context, day: LocalDate): List<Event>? = runCatching {
        val zone = ZoneId.systemDefault()
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val julian = day.toEpochDay() + 2440588
        val i = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        val found = ArrayList<Pair<Long, Event>>()
        // All-day events are stored in UTC, so they are matched by day number and not by time.
        c.contentResolver.query(i, arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.START_DAY, CalendarContract.Instances.END_DAY),
            "${CalendarContract.Instances.VISIBLE} = 1", null, null)?.use {
            while (it.moveToNext()) {
                val whole = it.getInt(3) != 0
                if (whole && julian !in it.getLong(4)..it.getLong(5)) continue
                val at = if (whole) -1 else it.getLong(2).coerceAtLeast(from)
                found += at to Event(if (whole) "all day" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at)), it.getString(1).orEmpty().ifBlank { "(no title)" }, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, it.getLong(0)))
            }
        }
        found.sortedBy { it.first }.map { it.second }
    }.getOrNull()
}

/** The front screen has no keyboard, so its buttons only take what works without one. */
object Front {
    val choices = listOf("prev", "play", "next", "torch", "timer 5", "timer 10", "timer 30", "today", "tomorrow", "tasks", "reminders", "clear")
    fun works(c: Cmd) = c is Cmd.Media || c is Cmd.Torch || c is Cmd.Timer || c is Cmd.TimerOff || c is Cmd.Agenda || c is Cmd.Tasks || c is Cmd.Reminders || c is Cmd.Clear || c is Cmd.Open
}

object Lists {
    /** Adds a list's tasks, apart from those that are open already. Gives back their ids and what to say. */
    fun add(s: Store, word: String): Pair<List<String>, String> {
        val now = LocalDateTime.now(); val book = Notebook(s); val open = book.tasks.filter { !it.ticked(now.toLocalDate()) }.map { it.text.lowercase() }
        val all = s.lists[word].orEmpty().lines().map { Plan.split(it, now) }; val new = all.filter { it.text.lowercase() !in open }
        val ids = if (new.isEmpty()) emptyList() else book.add(false, new)
        return ids to "$word: " + (if (new.size == 1) "1 task added" else "${new.size} tasks added") + if (new.size < all.size) ", ${all.size - new.size} already there" else ""
    }
}
