package local.clilauncher

import android.annotation.SuppressLint
import android.content.pm.ShortcutInfo
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import java.util.concurrent.Executors

/** Every app: A to Z or in folders, as names or icons. */
@SuppressLint("ViewConstructor")
class Drawer(private val a: MainActivity, private val apps: Apps, private val store: Store) : LinearLayout(a) {
    private sealed interface Item
    private class Letter(val c: Char) : Item
    private class Folder(val name: String, val size: Int, val open: Boolean) : Item
    private class One(val app: App, val indent: Boolean) : Item
    private class Tiles(val apps: List<App>) : Item
    private class Actions(val app: App, val shortcuts: List<ShortcutInfo>) : Item

    private val count = a.text("", DIM)
    private val az = a.button("a-z") { store.byFolder = false; held = null; refresh() }
    private val dirs = a.button("folders") { store.byFolder = true; held = null; refresh() }
    private val pics = a.button("icons") { store.icons = (store.icons + 1) % 3; held = null; refresh() }
    private val rail = a.column()
    private val list = ListView(a)
    private val loader = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private var items: List<Item> = emptyList()
    private var counts: Map<Pair<String, Any>, Int> = emptyMap()
    private var held: App? = null
    var query = ""

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup?) = view(items[i])
    }

    init {
        orientation = VERTICAL
        addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(count, LayoutParams(0, WRAP, 1f)); addView(az); addView(dirs); addView(pics)
        })
        list.divider = null; list.adapter = adapter; list.selector = pressable(); list.isVerticalScrollBarEnabled = false
        addView(LinearLayout(a).apply { addView(list, LayoutParams(0, MATCH, 1f)); addView(rail, LayoutParams(a.dp(40), MATCH)) }, LayoutParams(MATCH, 0, 1f))
        rail.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            if (rail.childCount > 0 && e.actionMasked != MotionEvent.ACTION_CANCEL) {
                val i = (e.y / rail.height * rail.childCount).toInt().coerceIn(0, rail.childCount - 1)
                jump(rail.getChildAt(i).tag as Char)
            }
            true
        }
    }

    private fun letter(app: App) = app.label.firstOrNull()?.takeIf { it.isLetter() } ?: '#'
    fun jump(c: Char) { items.indexOfFirst { it is Letter && it.c == c }.let { if (it >= 0) list.setSelection(it) } }

    fun reset() { query = ""; held = null; list.setSelection(0) }

    fun refresh() {
        val visible = apps.visible
        val q = query.trim()
        val shown = if (q.isEmpty()) visible else apps.find(q)
        val hidden = store.hidden.size
        count.text = (if (shown.size == 1) "1 app" else "${shown.size} apps") + if (hidden > 0) ", $hidden hidden" else ""
        counts = NoteFeed.groups.associate { (it.pkg to it.user as Any) to it.items.size }
        mark(az, !store.byFolder); mark(dirs, store.byFolder); mark(pics, store.icons > 0)
        pics.text = listOf("icons", "colour", "green")[store.icons]
        pics.contentDescription = "icons: " + listOf("off", "colour", "green")[store.icons]

        items = buildList {
            if (q.isNotEmpty() || !store.byFolder) {
                if (store.icons > 0) tiles(shown)
                else {
                    var c: Char? = null
                    for (x in shown) {
                        if (q.isEmpty() && letter(x) != c) { c = letter(x); add(Letter(c)) }
                        add(One(x, false)); actions(x)
                    }
                }
            } else {
                val shut = store.closedFolders
                for ((name, inside) in shown.groupBy { it.folder }.toSortedMap()) {
                    add(Folder(name, inside.size, name !in shut))
                    if (name in shut) continue
                    if (store.icons > 0) tiles(inside) else inside.forEach { add(One(it, true)); actions(it) }
                }
            }
        }
        rail.removeAllViews()
        val letters = items.filterIsInstance<Letter>()
        rail.visibility = if (letters.size > 1) VISIBLE else GONE
        letters.forEach { l -> rail.addView(a.text(l.c.toString(), DIM, 13f).apply { gravity = Gravity.CENTER; tag = l.c; includeFontPadding = false }, LayoutParams(MATCH, 0, 1f)) }
        adapter.notifyDataSetChanged()
    }

    private fun mark(b: android.widget.TextView, on: Boolean) { b.background = pressable(on); b.setTextColor(if (on) HI else FG); b.isSelected = on }
    private fun MutableList<Item>.tiles(l: List<App>) = l.chunked(4).forEach { r -> add(Tiles(r)); r.forEach { actions(it) } }
    private fun MutableList<Item>.actions(x: App) { if (held?.key == x.key) add(Actions(x, apps.shortcuts(x).take(6))) }
    private fun hold(x: App): Boolean { held = if (held?.key == x.key) null else x; refresh(); return true }
    private fun badge(x: App) = counts[x.pkg to x.user]

    private fun view(i: Item): View = when (i) {
        is Letter -> a.text(i.c.toString(), DIM).apply { setPadding(a.dp(8), a.dp(2), 0, 0) }
        is Folder -> a.row((if (i.open) "- " else "+ ") + i.name + "/", i.size.toString()) {
            store.closedFolders = if (i.open) store.closedFolders + i.name else store.closedFolders - i.name; refresh()
        }
        is One -> a.row(i.app.label, badge(i.app)?.toString() ?: "", indent = if (i.indent) 32 else 8) { a.open(i.app) }.apply { setOnLongClickListener { hold(i.app) } }
        is Tiles -> LinearLayout(a).apply {
            i.apps.forEach { addView(tile(it), LayoutParams(0, WRAP, 1f)) }
            repeat(4 - i.apps.size) { addView(View(a), LayoutParams(0, 1, 1f)) }
        }
        is Actions -> actionView(i)
    }

    private fun tile(x: App) = a.column().apply {
        gravity = Gravity.CENTER_HORIZONTAL; setPadding(a.dp(2), a.dp(8), a.dp(2), a.dp(8)); background = pressable(); contentDescription = x.label
        val icon = ImageView(a)
        addView(FrameLayout(a).apply {
            addView(icon, FrameLayout.LayoutParams(a.dp(48), a.dp(48), Gravity.CENTER))
            badge(x)?.let { n ->
                addView(a.text(n.toString(), FG, 13f).apply {
                    setPadding(a.dp(5), 0, a.dp(5), 0); background = a.outline().apply { setColor(Color.BLACK); setStroke(a.dp(1), FG) }
                }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END))
            }
        }, LayoutParams(a.dp(60), a.dp(52)))
        addView(a.text(x.label, FG, 13f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER })
        val green = store.icons == 2
        if (green) icon.background = a.outline().apply { cornerRadius = a.dp(14).toFloat() }
        loader.execute { val d = runCatching { apps.icon(x, green) }.getOrNull(); main.post { icon.setImageDrawable(d) } }
        setOnClickListener { a.open(x) }; setOnLongClickListener { hold(x) }
    }

    private fun actionView(i: Actions): View {
        val x = i.app
        val fav = x.key in store.favourites
        val all = i.shortcuts.map { s -> apps.name(s).lowercase() to { a.openShortcut(x, s) } } + listOf(
            (if (fav) "- favourite" else "+ favourite") to { store.favourites = if (fav) store.favourites - x.key else store.favourites + x.key; held = null; refresh(); a.showFavourites() },
            "hide" to { store.hidden = store.hidden + x.key; held = null; refresh(); a.showFavourites() },
            "app info" to { a.details(x) },
            "uninstall" to { a.uninstall(x) },
        )
        return a.column().apply {
            background = a.outline(); setPadding(a.dp(4), 0, a.dp(4), 0)
            all.chunked(2).forEach { pair ->
                addView(LinearLayout(a).apply { pair.forEach { (t, f) -> addView(a.row(t) { f() }, LayoutParams(0, WRAP, 1f)) }; if (pair.size == 1) addView(View(a), LayoutParams(0, 1, 1f)) })
            }
        }
    }
}
