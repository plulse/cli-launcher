package local.clilauncher

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

class FeaturesTest : Screen() {
    private val store get() = Store(app)
    private fun opened() = generateSequence { shadowOf(a).nextStartedActivity }.toList()
    private fun result(code: Int, f: File) { android.app.Activity::class.java.getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, Intent::class.java).apply { isAccessible = true }.invoke(a, code, android.app.Activity.RESULT_OK, Intent().setData(Uri.fromFile(f))) }

    // ---- routines

    @Test fun routines() {
        assertTrue("none to begin with", store.routines.isEmpty() && "No routines yet" in type("routines")); shot("routines-none")
        assertTrue(type("routine work = note check welds, 2400/3, task call Sample").startsWith("work runs:"))
        assertEquals("every answer stays", "work\nsaved: check welds\n= 800\ntask added: call Sample", type("work")); shot("routine-ran")
        assertEquals("the next answer starts afresh", "= 2", type("1+1"))
        assertTrue(type("routine shop = note milk, eggs; spotify").startsWith("shop runs:")); assertEquals("shop\nsaved: milk, eggs\nopening spotify", type("SHOP")); assertTrue("milk, eggs" in Notebook(store).notes.map { it.text })
        type("routines"); shot("routines"); tap("shop"); tap("change"); assertEquals("routine shop = note milk, eggs; spotify", prompt.text.toString())
        prompt.setText("wo"); settle(); shot("routine-typing"); assertTrue("work" in texts() && "routine" in texts()); prompt.setText("")
        type("button 1 work"); assertTrue("work" in texts()); tap("work"); assertTrue(a.answer.startsWith("work\nsaved"))
        assertEquals("Routines only work on the main screen.", type("front 1 work"))
        assertEquals("deleted routine work", type("routine del work")); assertEquals("the word finds what it did before", "opening teams", type("work"))
    }

    @Test fun routinesAreCheckedFirst() {
        type("routine a1 = 1+1")
        for ((q, why) in listOf("routine today = 1+1" to "already does something", "routine spotify = 1+1" to "already does something", "routine b = a1" to "can't use another", "routine b = b" to "can't use another",
            "routine b = timer" to "needs more", "routine b = nosuchapp" to "Not found", "routine b = note milk, eggs" to "put ; between")) assertTrue("$q: ${a.answer}", why in type(q))
        assertEquals(setOf("a1"), store.routines.keys)
        // Made some other way, such as by restoring a file: still never goes round for ever.
        store.routines = mapOf("x1" to "x2\n1+1", "x2" to "x1"); assertEquals("x1\nx2 is a routine, so it was left out.\n= 2", type("x1"))
    }

    @Test fun routineWaitsForPermission() {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR); fake(CalendarContract.AUTHORITY)
        type("routine morning = 1+1, today, 2+2"); assertEquals("morning\n= 2", type("morning"))
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR); a.onRequestPermissionsResult(2, arrayOf(Manifest.permission.READ_CALENDAR), intArrayOf(0)); settle()
        assertEquals("morning\n= 2\nNothing on today.\n= 4", a.answer)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR); type("morning"); a.onRequestPermissionsResult(2, arrayOf(Manifest.permission.READ_CALENDAR), intArrayOf(-1)); settle()
        assertEquals("morning\n= 2\nThat needs permission for your calendar.\n= 4", a.answer)
    }

    // ---- replies

    private fun message(who: String, text: String, at: Long, action: String = "test.REPLY$at"): Note {
        val p = PendingIntent.getBroadcast(app, at.toInt(), Intent(action).setPackage(app.packageName), PendingIntent.FLAG_MUTABLE)
        val icon = android.graphics.drawable.Icon.createWithResource(app, android.R.drawable.ic_menu_send)
        val n = Notification.Builder(app, "c").setContentTitle(who).setContentText(text)
            .addAction(Notification.Action.Builder(icon, "Mark as read", p).build())
            .addAction(Notification.Action.Builder(icon, "Reply", p).addRemoteInput(RemoteInput.Builder("words").build()).build()).build()
        return Note("k$at", "com.google.android.apps.messaging", me, who, at, null, text, Reply.action(n))
    }
    private fun sent(action: String) = shadowOf(app).broadcastIntents.filter { it.action == action }.map { RemoteInput.getResultsFromIntent(it)?.getCharSequence("words").toString() }

    @Test fun replies() {
        NoteFeed.set(listOf(message("Sample Person", "Are you on site today?", 5), note("com.microsoft.office.outlook", "Sample: quote", 2))); settle()
        assertEquals("only where the app takes one", 1, texts().count { it == "reply" }); shot("reply-row")
        tap("reply"); assertTrue("Sample Person, in messages" in texts() && "Are you on site today?" in texts() && "reply> " in texts()); prompt.setText("today"); settle(); shot("reply-typing")
        assertFalse("words are not matched to apps or commands", "enter" in texts()); assertTrue(prompt.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT != 0)
        prompt.onEditorAction(EditorInfo.IME_ACTION_SEND); settle()
        assertEquals(listOf("today"), sent("test.REPLY5")); assertFalse("reply> " in texts()); assertEquals("passed to messages for Sample Person\ntoday", a.answer); shot("reply-sent")
        assertEquals("back to commands", "= 2", type("1+1")); assertEquals(1, sent("test.REPLY5").size)
    }

    @Test fun leavingAReplySendsNothing() {
        NoteFeed.set(listOf(message("Sample Person", "Hello", 6))); settle()
        fun begin() { tap("reply"); prompt.setText("half an answer"); settle(); assertTrue("reply> " in texts()) }
        fun over(how: String) { assertFalse(how, "reply> " in texts()); assertEquals(how, "", prompt.text.toString()) }
        begin(); tap("x"); assertTrue("the first x only clears", "reply> " in texts()); tap("x"); over("x twice")
        begin(); find("x")!!.performLongClick(); settle(); over("held x")
        begin(); tap("apps"); over("apps"); tap("close")
        begin(); tap("options"); over("options")
        begin(); screen.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); settle(); over("home")
        assertTrue(sent("test.REPLY6").isEmpty())
    }

    @Test fun replyToOneOfSeveral() {
        val gone = message("Second Sample", "Lunch?", 8)
        NoteFeed.set(listOf(message("First Sample", "Hi", 7), gone)); settle()
        tap("reply"); assertTrue("reply to which?" in texts()); shot("reply-which"); tap("Lunch?"); assertTrue("Second Sample, in messages" in texts())
        gone.reply!!.actionIntent.cancel(); prompt.setText("yes"); prompt.onEditorAction(EditorInfo.IME_ACTION_SEND); settle()
        assertTrue("no longer takes" in a.answer); assertEquals("the words are kept", "yes", prompt.text.toString()); assertTrue(sent("test.REPLY7").isEmpty())
    }

    // ---- events

    @Test fun events() {
        opened(); assertTrue(type("event 12 jan 2pm-4pm site meeting").contains("14:00 to 16:00: site meeting"))
        val i = opened().single(); assertEquals(Intent.ACTION_INSERT, i.action); assertEquals("site meeting", i.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals(2 * 3600_000L, i.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0) - i.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0))
        type("event 12 jan stocktake"); opened().single().let { assertTrue(it.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)); assertEquals(0L, it.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 1) % 86_400_000) }
        assertTrue(type("event site meeting").startsWith("Use: event")); assertTrue(opened().isEmpty())
    }

    // ---- settings backup

    @Test fun settingsComeBack() {
        type("routine work = 1+1, 2+2"); type("button 2 work"); type("alias tunes = spotify"); type("move spotify music"); type("transparency 70"); type("note not in the file")
        store.icons = 2; val before = store.favourites
        type("options"); tap("notes + backup"); tap("settings backup"); shot("backup"); tap("save to a file"); assertEquals(Intent.ACTION_CREATE_DOCUMENT, shadowOf(a).nextStartedActivityForResult.intent.action)
        val f = File(app.cacheDir, "s.json"); result(9, f); soon("settings saved"); assertFalse("not in the file" in f.readText())
        store.icons = 0; store.favourites = emptyList(); type("routine del work"); type("button 2 torch"); type("unalias tunes"); type("transparency 10"); type("routine later = 3+3"); type("note newer")
        result(10, f); soon("asks first") { "replace" in texts() }; shot("backup-ask"); assertEquals("nothing yet", 10, store.transparency); tap("cancel"); assertEquals(10, store.transparency)
        result(10, f); soon("asks again") { "replace" in texts() }; tap("replace")
        assertEquals(listOf(2, 70), listOf(store.icons, store.transparency)); assertEquals(before, store.favourites); assertEquals(mapOf("work" to "1+1\n2+2"), store.routines); assertEquals("work", store.buttons[1]); assertTrue("tunes" in store.aliases)
        assertEquals("notes are left alone", listOf("not in the file", "newer"), Notebook(store).notes.map { it.text })
        soon("settings restored"); assertTrue(texts().toString(), "settings restored" in texts() && "work" in texts()); assertEquals("work\n= 2\n= 4", type("work"))
    }

    @Test fun badFilesChangeNothing() {
        type("transparency 33"); val good = JSONObject(Backup.write(app, store, 5)); val f = File(app.cacheDir, "b.json"); val was = store.raw.all.toString()
        fun broken(f: (JSONObject) -> Unit) = JSONObject(good.toString()).also(f).toString()
        for (t in listOf("", "not json", "{}", "[1]", broken { it.put("format", 2) }, broken { it.getJSONObject("settings").put("icons", 9) }, broken { it.getJSONObject("settings").put("favourites", "x") },
            broken { it.getJSONObject("settings").put("routines", JSONObject().put("a", 1)) }, broken { it.remove("widgets") }, " ".repeat(Backup.BIGGEST + 5))) {
            f.writeText(t); type("version"); result(10, f); soon("refused: ${t.take(80)}") { "Nothing was changed" in a.answer }; assertEquals(was, store.raw.all.toString())
        }
    }

    @Test fun lostWidgetsAreNamed() {
        val o = JSONObject(Backup.write(app, store, 5)).put("widgets", org.json.JSONArray().put(JSONObject().put("id", 41).put("height", 90).put("kind", "a.b/a.b.C").put("name", "Sample Weather").put("width", "50").put("colour", true).put("swap", "")))
        store.widgets = listOf(Widget(7, 100)); assertEquals(listOf("sample weather"), Backup.put(app, store, Backup.read(o.toString())!!))
        assertEquals("what is there now stays", listOf(Widget(7, 100)), store.widgets); assertTrue(store.colourWidgets.isEmpty())
    }

    // ---- low batteries

    @Test fun lowBatteriesAreYellow() {
        val b = shadowOf(app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter); b.setEnabled(true); shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        b.setBondedDevices(listOf(20, 21).map { n -> app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.getRemoteDevice("00:11:22:33:44:$n").also { shadowOf(it).apply { setName("Sample $n"); setAlias("Sample $n"); setBatteryLevel(n); setConnected(true) } } }.toSet())
        open(); soon("21%"); assertEquals(listOf(WARN, FG), listOf("20%", "21%").map { (find(it) as android.widget.TextView).currentTextColor }); shot("gear-low")
    }
}
