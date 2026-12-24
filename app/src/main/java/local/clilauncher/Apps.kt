package local.clilauncher

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Telephony
import android.telecom.TelecomManager

class App(val info: LauncherActivityInfo, val key: String, val label: String, val folder: String, val words: List<String>) {
    val pkg: String get() = info.componentName.packageName
    val user: UserHandle get() = info.user
}

class Apps(private val c: Context, private val store: Store) {
    private val launcher = c.getSystemService(LauncherApps::class.java)
    private val users = c.getSystemService(UserManager::class.java)
    private val icons = HashMap<String, Drawable>()

    @Volatile var all: List<App> = emptyList(); private set
    val visible get() = store.hidden.let { h -> all.filter { it.key !in h } }

    /** This user, and the work profile if there is one. */
    fun profiles() = launcher.profiles

    /** Reads every app. Slow enough to run off the main thread. */
    fun load(): List<App> {
        val moved = store.folders
        return launcher.profiles.flatMap { u -> runCatching { launcher.getActivityList(null, u) }.getOrDefault(emptyList()) }
            .filter { it.componentName.packageName != c.packageName }
            .map { i ->
                val other = i.user != Process.myUserHandle()
                val key = i.componentName.flattenToShortString() + if (other) "#" + users.getSerialNumberForUser(i.user) else ""
                val words = Search.words(i.componentName.packageName)
                App(i, key, i.label.toString().trim().lowercase() + if (other) " (work)" else "", moved[key] ?: guessFolder(i, other), words)
            }.sortedBy { it.label }
    }

    fun use(list: List<App>) { all = list }
    fun forgetIcons() = synchronized(icons) { icons.clear() }

    private fun guessFolder(i: LauncherActivityInfo, other: Boolean): String {
        if (other) return "work"
        val p = i.componentName.packageName.lowercase()
        fun has(vararg s: String) = s.any { p.contains(it) }
        return when {
            has("outlook", "teams", "office", "excel", "word", "onedrive", "tdv", "docs", "calendar", "calculator", "myfiles", "autodesk") -> "work"
            has("dialer", "contacts", "messag", "whatsapp", "orca", "telegram", "signal", "discord") -> "comms"
            else -> when (i.applicationInfo.category) {
                ApplicationInfo.CATEGORY_GAME -> "games"
                ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> "media"
                ApplicationInfo.CATEGORY_SOCIAL -> "comms"
                ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_MAPS -> "web"
                ApplicationInfo.CATEGORY_PRODUCTIVITY -> "work"
                else -> when {
                    has("camera", "gallery", "photo", "music", "video") -> "media"
                    has("chrome", "browser", "maps", "weather") -> "web"
                    i.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 -> "system"
                    else -> "other"
                }
            }
        }
    }

    /** Best match first. A hidden app is only found by its exact name. */
    fun find(q: String): List<App> {
        val alias = store.aliases
        val hidden = store.hidden
        return all.map { a -> a to Search.rank(a.label, a.words, q, alias.filterValues { it == a.key }.keys) }
            .filter { (a, r) -> r < Search.NONE && (r == 0 || a.key !in hidden) }
            .sortedBy { it.second }.map { it.first }
    }

    fun byKey(k: String) = all.find { it.key == k }
    fun byPackage(pkg: String, u: UserHandle) = all.find { it.pkg == pkg && it.user == u }

    fun open(a: App, options: Bundle? = null) = launcher.startMainActivity(a.info.componentName, a.user, null, options)
    fun details(a: App) = launcher.startAppDetailsActivity(ComponentName(a.pkg, a.info.componentName.className), a.user, null, null)

    /** Empty until this is the default home app, because Android only shares shortcuts with that one. */
    fun shortcuts(a: App): List<ShortcutInfo> = runCatching {
        if (!launcher.hasShortcutHostPermission()) return emptyList()
        val f = LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
        launcher.getShortcuts(LauncherApps.ShortcutQuery().setPackage(a.pkg).setQueryFlags(f), a.user).orEmpty().filter { it.isEnabled }.sortedBy { it.rank }
    }.getOrDefault(emptyList())

    /** "outlook new" finds the Outlook shortcut with a word starting with "new". */
    fun findShortcut(q: String): Pair<App, ShortcutInfo>? {
        val parts = q.trim().lowercase().split(' ').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val app = find(parts[0]).firstOrNull() ?: return null
        return shortcuts(app).find { s ->
            val label = name(s).lowercase().split(' ')
            parts.drop(1).all { w -> label.any { it.startsWith(w) } }
        }?.let { app to it }
    }

    fun name(s: ShortcutInfo) = (s.shortLabel ?: s.longLabel ?: s.id).toString()
    fun open(s: ShortcutInfo) = launcher.startShortcut(s, null, null)
    fun watch(cb: LauncherApps.Callback) = launcher.registerCallback(cb)
    fun unwatch(cb: LauncherApps.Callback) = launcher.unregisterCallback(cb)

    /** Slow the first time for each app, so call it off the main thread. */
    fun icon(a: App, green: Boolean): Drawable {
        val k = a.key + green
        synchronized(icons) { icons[k] }?.let { return it }
        var d = a.info.getIcon(0)
        if (green) {
            val mono = (d as? AdaptiveIconDrawable)?.monochrome
            if (mono != null) d = mono.mutate().apply { setTint(FG) }
            else d.mutate().colorFilter = GREEN
        }
        synchronized(icons) { icons[k] = d }
        return d
    }

    /** Phone, messages, TDV, Outlook, camera, Chrome, Maps and Spotify: whichever are installed. */
    fun firstFavourites(): List<String> {
        val dialer = c.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        val sms = runCatching { Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull()
        fun pkg(vararg names: String?) = names.firstNotNullOfOrNull { n -> all.find { it.pkg == n } }
        fun label(s: String) = all.find { it.label == s } ?: all.find { it.label.contains(s) }
        return listOf(
            pkg(dialer) ?: label("phone"), pkg(sms) ?: label("messages"), label("tdv") ?: label("tefco"), pkg("com.microsoft.office.outlook"),
            pkg("com.sec.android.app.camera") ?: label("camera"), pkg("com.android.chrome"), pkg("com.google.android.apps.maps"), pkg("com.spotify.music"),
        ).mapNotNull { it?.key }.distinct()
    }

    companion object {
        /** Turns any colours into shades of the theme's green. Used for icons. */
        val GREEN = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            0f, 0f, 0f, 0f, 0f,
            .28f, .55f, .09f, 0f, 0f,
            .08f, .16f, .03f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f)))
        /**
         * The same for widgets, with more contrast. Going by plain brightness, strong colours such as the red and green
         * of share prices come out too dark to read, so here every colour counts for more and what is nearly black is darkened.
         */
        val WIDGET = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            0f, 0f, 0f, 0f, 0f,
            0.368f, 0.874f, 0.322f, 0f, -41.4f,
            0.110f, 0.261f, 0.096f, 0f, -12.4f,
            0f, 0f, 0f, 1f, 0f)))
        /** For a widget made for a white page: light and dark are swapped first, so that it sits on black. */
        val INVERTED = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            0f, 0f, 0f, 0f, 0f,
            -0.644f, -0.644f, -0.644f, 0f, 488.1f,
            -0.193f, -0.193f, -0.193f, 0f, 145.9f,
            0f, 0f, 0f, 1f, 0f)))
    }
}
