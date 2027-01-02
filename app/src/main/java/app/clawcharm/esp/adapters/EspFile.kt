package app.clawcharm.esp.adapters

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import app.clawcharm.calls.ports.VoiceFile
import app.clawcharm.esp.ports.EspLink

/**
 * Las voces que solo llegan como archivo (mp3, ogg...): la placa no decodifica, así que el móvil lo hace con MediaCodec, lo pasa a mono
 * y lo manda por una [EspLine]. Decodifica entero (son frases), espera a que [ready] lo permita y suena. SIN PROBAR EN UN MÓVIL.
 */
class EspFile(private val link: EspLink, audio: ByteArray, private val ready: () -> Boolean, private val done: () -> Unit, private val bad: (String) -> Unit) : VoiceFile {
    @Volatile private var over = false
    @Volatile private var held = false
    @Volatile private var line: EspLine? = null

    init { kotlin.concurrent.thread(name = "esp-archivo") { try { play(decode(audio)) } catch (e: Exception) { if (!over) bad(e.message ?: e.javaClass.simpleName) } } }

    override fun hold(on: Boolean) { held = on; line?.hold(on) }
    override fun stop() { if (over) return; over = true; line?.kill() }

    private fun play(d: Pair<ByteArray, Int>) {
        var waited = 0
        while (!over && !ready() && waited < 5_000) { Thread.sleep(50); waited += 50 }
        if (over) return
        val l = EspLine(link, d.second, {}, {}, { if (!over) { over = true; done() } }).also { it.start() }
        line = l; l.say("", d.first); if (held) l.hold(true)
    }

    /** PCM 16 bit mono little-endian y su velocidad. */
    private fun decode(audio: ByteArray): Pair<ByteArray, Int> {
        val ex = MediaExtractor()
        ex.setDataSource(object : MediaDataSource() {
            override fun getSize() = audio.size.toLong(); override fun close() {}
            override fun readAt(pos: Long, b: ByteArray, off: Int, n: Int): Int {
                if (pos >= audio.size) return -1
                val k = minOf(n, audio.size - pos.toInt()); System.arraycopy(audio, pos.toInt(), b, off, k); return k
            }
        })
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: error("Sin pista de audio")
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val out = java.io.ByteArrayOutputStream(); val info = MediaCodec.BufferInfo()
        var inDone = false; var outDone = false
        try {
            while (!outDone && !over) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)!!; val bytes = ByteArray(info.size); buf.position(info.offset); buf.get(bytes)
                        if (ch <= 1) out.write(bytes) else {   // a mono: media de los canales
                            val frames = bytes.size / 2 / ch; val m = ByteArray(frames * 2)
                            for (f in 0 until frames) { var s = 0; for (c in 0 until ch) { val p = (f * ch + c) * 2; s += (bytes[p].toInt() and 255) or (bytes[p + 1].toInt() shl 8) }; val v = s / ch; m[f * 2] = v.toByte(); m[f * 2 + 1] = (v shr 8).toByte() }
                            out.write(m)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        codec.releaseOutputBuffer(o, false)
                    }
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { val f = codec.outputFormat; rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                }
            }
        } finally { runCatching { codec.stop() }; codec.release(); ex.release() }
        return out.toByteArray() to rate
    }
}
