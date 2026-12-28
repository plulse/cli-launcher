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

class ScreenNewTest : Screen() {
    @Test fun widgetsCanBeAddedArrangedAndRemoved() {
        val m = shadowOf(android.appwidget.AppWidgetManager.getInstance(app))
        fun provider(pkg: String, name: String, set: Boolean) = android.appwidget.AppWidgetProviderInfo().apply {
            provider = ComponentName(pkg, "$pkg.$name"); label = name; minHeight = 110 * app.resources.displayMetrics.density.toInt(); minWidth = 300; initialLayout = R.layout.cover
            if (set) configure = ComponentName(pkg, "$pkg.Setup")
            javaClass.getField("providerInfo").set(this, ActivityInfo().apply { packageName = pkg; this.name = "$pkg.$name"; nonLocalizedLabel = name; applicationInfo = app.applicationInfo })
        }
        val month = provider("com.samsung.android.calendar", "Month", false); val mail = provider("com.microsoft.office.outlook", "Agenda", false)
        listOf(month, mail).forEach { m.addInstalledProvidersForProfile(me, it) }
        // The simulated phone numbers every widget 0, where a real one counts up from 1.
        fun <T> field(o: Any, n: String) = o.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(o) as T
        val host = Shadow.extract<org.robolectric.shadows.ShadowAppWidgetHost>(field<Any>(field(a, "widgetSide"), "host"))
        host.setAppWidgetIdToAllocate(11); type("widgets"); tap("+ widget"); assertTrue("${texts()}", "+ calendar" in texts()); tap("+ calendar"); shot("widgets-choose")
        tap("month")
        val ask = shadowOf(a).nextStartedActivityForResult; assertEquals("android.appwidget.action.APPWIDGET_BIND", ask.intent.action)
        shadowOf(a).receiveResult(ask.intent, android.app.Activity.RESULT_CANCELED, null); settle(); assertEquals(0, Store(app).widgets.size); assertEquals(0, Store(app).pendingWidget)
        // Stands in for Android's own question, answered with yes.
        fun allow() { val i = shadowOf(a).nextStartedActivityForResult.intent
m.addBoundWidget(i.getIntExtra("appWidgetId", 0), listOf(month, mail).first { it.provider == i.getParcelableExtra("appWidgetProvider", ComponentName::class.java) })
            shadowOf(a).receiveResult(i, android.app.Activity.RESULT_OK, null); settle() }
        tap("month"); allow(); assertEquals("${texts()}", 1, Store(app).widgets.size)
        host.setAppWidgetIdToAllocate(12); tap("+ widget"); tap("+ outlook"); tap("agenda"); allow(); assertEquals(2, Store(app).widgets.size)
        fun cells(v: View = a.window.decorView): List<View> = if (!v.isShown) emptyList() else if (v.contentDescription in listOf("Month", "Agenda")) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { cells(v.getChildAt(it)) } else emptyList()
        // Green unless asked otherwise, one widget at a time, and kept after a restart.
        fun colourful(i: Int): Boolean { val c = cells()[i].parent as ViewGroup; val v = c.getChildAt(0); val b = Bitmap.createBitmap(c.width, c.height, Bitmap.Config.ARGB_8888)
            (v as ViewGroup).addView(View(a).apply { setBackgroundColor(0xFFFF8040.toInt()); tag = "paint" }); v.measure(View.MeasureSpec.makeMeasureSpec(c.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(c.height, View.MeasureSpec.EXACTLY)); v.layout(0, 0, c.width, c.height)
            c.draw(Canvas(b)); v.removeView(v.findViewWithTag("paint")); return android.graphics.Color.red(b.getPixel(c.width / 2, c.height / 2)) > 200 }
        tap("edit"); assertFalse(colourful(0)); cells()[0].performClick(); settle(); shot("widgets-colour"); tap("full colour"); assertTrue(colourful(0)); assertFalse("only that one", colourful(1)); assertEquals(setOf("11"), Store(app).colourWidgets)
        tap("green"); assertFalse(colourful(0))
        // A light widget has its shades swapped by itself, and the user can overrule that.
        fun host(i: Int) = (cells()[i].parent as ViewGroup).getChildAt(0) as ViewGroup
        fun shade(i: Int): Int { val c = cells()[i].parent as ViewGroup; val b = Bitmap.createBitmap(c.width, c.height, Bitmap.Config.ARGB_8888); c.draw(Canvas(b)); return android.graphics.Color.green(b.getPixel(c.width / 2, c.height / 2)) }
        val page = FrameLayout(a).apply { setBackgroundColor(-1); addView(TextView(a).apply { text = "09:00 Sample: site visit"; setTextColor(0xFF202020.toInt()); textSize = 18f }) }
        host(0).addView(page, FrameLayout.LayoutParams(-1, -1)); settle(); a.window.decorView.let { it.measure(View.MeasureSpec.makeMeasureSpec(it.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(it.height, View.MeasureSpec.EXACTLY)); it.layout(0, 0, it.width, it.height) }
        settle(); assertEquals(setOf("11"), Store(app).lightWidgets); assertTrue("white is now black: ${shade(0)}", shade(0) < 30); shot("widgets-light")
        tap("invert"); assertTrue(shade(0) > 200); assertEquals("no", Store(app).invertWidgets["11"]); tap("invert"); assertTrue(shade(0) < 30)
        host(0).removeView(page); tap("full colour"); val h = Store(app).widgets[0]; tap("taller"); assertEquals(h.height + 20, Store(app).widgets[0].height)
        tap("narrower"); tap("narrower"); assertEquals("50", Store(app).widgetWidths["${h.id}"])
        // Drag the corner: sideways must resize and not close the panel.
        val full = cells()[1].width; val grip = a.window.decorView.findViewWithTag<View>("resize"); val at = IntArray(2).also { grip.getLocationInWindow(it) }; val t0 = android.os.SystemClock.uptimeMillis()
        fun touch(k: Int, dx: Float, dy: Float) { a.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 50, k, at[0] + 20 + dx, at[1] + 20 + dy, 0)) }
        val before = Store(app).widgets[0].height; val d = a.resources.displayMetrics.density
        touch(MotionEvent.ACTION_DOWN, 0f, 0f); for (i in 1..5) touch(MotionEvent.ACTION_MOVE, full * .05f * i, 20 * d * i); touch(MotionEvent.ACTION_UP, full * .25f, 100 * d); settle()
        assertEquals("widgets", a.sideOpen); assertEquals("75", Store(app).widgetWidths["${h.id}"]); assertEquals((before + 100).toDouble(), Store(app).widgets[0].height.toDouble(), 2.0)
        tap("narrower"); cells()[0].performClick(); settle(); cells()[1].performClick(); settle(); tap("narrower"); tap("narrower"); shot("widgets-edit")
        fun left(v: View) = IntArray(2).also { v.getLocationInWindow(it) }
        assertEquals("two halves share a row", left(cells()[0])[1], left(cells()[1])[1]); assertTrue(left(cells()[1])[0] >= left(cells()[0])[0] + cells()[0].width)
        cells()[1].performClick(); settle(); cells()[0].performClick(); settle(); tap("down"); assertEquals(h.id, Store(app).widgets[1].id); tap("remove"); assertEquals(12, Store(app).widgets.single().id); assertTrue(Store(app).run { colourWidgets.isEmpty() && lightWidgets.isEmpty() && invertWidgets.isEmpty() }); assertFalse("its width goes too", "${h.id}" in Store(app).widgetWidths)
        tap("done"); open(); type("widgets"); assertEquals("kept after a restart", 1, Store(app).widgets.size); assertFalse("widget not available" in texts())
    }

    @Test fun middleButtonsCanBeChanged() {
        target("today").performLongClick(); settle(); shot("choose-button"); tap("weight"); assertTrue("weight" in texts())
        tap("weight"); assertEquals("weight ", prompt.text.toString()); prompt.setText("")
        type("button spotify"); tap("spotify"); assertEquals("opening spotify", a.answer)
        type("button tasks"); repeat(2) { tap("tasks"); assertEquals("notes", a.sideOpen); back(); assertEquals(null, a.sideOpen) }
        target("torch").performLongClick(); settle(); tap("reminders"); type("button 2 spotify"); type("version"); shot("buttons")
        open(); assertEquals("remembered", listOf("tasks", "spotify", "reminders"), Store(app).buttons); assertTrue("${texts()}", texts().takeLast(5) == listOf("apps", "tasks", "spotify", "reminders", "options"))
        tap("options"); tap("buttons"); tap("home buttons"); tap("button 3"); tap("timer"); tap("timer"); assertTrue("the timer choices open", "30" in texts()); tap("timer"); assertFalse("30" in texts())
        assertTrue(type("button 4 today").startsWith("Use: button 1 to 3"))
        // Someone coming from 1.4.0 keeps the one button they chose.
        app.getSharedPreferences("cli", 0).edit().remove("buttons").putString("button", "weight").commit(); assertEquals(listOf("weight", "timer", "torch"), Store(app).buttons)
    }

    @Test fun pictureStaysStillBehindAMovingSidebar() {
        a.useImage(picture()); settle(); settle(); type("transparency 100"); type("transparency sidebars 100"); prompt.setText("")
        val v = a.window.decorView; val t0 = android.os.SystemClock.uptimeMillis(); val y = v.height * 6 / 10
        fun look(): Int { val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); return b.getPixel(v.width / 10, y) }
        val still = look()
        fun at(k: Int, p: Float) { a.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + (p * 1000).toLong(), k, v.width * p, v.height * .3f, 0)); settle() }
        at(MotionEvent.ACTION_DOWN, .2f); for (p in listOf(.3f, .5f, .7f)) { at(MotionEvent.ACTION_MOVE, p); if (p > .4f) assertEquals("at $p", still, look()) }
        shot("moving"); at(MotionEvent.ACTION_UP, .9f)
    }

    @Test fun optionsPages() {
        val back = { (a.javaClass.superclass!!.takeIf { it == MainActivity::class.java } ?: MainActivity::class.java).getDeclaredMethod("back").apply { isAccessible = true }.invoke(a); settle() }
        type("options"); assertFalse("nothing to set up", "setup" in texts()); val on = android.provider.Settings.Secure.getString(app.contentResolver, "enabled_notification_listeners")
        android.provider.Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", ""); type("options"); assertTrue("setup" in texts()); shot("options-setup"); android.provider.Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", on)
        type("options"); tap("buttons"); tap("pull-down tiles"); tap("tile 1"); shot("tile-page"); assertTrue("< tiles" in texts())
        tap("< tiles"); assertTrue("tile 4" in texts()); back(); assertTrue("home buttons" in texts()); back(); assertTrue("other apps" in texts()); back(); assertFalse("back closes it", "other apps" in texts())
        tap("options"); tap("look"); tap("options"); assertFalse("the button closes any page", "app icons" in texts())
        type("options tiles"); assertTrue("tile 4" in texts()); type("options look"); assertTrue("app icons" in texts()); type("background"); assertTrue("app icons" in texts()); type("options menus"); assertTrue("when something is shared" in texts())
        prompt.setText("half"); settle(); back(); assertEquals("", prompt.text.toString()); assertTrue("typing is cleared first", "when something is shared" in texts())
        assertTrue("options, then look, home" in type("options nonsense")); (Cmd.PAGES.keys - "palace").forEach { p -> type("options $p"); assertTrue(p, texts().any { it.startsWith("< ") }) }
    }
    @Test fun optionsPanel() { tap("options"); shot("options"); tap("look"); shot("look"); tap("app icons"); assertEquals(1, Store(app).icons) }

    @Test fun coverWidgetDraws() {
        type("timer 10")
        // The size and density of the widget on the Flip 7's front screen, measured from a photo of it.
        RuntimeEnvironment.setQualifiers("w462dp-h511dp-land-320dpi"); val w = 832; val h = 742
        val v = CoverWidget.views(app).apply(app, FrameLayout(app))
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); v.layout(0, 0, w, h)
        shot("cover", v)
        assertEquals("2", v.findViewById<TextView>(R.id.count2).text.toString())
        // The widget is not on a screen here, so look at every text it holds.
        fun held(x: View): List<String> = when (x) { is TextView -> listOf(x.text.toString()); is ViewGroup -> (0 until x.childCount).flatMap { held(x.getChildAt(it)) }; else -> emptyList() }
        val t = held(v)
        assertTrue("$t", t.containsAll(listOf("phone", "tdv", "outlook", "spotify")))
        fun low(x: View): Int = if (x.visibility != View.VISIBLE) 0 else x.bottom + 0.coerceAtLeast(if (x is ViewGroup) (0 until x.childCount).maxOfOrNull { low(x.getChildAt(it)) - x.height } ?: 0 else 0)
        assertTrue("everything fits: ${low(v)}", low(v) <= h)
        assertFalse("private text must stay off the front screen: $t", t.any { "Sample" in it })
    }

    @Test fun coverPageFillsTheFrontScreen() {
        RuntimeEnvironment.setQualifiers("w462dp-h511dp-land-320dpi")
        val made = Robolectric.buildActivity(CoverActivity::class.java).setup(); val c = made.get(); val v = c.window.decorView; settle(); shot("cover-page", v)
        val t = texts(v); assertTrue("$t", t.containsAll(listOf("phone", "spotify", "prev", "play", "next", "5 min", "close")))
        assertTrue("Sample: quote" in t)
        fun press(s: String) { var x = find(s, v) ?: error("no $s in ${texts(v)}"); while (!x.hasOnClickListeners()) x = x.parent as View; x.performClick(); settle() }
        press("5 min"); assertTrue(Store(app).timerEnd > 0); assertTrue("stop" in texts(v)); press("stop"); assertEquals(0L, Store(app).timerEnd)
        press("spotify"); assertEquals("com.spotify.music", shadowOf(c).nextStartedActivity.component!!.packageName)
        // Locked: counts only, and an app opens only after unlocking.
        val k = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)); k.setKeyguardLocked(true); made.stop().start(); settle(); shot("cover-locked", v)
        assertTrue("${texts(v)}", texts(v).none { "Sample" in it }); press("spotify"); assertEquals(null, shadowOf(c).nextStartedActivity)
        press("close"); assertTrue(c.isFinishing)
    }

    @Test fun frontButtonsCanBeChanged() {
        assertEquals("front 1: torch", type("front 1 torch")); assertEquals("front 4: spotify", type("front 4 spotify")); type("front 3 tasks")
        assertTrue(type("front 2 weight").startsWith("weight won't work there")); assertTrue(type("front 5 torch").startsWith("Use: front 1 to 4")); assertTrue(type("front 2 zzz").startsWith("Not found"))
        tap("options"); tap("buttons"); tap("front screen"); tap("front 2"); shot("front-choose"); tap("today"); assertEquals(listOf("torch", "today", "tasks", "spotify"), Store(app).frontButtons)
        type("task order plate"); shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        val day = java.time.LocalDate.now(); val j = day.toEpochDay() + 2440588
        fake("com.android.calendar", arrayOf(1L, "Sample: site visit", day.atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), 0, j, j))
        RuntimeEnvironment.setQualifiers("w462dp-h511dp-land-320dpi")
        val made = Robolectric.buildActivity(CoverActivity::class.java).setup(); val c = made.get(); val v = c.window.decorView; settle()
        fun hit(s: String): View { var x = find(s, v) ?: error("no $s in ${texts(v)}"); while (!x.hasOnClickListeners()) x = x.parent as View; return x }
        fun press(s: String) { hit(s).performClick(); settle() }
        press("today"); assertTrue("${texts(v)}", "09:00 Sample: site visit" in texts(v)); shot("front-today", v); press("back"); assertTrue("phone" in texts(v))
        press("tasks"); press("[ ] order plate"); assertTrue(Store(app).tasks.single().done); press("back")
        press("spotify"); settle(); assertTrue("${texts(v)}", texts(v).none { "Not found" in it || "can't" in it })
        hit("torch").performLongClick(); settle(); shot("front-long", v); press("timer 10"); assertTrue("10 min" in texts(v)); press("10 min"); assertTrue("stop" in texts(v)); press("stop")
        // Locked, anything private waits for the phone to be unlocked, and going to sleep puts it away.
        press("today"); made.stop().start(); settle(); assertFalse("09:00 Sample: site visit" in texts(v))
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        press("today"); assertFalse("09:00 Sample: site visit" in texts(v)); press("tasks"); assertTrue(texts(v).none { "order plate" in it })
        press("close"); assertTrue(c.isFinishing)
    }

    @Test fun smallerScreenStillFits() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-420dpi"); Store(app).buttons = List(3) { "reminders" }; open(); type("apps"); shot("small")
        val edge = a.window.decorView.width
        fun walk(v: View) { val p = IntArray(2).also { v.getLocationInWindow(it) }; if (v.isShown) assertTrue("$v", p[0] + v.width <= edge); if (v is ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it)) } }
        walk(a.window.decorView)
    }

    @Test fun ankiPageStudiesADeck() {
        anki(Triple(11, q1, "$q1<hr id=answer>350 MPa [sound:a.mp3]"), Triple(12, q2, q2.replace("[...]", "7850 kg/m\u00b3")))
        tap("options"); tap("home screen"); tap("home panel"); shot("panels"); tap("[ ] anki"); assertEquals(listOf("favourites", "anki"), Store(app).pages)
        tap("tap to allow AnkiDroid"); assertEquals(Anki.ALLOW, shadowOf(a).lastRequestedPermission.requestedPermissions.single())
        shadowOf(app).grantPermissions(Anki.ALLOW); a.onRequestPermissionsResult(2, arrayOf(Anki.ALLOW), intArrayOf(0)); settle()
        soon("Work / Steel"); assertTrue("choose a deck" in texts()); shot("anki-decks"); tap("Work / Steel"); type("version"); soon("show answer"); shot("anki-question")
        assertEquals(listOf("1", "7"), FakeAnki.asked); assertTrue("${texts()}", "Yield strength of Grade 350?" in texts()); assertTrue("4 new, 1 learning, 2 due".let { it.replace("4 new", "2 new").replace("2 due", "4 due") } in texts())
        assertFalse("350 MPa" in texts() || "play" in texts()); tap("show answer"); shot("anki-answer"); assertTrue("${texts()}", "350 MPa" in texts() && "play" in texts())
        tap("good\n1d"); soon("show answer"); assertEquals(listOf(11L to 3), FakeAnki.graded); assertTrue("next card, face down: ${texts()}", "show answer" in texts() && texts().any { "[picture]" in it }); shot("anki-cloze")
        assertTrue("says how to see pictures", "pictures and sounds need Shizuku" in texts())
        // It is still there after leaving and coming back, and after a restart.
        open(); soon("show answer"); assertTrue("${texts()}", texts().any { it.startsWith("Density of steel is [...]") })
        // The card was answered in AnkiDroid meanwhile, so this grade must not land on another one.
        tap("show answer"); FakeAnki.cards = listOf(Triple(13L, "Newest", "Newest")); tap("easy\n4d"); soon("Newest"); assertEquals(1, FakeAnki.graded.size); assertTrue("${texts()}", "Newest" in texts() && texts().any { "grade was not used" in it })
        tap("show answer"); tap("again\n<1m"); soon("Nothing left to study in this deck for now."); assertTrue("Nothing left to study in this deck for now." in texts()); shot("anki-done")
    }

    @Test fun deckPicturesShowAndCanBeTurnedOff() {
        anki(Triple(12, q2, q2)); shadowOf(app).grantPermissions(Anki.ALLOW)
        val f = File(android.os.Environment.getExternalStorageDirectory(), "AnkiDroid/collection.media/beam one.png").apply { parentFile!!.mkdirs() }
        Bitmap.createBitmap(200, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366CC.toInt()) }.let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        Store(app).apply { pages = listOf("anki"); deck = 7 }; open(); soon("show answer"); shot("anki-picture")
        fun drawn() = texts().single { it.startsWith("Density") }.contains('\uFFFC')
        assertTrue("${texts()}", drawn()); assertFalse("pictures and sounds need Shizuku" in texts())
        tap("options"); tap("home screen"); shot("home-options"); tap("deck images"); assertFalse(Store(app).deckImages); soon("no picture") { !drawn() }; assertTrue("${texts()}", texts().none { "[picture]" in it }); assertFalse("pictures and sounds need Shizuku" in texts())
        assertEquals(null, Anki.media(app, "../../secret.png"))
        // With one page a swipe on it opens the sidebar, as before.
        flick(.2f, .9f); assertEquals("notes", a.sideOpen)
    }

    @Test fun laptopModePutsTheCardAboveTheFold() {
        val h = a.window.decorView.height; val crease = android.graphics.Rect(0, h / 2, a.window.decorView.width, h / 2)
        fun top(s: String) = IntArray(2).also { find(s)!!.getLocationInWindow(it) }[1]
        fun above(s: String) = assertTrue("$s is above the fold", top(s) >= 0 && top(s) + find(s)!!.height <= h / 2)
        fun below(s: String) = assertTrue("$s is below the fold", top(s) >= h / 2 && top(s) + find(s)!!.height <= top("> "))
        val q = "<span style='font-size:50px'><ruby>\u76ee\u7acb\u3064<rt>\u3081\u3060\u3064</rt></ruby></span>[sound:a.mp3]"
        val long = (1..40).joinToString("<br>") { "line $it" }
        anki(Triple(41, q, "$q<hr id=answer>to stand out<br>She stands out because she is tall.[sound:b.mp3]"), Triple(42, "Short", long)); FakeAnki.deck = "Core 2k/6k Japanese"; FakeAnki.counts = "[27,48,10]"
        Store(app).apply { pages = listOf("favourites", "anki"); page = "anki" }; open()
        a.folded(crease); settle(); shot("laptop-anki-allow"); below("tap to allow AnkiDroid"); above("AnkiDroid is not allowed yet.")
        shadowOf(app).grantPermissions(Anki.ALLOW); open(); a.folded(crease); soon("Core 2k/6k Japanese"); settle(); shot("laptop-anki-decks"); above("choose a deck"); below("Core 2k/6k Japanese")
        tap("Core 2k/6k Japanese"); type("version"); soon("show answer"); settle(); shot("laptop-anki-question")
        above("\u76ee\u7acb\u3064"); below("show answer"); below("play"); below("Core 2k/6k Japanese"); assertFalse("the clock's keys are gone: ${texts()}", "prev" in texts())
        // A tap on the card turns it. Opening and folding the phone keeps it as it was.
        target("\u76ee\u7acb\u3064").performClick(); settle(); shot("laptop-anki-answer"); above("\u76ee\u7acb\u3064"); above("to stand out\nShe stands out because she is tall."); below("play 1"); below("play 2"); below("good\n1d")
        val big = (find("\u76ee\u7acb\u3064") as TextView).textSize
        a.folded(null); settle(); assertTrue("${texts()}", "phone" !in texts() && "good\n1d" in texts() && "to stand out\nShe stands out because she is tall." in texts()); assertTrue(big > (find("\u76ee\u7acb\u3064") as TextView).textSize)
        a.folded(crease); settle(); tap("good\n1d"); soon("Short"); settle(); assertEquals(listOf(41L to 3), FakeAnki.graded); above("Short"); tap("show answer"); shot("laptop-anki-long")
        // Too long to fit, so it scrolls inside the card and the keys stay where they are.
        below("easy\n4d"); val card = find(texts().first { it.startsWith("line 1") })!!; var up = card.parent; while (up !is android.widget.ScrollView) up = up.parent
        assertTrue("it scrolls", up.canScrollVertically(1)); assertTrue(IntArray(2).also { up.getLocationInWindow(it) }[1] + up.height <= h / 2)
        tap("again\n<1m"); soon("Nothing left to study in this deck for now."); settle(); above("Nothing left to study in this deck for now."); shot("laptop-anki-done")
        // With favourites chosen, laptop mode is the clock as before.
        Store(app).page = "favourites"; open(); a.folded(crease); settle(); below("prev"); assertFalse("${texts()}", "Core 2k/6k Japanese" in texts())
    }

    @Test fun swipingTheBoxChangesPage() {
        install("AnkiDroid", Anki.PKG); Store(app).pages = listOf("favourites", "anki"); open()
        assertTrue("phone" in texts()); flick(.8f, .3f); assertEquals("anki", Store(app).page); assertEquals(null, a.sideOpen); assertFalse("phone" in texts()); assertTrue("tap to allow AnkiDroid" in texts())
        flick(.8f, .3f); assertEquals("favourites", Store(app).page); flick(.3f, .8f); assertEquals("anki", Store(app).page); flick(.3f, .8f); assertTrue("phone" in texts())
        flick(.5f, .52f); assertTrue("too short a swipe does nothing", "phone" in texts()); target("phone").performClick(); settle(); assertEquals("opening phone", a.answer)
        pull(.2f, .9f, .08f); assertEquals("elsewhere the sidebars still open", "notes", a.sideOpen); back()
        tap("options"); tap("home screen"); tap("home panel"); tap("[x] anki"); tap("[x] favourites"); assertEquals("One has to stay on.", a.answer); assertEquals(listOf("favourites"), Store(app).pages)
    }

    @Test fun missingAnkiDroidIsSaid() { Store(app).pages = listOf("anki"); open(); assertTrue("AnkiDroid is not installed." in texts()) }

    @Test fun notesFileIsSetUpInOptions() {
        SyncTest.Cloud.file = File.createTempFile("cloud", ".json"); SyncTest.Cloud.offline = false; SyncTest.Cloud.lose = false
        Robolectric.buildContentProvider(SyncTest.Cloud::class.java).create("cloud.test"); type("note check welds")
        tap("options"); tap("notes + backup"); tap("notes file"); shot("notes-file"); tap("new file")
        val i = shadowOf(a).nextStartedActivityForResult.intent; assertEquals(Intent.ACTION_CREATE_DOCUMENT, i.action); assertEquals("cli-notes.json", i.getStringExtra(Intent.EXTRA_TITLE))
        shadowOf(a).receiveResult(i, android.app.Activity.RESULT_OK, Intent().setData(android.net.Uri.parse("content://cloud.test/document/1"))); settle()
        assertTrue("check welds" in SyncTest.Cloud.file.readText()); ShadowLooper.idleMainLooper(21, TimeUnit.SECONDS); settle()
        assertTrue("${texts()}", texts().any { it.startsWith("cli-notes.json saved, checked") }); shot("notes-file-on")
        type("task order plate"); type("tasks"); settle(); shot("notes-synced"); assertTrue(texts().any { "cli-notes.json" in it })
        SyncTest.Cloud.offline = true; ShadowLooper.idleMainLooper(30, TimeUnit.SECONDS); settle(); Sync.check(app); settle(); shot("notes-offline"); assertTrue("${texts()}", texts().any { it.startsWith("not saved to cli-notes.json") }); Sync.forget(app)
    }

    @Test fun deckSoundsPlay() {
        val folder = File(android.os.Environment.getExternalStorageDirectory(), "AnkiDroid/collection.media").apply { mkdirs() }
        listOf("q one.mp3", "a&b.mp3", "c.mp3").forEach { File(folder, it).writeText(it) }
        val made = ArrayList<org.robolectric.shadows.ShadowMediaPlayer>()
        org.robolectric.shadows.ShadowMediaPlayer.setCreateListener { _, s -> made += s }
        org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider { org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(500, 0) }
        fun heard(n: Int) = soon("sound $n of ${made.size}") { made.size >= n }.also { settle(); assertEquals(n, made.size) }
        val q = "Say it [sound:q one.mp3]"
        anki(Triple(21, q, "$q<hr id=answer>hello [sound:a&amp;b.mp3] and [sound:c.mp3]"), Triple(22, "[sound:c.mp3]", "x")); shadowOf(app).grantPermissions(Anki.ALLOW)
        Store(app).apply { pages = listOf("favourites", "anki"); page = "anki"; deck = 7 }; open(); soon("show answer"); settle()
        assertEquals("coming home is silent", 0, made.size); assertFalse("pictures and sounds need Shizuku" in texts())
        tap("play"); heard(1)
        tap("show answer"); heard(2); shot("anki-sounds"); assertTrue("${texts()}", "hello and" in texts() && "play 2" in texts())
        ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS); heard(3); ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS); settle(); assertEquals("each once, without the question again", 3, made.size)
        tap("good\n1d"); soon("show answer"); heard(4); assertTrue("a card with only a sound", "play" in texts())
        tap("play"); heard(5); screen.pause(); settle(); assertEquals("leaving stops it", org.robolectric.shadows.ShadowMediaPlayer.State.END, made.last().state); screen.resume(); settle(); assertEquals(5, made.size)
        tap("options"); tap("home screen"); tap("deck sounds"); assertFalse(Store(app).deckSounds); tap("show answer"); settle(); assertEquals("only on tap", 5, made.size)
        // Speech made by AnkiDroid itself is marked, since its words are not given out.
        assertEquals("hi [speech]", CardText.show("hi [anki:play:q:0]") { null }.toString())
    }

    @Test fun lightAndDarkAreToldApart() {
        fun px(words: Int, back: Int, share: Double) = IntArray(1000) { if (it < 1000 * share) words else back }
        val white = -1; val black = 0xFF101010.toInt()
        assertEquals("dark words on white", true, Light.of(px(black, white, .15))); assertEquals("white words on dark", false, Light.of(px(white, black, .15)))
        assertEquals("white words on nothing", false, Light.of(px(white, 0, .1))); assertEquals("dark words on nothing", true, Light.of(px(black, 0, .1))); assertEquals("empty", null, Light.of(IntArray(1000)))
    }

    @Test fun cardTextIsCentredAndStaysInside() {
        val l = "The quick brown fox jumps over the lazy dog and keeps running".replace(" ", "&nbsp;"); val pic = android.graphics.drawable.ColorDrawable(-1).apply { setBounds(0, 0, a.dp(363), 90) }
        val s = CardText.show("<div style=\"text-align:right\">$l</div><ul><li>one <img src=a></li><li>two</li></ul><blockquote>end</blockquote>") { pic }
        assertFalse('\u00a0' in s); assertTrue("$s", "• two" in s.toString() && s.toString().endsWith("end"))
        val t = a.text(s, FG, 17f); val w = a.dp(363); t.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), 0); t.layout(0, 0, w, t.measuredHeight)
        for (i in 0 until t.layout.lineCount) { assertTrue(t.layout.getLineRight(i) <= w); val e = t.layout.getLineEnd(i); assertTrue("cut inside a word in $s", e == s.length || s[e - 1].isWhitespace() || s[e - 1] == '\uFFFC') }
        anki(Triple(31, l, "$l<hr id=answer><ul><li>first point</li><li>$l</li></ul>[sound:a.mp3]")); shadowOf(app).grantPermissions(Anki.ALLOW)
        Store(app).apply { pages = listOf("anki"); deck = 7 }; open(); soon("show answer"); tap("show answer"); shot("anki-centred")
        // A long deck name, as on the user's phone, must leave the counts whole.
        FakeAnki.deck = "Core 2k/6k Japanese"; FakeAnki.counts = "[27,1048,10]"; FakeAnki.cards = listOf(Triple(32L, "\u76ee\u7acb\u3064", "x")); open(); soon("show answer"); shot("anki-long-name")
        val v = find("10 new, 27 learning, 1048 due") as TextView; assertEquals(1, v.layout.lineCount); assertEquals(0, v.layout.getEllipsisCount(0)); assertTrue(v.layout.getLineRight(0) <= v.width)
        assertEquals(android.view.Gravity.CENTER_HORIZONTAL, v.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK)
        // Short cards are up to twice the size, and longer ones shrink to the normal one.
        fun size(q: String, n: String): Float { FakeAnki.cards = listOf(Triple(40L, q, "x")); open(); soon("show answer"); shot(n)
            val v = find(CardText.show(q) { null }.toString()) as TextView; val y = v.layout
            for (i in 0 until y.lineCount - 1) { val e = y.getLineEnd(i); assertTrue("cut inside a word: $q", v.text[e - 1].isWhitespace() || v.text[e - 1].code >= 0x2E80) }
            for (i in 0 until y.lineCount) assertTrue(y.getLineRight(i) <= v.width)
            return v.textSize / a.resources.displayMetrics.scaledDensity }
        assertEquals(34f, size("\u76ee\u7acb\u3064", "anki-size-kanji"), .1f)
        val some = size("\u5f7c\u5973\u306e\u8d64\u3044\u5e3d\u5b50\u306f\u4eba\u3054\u307f\u306e\u4e2d\u3067\u3082\u3068\u3066\u3082\u76ee\u7acb\u3064\u306e\u3067\u3059\u3050\u306b\u898b\u3064\u304b\u308a\u307e\u3057\u305f\u3002".repeat(2), "anki-size-sentence"); assertTrue("$some", some > 17 && some < 34)
        val word = size("internationalisation", "anki-size-word"); assertTrue("$word", word > 17 && word < 34)
        assertEquals(17f, size("The quick brown fox jumps over the lazy dog. ".repeat(9).trim(), "anki-size-long"), .1f)
        FakeAnki.deck = "Work::Steel"; FakeAnki.counts = null
    }

    @Test fun readingsGoAboveTheirWords() {
        fun over(s: CharSequence) = (s as android.text.Spanned).let { it.getSpans(0, it.length, Reading::class.java).sortedBy { r -> it.getSpanStart(r) }.map { r -> it.substring(it.getSpanStart(r), it.getSpanEnd(r)) to r.reading } }
        // The card in the user's photo of AnkiDroid, in the form Anki's furigana filter writes it.
        val line = "\u3053\u308c\u3092<ruby><rb>\u5f7c</rb><rt>\u304b\u308c</rt></ruby>\u306b<b><ruby><rb>\u5c4a</rb><rt>\u3068\u3069</rt></ruby>\u3051\u3066</b>\u304f\u3060\u3055\u3044\u3002"
        val s = CardText.show(line) { null }
        assertEquals("\u3053\u308c\u3092\u5f7c\u306b\u5c4a\u3051\u3066\u304f\u3060\u3055\u3044\u3002", s.toString()); assertEquals(listOf("\u5f7c" to "\u304b\u308c", "\u5c4a" to "\u3068\u3069"), over(s))
        val two = CardText.show("<ruby>\u6771<rp>(</rp><rt>\u3068\u3046</rt><rp>)</rp>\u4eac<rt>\u304d\u3087\u3046</ruby>!") { null }
        assertEquals("\u6771\u4eac!", two.toString()); assertEquals(2, over(two).size); assertEquals("x", CardText.show("<ruby>x<rt></rt></ruby>") { null }.toString())
        val word = "\u5c4a\u3051\u308b"
        anki(Triple(51, word, "$word<hr id=answer>[sound:a.mp3] [sound:b.mp3]<div class=\"kana\">\u3068\u3069\u3051\u308b</div><div style='font-family: Arial; font-size: 16px;'>Verb</div><div class=\"line\">$line</div><img src=\"x.jpg\">")); shadowOf(app).grantPermissions(Anki.ALLOW)
        FakeAnki.deck = "Core 2k/6k Japanese"; FakeAnki.counts = "[27,917,10]"; FakeAnki.css = ".card { font-size: 20px } .kana { font-size: 35px } .line { font-size: 40px }"; Store(app).apply { pages = listOf("favourites", "anki"); page = "anki"; deck = 7; deckImages = false }; open(); soon("show answer"); tap("show answer"); shot("anki-reading")
        FakeAnki.deck = "Work::Steel"; FakeAnki.counts = null
        assertTrue("${texts()}", texts().none { "[" in it || "(" in it } && "play 2" in texts())
        val v = find("\u3068\u3069\u3051\u308b\nVerb\n$s") as TextView; val y = v.layout; val n = y.getLineForOffset(v.text.indexOf('\u5f7c'))
        fun sized(w: String) = (v.text as android.text.Spanned).let { it.getSpans(it.indexOf(w), it.indexOf(w) + 1, Sized::class.java).singleOrNull()?.part }
        assertEquals("Verb is small, as in Anki", .4f, sized("Verb")!!, .01f); assertEquals(.875f, sized("\u3068\u3069")!!, .01f); assertEquals(null, sized("\u3053\u308c")); FakeAnki.css = ""
        assertTrue("room above the line for the reading", y.getLineBaseline(n) - y.getLineTop(n) >= v.textSize * (.92f + .5f * .88f)); for (i in 0 until y.lineCount) assertTrue(y.getLineRight(i) <= v.width)
    }

    @Test fun cardSizesAreRead() {
        fun sizes(html: String, css: String = ""): String { val m = Sizes.mark(html, css); return Regex("</?[a-z][^>]*>").replace(m, "").map { if (it.code in 0xE101..0xE4FF) "{${it.code - 0xE100}}" else "$it" }.joinToString("") }
        assertEquals("{20}a{10}b{20}c", sizes("a<span style=\"color:red;font-size:10px\">b</span>c")); assertEquals("{20}a{40}b", sizes("a<div class='x big'>b</div>", ".big{font-size:2em}"))
        assertEquals("{30}a{15}b", sizes("a<p><i>b</i></p>", "/* x */ .card { font-size: 30px; } @media (max-width: 9px) { .card { font-size: 5px } } p i, .no { font-size: 50% !important } i:hover { font-size: 1px }"))
        assertEquals("only inside its parent", "{20}a{12}b", sizes("<b class=w>a</b><div id=q><b class=w>b</b></div>", "#q .w { font-size: 9pt }")); assertEquals("{40}a{16}b", sizes("<h1>a</h1><font size=3>b</font>"))
        assertEquals("the part after the line starts afresh", "{20}a{20}b", sizes("a<hr id=answer>b")); assertEquals("broken pages are survived", "{20}a < b c", sizes("a < b </div></b>c"))
        val s = CardText.show(Sizes.mark("<h1>big</h1>same", "")) { null } as android.text.Spanned; assertEquals("big\nsame", s.toString()); assertEquals(.5f, s.getSpans(4, 5, Sized::class.java).single().part, .01f); assertEquals(0, s.getSpans(0, 3, android.text.style.RelativeSizeSpan::class.java).size)
    }

    @Test fun widgetColoursStayReadable() {
        fun seen(f: android.graphics.ColorFilter, c: Int): Int { val b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); Canvas(b).drawColor(0); Canvas(b).drawRect(0f, 0f, 1f, 1f, android.graphics.Paint().apply { color = c; colorFilter = f }); val p = b.getPixel(0, 0); assertEquals(0, android.graphics.Color.red(p)); return android.graphics.Color.green(p) }
        fun rgb(r: Int, g: Int, b: Int) = android.graphics.Color.rgb(r, g, b)
        // Colours measured from the user's share price, music and lamp widgets.
        val card = seen(Apps.WIDGET, rgb(34, 34, 34)); val up = seen(Apps.WIDGET, rgb(10, 165, 70)); val down = seen(Apps.WIDGET, rgb(235, 60, 70)); val white = seen(Apps.WIDGET, -1)
        assertTrue("$card $up $down $white", card < 25 && up > 110 && down > 110 && kotlin.math.abs(up - down) < 25 && white > 225 && white - up > 80 && white - down > 80)
        assertTrue("brighter than the icons' filter", up > seen(Apps.GREEN, rgb(10, 165, 70)) + 25)
        val page = seen(Apps.INVERTED, rgb(243, 246, 251)); val faint = seen(Apps.INVERTED, rgb(170, 175, 180)); assertTrue("$page $faint", page < 25 && faint > 125 && seen(Apps.INVERTED, rgb(30, 60, 120)) > 200)
    }

    private fun device(address: String, name: String, level: Int, here: Boolean = true): android.bluetooth.BluetoothDevice {
        val d = app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.getRemoteDevice(address)
        shadowOf(d).apply { setName(name); setAlias(name); setBatteryLevel(level); setConnected(here) }; return d
    }
    private fun changed(action: String) { app.sendBroadcast(Intent(action)); settle() }

    @Test fun bluetoothBatteries() {
        val b = shadowOf(app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter); b.setEnabled(true)
        val buds = device("00:11:22:33:44:01", "Sample Buds", 64); val watch = device("00:11:22:33:44:02", "Sample watch with a long name", 90)
        val mouse = device("00:11:22:33:44:03", "Mouse", -1); val away = device("00:11:22:33:44:04", "Speaker", 50, false)
        b.setBondedDevices(setOf(watch, buds, mouse, away))
        shadowOf(app).denyPermissions(android.Manifest.permission.BLUETOOTH_CONNECT); open()
        val phone = MainActivity::class.java.getDeclaredField("battery").apply { isAccessible = true }
        fun phoneShown() = (phone.get(a) as android.view.View).isShown
        assertTrue("without permission the phone's level stays", phoneShown() && "Sample Buds" !in texts())
        type("options home"); tap("bluetooth batteries"); assertEquals(android.Manifest.permission.BLUETOOTH_CONNECT, shadowOf(a).lastRequestedPermission.requestedPermissions.single())
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT); a.onRequestPermissionsResult(2, arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), intArrayOf(0))
        soon("Sample Buds"); assertTrue("64%" in texts() && "90%" in texts() && "Sample watch with a long name" in texts()); assertFalse("Mouse" in texts() || "Speaker" in texts() || phoneShown())
        fun at(s: String) = IntArray(2).also { find(s)!!.getLocationOnScreen(it) }
        val box = MainActivity::class.java.getDeclaredField("timerBox").apply { isAccessible = true }; fun timerWide() = (box.get(a) as android.view.View).width
        type("clear"); type("timer 90"); shot("gear-two"); val narrow = timerWide(); val clock = MainActivity::class.java.getDeclaredField("timer").apply { isAccessible = true }.get(a) as android.widget.TextView
        assertEquals("side by side", at("64%")[1], at("90%")[1]); assertTrue(at("64%")[0] < at("Sample watch with a long name")[0]); assertEquals("the timer still fits: ${clock.text}", 1, clock.lineCount)
        shadowOf(mouse).setBatteryLevel(20); shadowOf(mouse).setConnected(true); changed("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"); soon("Mouse"); shot("gear-three"); shadowOf(mouse).setBatteryLevel(-1)
        shadowOf(watch).setConnected(false); shadowOf(buds).setBatteryLevel(63); changed("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"); soon("63%"); assertFalse("90%" in texts()); shot("gear-one"); assertTrue("the timer grows back", timerWide() > narrow * 1.3)
        type("options home"); tap("bluetooth batteries"); soon("switched off") { phoneShown() }; tap("bluetooth batteries"); soon("63%")
        shadowOf(buds).setConnected(false); changed(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED); soon("back to the phone") { phoneShown() }
        shadowOf(buds).setConnected(true); b.setEnabled(false); changed(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED); assertTrue(phoneShown())
    }

    @Test fun inputLineCanBeCleared() {
        assertEquals("nothing to clear", null, find("x")); val tall = prompt.height
        prompt.requestFocus(); prompt.setText("spot"); settle(); shot("clear-line"); assertTrue("spotify is offered: ${texts()}", texts().count { it == "spotify" } == 2)
        assertEquals("the line does not jump", tall, prompt.height); assertTrue(find("x")!!.let { it.width >= a.dp(48) && it.height >= a.dp(48) })
        tap("x"); assertEquals("", prompt.text.toString()); assertEquals(null, find("x")); assertEquals("the matches go too", 1, texts().count { it == "spotify" }); assertTrue("ready for another try", prompt.isFocused)
        val keyboard = a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        shadowOf(a).setCurrentFocus(prompt) // the test library does not work this out for itself
        prompt.requestFocus(); keyboard.showSoftInput(prompt, 0); prompt.setText("map"); settle(); assertTrue(shadowOf(keyboard).isSoftInputVisible)
        find("x")!!.performLongClick(); settle(); assertEquals("", prompt.text.toString()); assertFalse("the keyboard closes", shadowOf(keyboard).isSoftInputVisible); assertFalse(prompt.isFocused)
        // The favourites stay behind the drawer, so only the drawer's own list is looked at.
        val drawer = MainActivity::class.java.getDeclaredField("drawer").apply { isAccessible = true }.get(a) as android.view.View
        a.showDrawer(true); prompt.setText("tea"); settle(); assertEquals(listOf(true, false), listOf("teams", "maps").map { it in texts(drawer) })
        tap("x"); assertTrue("the drawer stays, showing everything", a.drawerOpen && "maps" in texts(drawer))
    }
}
