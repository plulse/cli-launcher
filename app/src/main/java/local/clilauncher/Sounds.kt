package local.clilauncher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Plays a card's sounds one after another. [read] gives a file's bytes and may be slow. [failed] hears of one that would not play. */
class Sounds(c: Context, private val read: (String) -> ByteArray?, private val failed: () -> Unit) {
    private class Held(private val b: ByteArray) : MediaDataSource() {
        override fun getSize() = b.size.toLong()
        override fun readAt(at: Long, into: ByteArray, from: Int, most: Int): Int {
            if (at >= b.size) return -1
            return minOf(most, b.size - at.toInt()).also { b.copyInto(into, from, at.toInt(), at.toInt() + it) }
        }
        override fun close() {}
    }
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private val audio = c.getSystemService(AudioManager::class.java)
    private val kind = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    /** Music gets quieter for the length of the sound. A call or another player taking over stops it. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(kind).setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop() }, main).build()
    private var player: MediaPlayer? = null
    /** Only the latest request may make a sound. */
    private var turn = 0

    fun play(names: List<String>) { stop(); if (names.isNotEmpty()) next(names, turn) }

    fun stop() { turn++; drop(); audio.abandonAudioFocusRequest(focus) }
    fun close() { stop(); work.shutdown() }

    private fun drop() { player?.let { runCatching { it.release() } }; player = null }

    private fun next(names: List<String>, mine: Int) {
        if (names.isEmpty()) { stop(); return }
        work.execute {
            val b = runCatching { read(names[0]) }.getOrNull()
            main.post {
                if (mine != turn) return@post
                fun on(ok: Boolean) { if (mine != turn) return; drop(); if (!ok) failed(); if (mine == turn) next(names.drop(1), mine) }
                if (b == null) { on(false); return@post }
                val p = MediaPlayer(); player = p
                try {
                    p.setAudioAttributes(kind); p.setDataSource(Held(b))
                    p.setOnPreparedListener { if (mine == turn) { if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) it.start() else stop() } }
                    p.setOnCompletionListener { on(true) }; p.setOnErrorListener { _, _, _ -> on(false); true }
                    p.prepareAsync()
                } catch (e: Exception) { on(false) }
            }
        }
    }
}
