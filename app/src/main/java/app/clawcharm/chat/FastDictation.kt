package app.clawcharm.chat

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.clawcharm.calls.domain.MicFormat
import app.clawcharm.calls.domain.UlawDown
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.openclaw.Transcription
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import kotlin.math.sqrt
import org.json.JSONObject

/**
 * Pasa una nota ya grabada por la escucha en directo de tu OpenClaw, diez veces más deprisa que al hablar.
 * Tarda uno o dos segundos; mandarle el archivo para que lo transcriba puede costar medio minuto.
 */
class FastDictation private constructor(private val gw: Gw, private val service: String, private val audio: ByteArray, private val done: (String?) -> Unit) {
    private var id = ""
    private var feeding = false
    private var said = ""; private var part = ""
    private var at = 0; private var flying = 0
    private var touched = 0L; private var fed = 0L
    private var over = false
    private val now get() = SystemClock.elapsedRealtime()

    private fun start() {
        live += this
        h.postDelayed({ end(null) }, 20_000L + audio.size / 8 / 4)
        open(Language.chosen)
    }
    private fun open(hint: Boolean) {
        Transcription.open(gw, service, if (hint) Language.talk else null, 10_000) { o, e ->
            if (over) { if (o != null) shut(o.id); return@open }
            if (o == null) { if (hint && e?.code != "CLOSED") open(false) else end(null); return@open }
            id = o.id
            if (id.isEmpty() || !o.fits) { end(null); return@open }
            if (early.remove(id)) go()
        }
    }
    private fun go() { if (!feeding) { feeding = true; feed() } }
    private fun feed() {
        if (over) return
        if (at < audio.size) {
            if (flying < 12) {
                val b = audio.copyOfRange(at, minOf(at + CHUNK, audio.size)); at += b.size; flying++
                Transcription.send(gw, id, b) { _, e -> flying--; if (e != null) end(null) }
            }
            h.postDelayed(::feed, CHUNK / 8L / 10); return
        }
        if (fed == 0L) { fed = now; touched = maxOf(touched, fed) }
        if (part.isEmpty() && now - touched > 900 || now - fed > 8000) end("$said $part".trim()) else h.postDelayed(::feed, 100)
    }
    private fun heard(p: JSONObject) {
        touched = now
        when (p.optString("type")) {
            "ready" -> go()
            "partial" -> part = p.optString("text")
            "transcript" -> p.optString("text").trim().let { if (it.isNotEmpty()) { said = "$said $it".trim(); part = "" } }
            "error", "close" -> end(null)
        }
    }
    private fun shut(s: String) = Transcription.close(gw, s)
    /** null: no ha podido; vacío: no había palabras. */
    private fun end(text: String?) { if (over) return; over = true; live -= this; if (live.isEmpty()) early.clear(); if (id.isNotEmpty()) shut(id); done(text) }

    companion object {
        private const val CHUNK = 1600 // 200 ms
        private val h = Handler(Looper.getMainLooper())
        private val live = mutableListOf<FastDictation>()
        /** «Lista» puede llegar antes que la respuesta que dice de quién es. */
        private val early = HashSet<String>()
        fun event(p: JSONObject): Boolean {
            val id = p.optString("transcriptionSessionId"); if (id.isEmpty() || live.isEmpty()) return false
            live.firstOrNull { it.id == id }?.let { it.heard(p); return true }
            if (p.optString("type") == "ready") early += id
            return false
        }

        /** [done] recibe el texto, vacío si no se oye a nadie, o null si no ha podido. */
        fun of(gw: Gw, service: String, ogg: ByteArray, done: (String?) -> Unit) {
            Thread {
                val pcm = runCatching { decode(ogg) }.getOrNull()
                h.post {
                    if (pcm == null || pcm.isEmpty()) return@post done(null)
                    // El silencio del final hace que cierre la última frase.
                    val sound = UlawDown().ulaw(pcm) + ByteArray(12_000) { 0xff.toByte() }
                    FastDictation(gw, service, sound) { t -> done(if (t.isNullOrEmpty() && voiced(pcm)) null else t) }.start()
                }
            }.start()
        }
        private fun voiced(s: ShortArray): Boolean {
            var loud = 0
            for (i in 0 until s.size / MicFormat.FRAME) { var e = 0.0; for (k in 0 until MicFormat.FRAME) { val v = s[i * MicFormat.FRAME + k].toDouble(); e += v * v }; if (sqrt(e / MicFormat.FRAME) > 300) loud++ }
            return loud > 12
        }
        /** La grabación, a 16 kHz. */
        private fun decode(ogg: ByteArray): ShortArray {
            val x = MediaExtractor(); val out = ByteArrayOutputStream(); var rate = 48_000; var ch = 1
            x.setDataSource(object : MediaDataSource() {
                override fun getSize() = ogg.size.toLong()
                override fun readAt(p: Long, b: ByteArray, o: Int, n: Int): Int { if (p >= ogg.size) return -1; val k = minOf(n, ogg.size - p.toInt()); System.arraycopy(ogg, p.toInt(), b, o, k); return k }
                override fun close() {}
            })
            x.selectTrack(0); val f = x.getTrackFormat(0); val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            try {
                c.configure(f, null, null, 0); c.start()
                val info = MediaCodec.BufferInfo(); var fedAll = false; val limit = SystemClock.elapsedRealtime() + 20_000
                while (SystemClock.elapsedRealtime() < limit) {
                    if (!fedAll) c.dequeueInputBuffer(5_000).let { i -> if (i >= 0) { val n = x.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fedAll = true } else { c.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() } } }
                    val o = c.dequeueOutputBuffer(info, 5_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { rate = c.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = c.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                    if (o >= 0) {
                        val b = ByteArray(info.size); c.getOutputBuffer(o)!!.apply { position(info.offset) }.get(b); out.write(b); c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            } finally { runCatching { c.stop() }; c.release(); x.release() }
            val s = java.nio.ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.nativeOrder()).asShortBuffer(); val step = rate * ch / MicFormat.RATE
            require(step >= 1 && rate % MicFormat.RATE == 0)
            return ShortArray(s.remaining() / step) { i -> var sum = 0; for (k in 0 until step) sum += s.get(i * step + k); (sum / step).toShort() }
        }
    }
}
