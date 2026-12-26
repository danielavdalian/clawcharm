package app.clawcharm.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.clawcharm.shared.Changes
import app.clawcharm.shared.language.tr

/** Hace sonar los audios del chat, de uno en uno: los tuyos, también antes de mandarlos, y los de tu agente. No los guarda en el móvil, solo en memoria mientras el chat está abierto. */
object NotePlayer {
    /** El que acabas de grabar. */
    const val MINE = "mine"
    /** El que está puesto: sonando, en pausa o bajando. */
    private var now = ""
    private var player: MediaPlayer? = null
    /** Está puesto, pero todavía no puede sonar. */
    private var waiting = false
    /** Lo que responda una petición anterior ya no interesa. */
    private var turn = 0
    private val kept = LinkedHashMap<String, ByteArray>()
    private var am: AudioManager? = null
    private var asked: AudioFocusRequest? = null
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private const val KEEP = 16 * 1024 * 1024

    fun loading(key: String) = key == now && waiting
    fun playing(key: String) = key == now && !waiting && player?.isPlaying == true
    fun at(key: String) = if (key == now && !waiting) player?.currentPosition ?: 0 else 0
    /** Lo que dura, si ya se sabe. */
    fun length(key: String) = if (key == now && !waiting) player?.duration?.coerceAtLeast(0) ?: 0 else 0

    /** Lo pone en marcha o en pausa. [get]: de dónde sale, si no se tiene ya; devuelve el audio o por qué no puede. */
    fun toggle(c: Context, key: String, get: (done: (ByteArray?, String?) -> Unit) -> Unit) {
        val m = player
        if (key == now && waiting) return stop()
        if (key == now && m != null) { if (m.isPlaying) { m.pause(); leave() } else play(m); Changes.tell(); return }
        stop(); now = key; waiting = true; val t = turn; val app = c.applicationContext
        am = app.getSystemService(AudioManager::class.java)
        fun failed(why: String?) { stop(); Toast.makeText(app, why ?: tr("El móvil no entiende ese audio."), Toast.LENGTH_LONG).show() }
        fun open(b: ByteArray) {
            val p = MediaPlayer(); player = p
            p.setOnPreparedListener { if (t == turn) { waiting = false; play(p); Changes.tell() } }
            // Al acabar vuelve al principio, listo para oírlo otra vez.
            p.setOnCompletionListener { if (t == turn) { p.seekTo(0); leave(); Changes.tell() } }
            p.setOnErrorListener { _, _, _ -> if (t == turn) { kept.remove(key); failed(null) }; true }
            try { p.setAudioAttributes(attrs); p.setDataSource(Source(b)); p.prepareAsync() } catch (e: Exception) { failed(null) }
        }
        val had = kept[key]
        if (had != null) open(had) else get { b, why -> if (t == turn) { if (b == null) failed(why) else { if (key != MINE) keep(key, b); open(b) } } }
        Changes.tell()
    }
    fun seek(key: String, ms: Int) { if (key == now && !waiting) player?.seekTo(ms) }
    /** Lo quita. Con [key], solo si es ese. */
    fun stop(key: String = now) {
        if (key != now || now.isEmpty()) return
        turn++; now = ""; waiting = false; player?.release(); player = null; leave(); Changes.tell()
    }
    /** El chat se cierra: no queda nada. */
    fun close() { stop(); kept.clear() }

    /** Lo tiene a mano, para no pedirlo. Solo con el chat abierto: al cerrarlo se olvida. */
    fun keep(key: String, b: ByteArray) {
        kept[key] = b
        while (kept.size > 1 && kept.values.sumOf { it.size } > KEEP) kept.remove(kept.keys.first())
    }
    private fun play(m: MediaPlayer) {
        leave()
        asked = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).setOnAudioFocusChangeListener({ f ->
            if (f == AudioManager.AUDIOFOCUS_LOSS || f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) player?.let { if (!waiting && it.isPlaying) { it.pause(); leave(); Changes.tell() } }
        }, Handler(Looper.getMainLooper())).build().also { am?.requestAudioFocus(it) }
        m.start()
    }
    private fun leave() { asked?.let { am?.abandonAudioFocusRequest(it) }; asked = null }

    private class Source(private val b: ByteArray) : MediaDataSource() {
        override fun getSize() = b.size.toLong()
        override fun close() {}
        override fun readAt(pos: Long, out: ByteArray, off: Int, n: Int): Int {
            if (pos >= b.size) return -1
            val k = minOf(n, b.size - pos.toInt()); System.arraycopy(b, pos.toInt(), out, off, k); return k
        }
    }
}
