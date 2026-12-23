package local.clilauncher

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.view.KeyEvent
import java.io.File

/** The picture behind the home screen. It is a private copy, so the original can be moved or deleted. */
object Background {
    const val BLACK = 0
    const val GREEN = 1
    const val COLOUR = 2
    val names = listOf("black", "green", "colour")

    private fun file(c: Context) = File(c.filesDir, "background.jpg")
    fun exists(c: Context) = file(c).exists()
    fun load(c: Context): Bitmap? = BitmapFactory.decodeFile(file(c).path)

    /** Slow, so call it off the main thread. Throws if the picture can't be read. */
    fun copy(c: Context, from: Uri) {
        val m = c.resources.displayMetrics
        val longest = maxOf(m.widthPixels, m.heightPixels, 1000)
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, from)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = longest.toFloat() / maxOf(info.size.width, info.size.height)
            if (k < 1) d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
        val part = File(c.filesDir, "background.part")
        part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        check(part.renameTo(file(c)))
    }

    /** Green turns the picture into shades from black to the theme's green. Brightness is 10 to 100. */
    fun filter(mode: Int, brightness: Int): ColorMatrixColorFilter {
        val b = brightness / 100f
        if (mode != GREEN) return ColorMatrixColorFilter(ColorMatrix().apply { setScale(b, b, b, 1f) })
        fun row(k: Float) = floatArrayOf(.299f * k * b, .587f * k * b, .114f * k * b, 0f, 0f)
        return ColorMatrixColorFilter(ColorMatrix(row(0f) + row(0xEB / 255f) + row(0x46 / 255f) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
    }
}

/** What is playing. Reading the title needs notification access. The buttons work without it. */
class Music(private val c: Context, private val changed: () -> Unit) {
    private val sessions = c.getSystemService(MediaSessionManager::class.java)
    private var now: MediaController? = null
    private val each = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(s: PlaybackState?) = changed()
        override fun onMetadataChanged(m: MediaMetadata?) = changed()
        override fun onSessionDestroyed() = follow(null)
    }
    private val list = MediaSessionManager.OnActiveSessionsChangedListener { follow(it?.firstOrNull()) }

    fun start() {
        stop()
        val me = ComponentName(c, NoteListener::class.java)
        try { sessions.addOnActiveSessionsChangedListener(list, me); follow(sessions.getActiveSessions(me).firstOrNull()) } catch (e: SecurityException) { follow(null) }
    }
    fun stop() { runCatching { sessions.removeOnActiveSessionsChangedListener(list) }; now?.unregisterCallback(each); now = null }
    private fun follow(m: MediaController?) { now?.unregisterCallback(each); now = m; m?.registerCallback(each); changed() }

    val playing get() = now?.playbackState?.state == PlaybackState.STATE_PLAYING
    val title: String? get() = now?.metadata?.let { m ->
        listOfNotNull(m.getString(MediaMetadata.METADATA_KEY_TITLE), m.getString(MediaMetadata.METADATA_KEY_ARTIST)).filter { it.isNotBlank() }.joinToString(" - ").ifEmpty { null }
    }

    @SuppressLint("NewApi")
    fun press(key: Int) {
        val a = c.getSystemService(AudioManager::class.java)
        a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key)); a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }
}
