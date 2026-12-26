package local.clilauncher

import android.app.AlarmManager
import android.app.Notification
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

class ScreenTest : Screen() {
    @Test fun homeShowsPanels() {
        val t = texts()
        shot("home")
        for (s in listOf("outlook 2", "Sample: quote", "messages", "phone", "tdv", "spotify", "off", "Type help for commands.")) assertTrue("$s in $t", s in t)
        assertEquals(8, Store(app).favourites.size)
    }

    @Test fun promptAnswers() {
        assertEquals("= 800", type("2400/3"))
        assertEquals("saved: check welds", type("note check welds"))
        assertEquals("1. check welds", type("notes"))
        assertEquals("deleted: check welds", type("note del 1"))
        assertTrue(type("zzz").startsWith("Not found: zzz"))
        assertTrue(type("version").startsWith("CLI Launcher ${BuildConfig.VERSION_NAME}"))
        type("help"); shot("help")
        assertEquals("", prompt.text.toString())
    }

    @Test fun opensTheAppItSaysItWill() {
        prompt.setText("ca"); settle(); shot("typing")
        val first = texts().let { it[it.indexOf("enter") - 1] }
        assertEquals("opening $first", type("ca"))
        assertEquals("opening spotify", type("music"))
        // A command that is also part of an app name must not be marked as opening the app.
        prompt.setText("apps"); assertFalse("enter" in texts())
    }

    @Test fun aliasAndMoveAreRemembered() {
        assertEquals("welding now finds my files", type("alias welding = my files"))
        assertEquals("opening my files", type("welding"))
        type("move tdv drawings")
        open(); type("apps"); tap("folders")
        assertTrue("- drawings/" in texts()); shot("folders")
        assertEquals("opening my files", type("welding"))
    }

    @Test fun timerSetsAnAlarmAndRings() {
        assertEquals("timer set for 10 min", type("timer 10"))
        val am = shadowOf(app.getSystemService(AlarmManager::class.java))
        assertEquals(1, am.scheduledAlarms.size)
        assertTrue(texts().any { it.matches(Regex("(10:00|9:\\d\\d)")) })
        TimerReceiver().onReceive(app, Intent())
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        assertEquals("Timer done", nm.allNotifications.single().extras.getString(Notification.EXTRA_TITLE))
        assertEquals("timer off", type("timer off")); assertEquals(0, am.scheduledAlarms.size)
    }

    @Test fun drawerListsHidesAndFavourites() {
        tap("apps"); assertTrue(a.drawerOpen); assertTrue("15 apps" in texts()); shot("drawer")
        target("calculator").performLongClick(); settle(); shot("held")
        tap("+ favourite"); assertEquals(9, Store(app).favourites.size)
        target("calculator").performLongClick(); settle(); tap("hide")
        assertTrue("14 apps, 1 hidden" in texts())
        prompt.setText("zzz"); settle(); assertTrue("0 apps, 1 hidden" in texts())
        type("unhide"); assertFalse(a.drawerOpen); tap("apps"); assertTrue("15 apps" in texts())
        screen.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); assertFalse(a.drawerOpen)
    }

    @Test fun iconsToggle() {
        type("icons"); settle(); shot("icons"); assertTrue("still a list, with its letters: ${texts()}", texts().containsAll(listOf("c", "calculator", "calendar"))); assertTrue(find("calendar")!!.let { IntArray(2).also(it::getLocationInWindow) }[1] > find("calculator")!!.let { IntArray(2).also(it::getLocationInWindow) }[1]); assertEquals(1, Store(app).icons); assertTrue(a.drawerOpen)
        tap("colour"); settle(); assertEquals(2, Store(app).icons); shot("green")
        tap("green"); assertEquals(0, Store(app).icons)
    }

    @Test fun swipeUpBringsUpTheKeyboard() {
        val v = a.window.decorView; val x = v.width / 2f; val y = v.height * .6f
        fun touch(k: Int, y: Float) = a.dispatchTouchEvent(MotionEvent.obtain(0, 0, k, x, y, 0))
        touch(MotionEvent.ACTION_DOWN, y); touch(MotionEvent.ACTION_MOVE, y - 200); touch(MotionEvent.ACTION_UP, y - 400); settle()
        assertFalse(a.drawerOpen); assertTrue(prompt.hasFocus())
        assertTrue(shadowOf(app.getSystemService(android.view.inputmethod.InputMethodManager::class.java)).isSoftInputVisible)
        tap("apps"); assertTrue(a.drawerOpen)
    }

    @Test fun setupAppearsWhenAccessIsMissing() {
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "")
        open(); shot("setup")
        assertTrue("tap to allow notifications" in texts()); assertTrue("tap to allow" in texts())
    }

    @Test fun groupSummariesAreNotCountedTwice() {
        fun sbn(id: Int, summary: Boolean): StatusBarNotification {
            val n = Notification.Builder(app, "c").setSmallIcon(R.drawable.ic_fg).setContentTitle("n$id").setGroup("g").setGroupSummary(summary).build()
            return StatusBarNotification("p", "p", id, null, 1, 1, 0, n, me, id.toLong())
        }
        assertEquals(listOf("n1", "n2"), NoteListener.pick(listOf(sbn(0, true), sbn(1, false), sbn(2, false))).map { it.title })
        assertEquals(listOf("n0"), NoteListener.pick(listOf(sbn(0, true))).map { it.title })
    }

    @Test fun licencesOfEveryPart() {
        type("options"); tap("licences"); shot("licences")
        for ((part, words) in listOf("CLI Launcher" to "Copyright (c) 2026 plulse", "Hack font" to "Bitstream Vera", "Shizuku API" to "Copyright (c) Rikka", "Android and Kotlin libraries" to "Version 2.0, January 2004")) {
            tap(part); val t = texts(); if (part == "Hack font") shot("licence"); assertTrue("$t", t.any { words in it }); assertTrue("$t", t.any { "AS IS" in it }); tap("< licences")
        }
        tap("< options"); type("options licenses"); assertTrue("${texts()}", "Hack font" in texts())
    }

    @Test fun quietAppsFoldIntoOneLine() {
        assertTrue(type("quiet").startsWith("No quiet apps")); assertEquals("messages is not quiet.", type("loud messages")); assertTrue(type("quiet zzz").startsWith("Not found"))
        assertTrue(type("quiet outlook").startsWith("outlook is quiet")); var t = texts(); shot("quiet"); assertTrue("$t", t.containsAll(listOf("messages", "+ quiet", "outlook 2"))); assertFalse("$t", "Sample: quote" in t)
        assertEquals("nothing is taken away", 3, NoteFeed.groups.sumOf { it.items.size })
        tap("+ quiet"); shot("quiet-open"); assertTrue("Sample: quote" in texts()); tap("- quiet"); assertFalse("Sample: quote" in texts())
        type("quiet messages"); assertTrue("all of them quiet: ${texts()}", "messages, outlook 2" in texts()); assertFalse("none" in texts()); type("loud messages")
        NoteFeed.set(NoteFeed.groups.flatMap { it.items } + note("com.microsoft.office.outlook", "Sample: newest", 9)); assertEquals("the front screen has quiet ones last", listOf("com.google.android.apps.messaging", "com.microsoft.office.outlook"), NoteFeed.inOrder(app).map { it.pkg })
        open(); assertTrue("kept after a restart", "+ quiet" in texts()); type("quiet"); shot("quiet-list"); assertTrue("$t", "< home screen" in texts())
        assertTrue(a.window.decorView.let { "outlook" in texts(it) }); type("loud outlook"); assertTrue("Sample: newest" in texts()); assertFalse("+ quiet" in texts()); assertTrue(Store(app).quiet.isEmpty())
        // One that is not in the list of apps.
        NoteFeed.set(listOf(note("com.example.shop", "Sample: sale", 1))); settle(); assertTrue(type("quiet com.example").startsWith("com.example.shop is quiet")); assertTrue("+ quiet" in texts()); assertEquals("com.example.shop is loud again", type("loud com.example")); type("quiet messages"); type("quiet"); tap("quiet"); assertTrue("tapping it in the list: ${Store(app).quiet}", Store(app).quiet.isEmpty())
    }

    @Test fun buttonsUnderThePrompt() {
        val t = texts(); assertTrue("$t", t.containsAll(listOf("apps", "today", "timer", "torch", "options")))
        type("note check welds"); type("tasks"); assertTrue("1. check welds" in texts()); back(); assertFalse("1. check welds" in texts())
        tap("timer"); shot("timers"); tap("15"); assertEquals("timer set for 15 min", a.answer)
        val low = a.window.decorView.height - IntArray(2).also { prompt.getLocationInWindow(it) }[1] - prompt.height
        assertTrue("the prompt sits above the buttons", low >= 44 * a.resources.displayMetrics.density)
    }
}
