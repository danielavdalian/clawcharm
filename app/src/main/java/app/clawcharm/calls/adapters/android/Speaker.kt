package app.clawcharm.calls.adapters.android

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.clawcharm.BuildConfig
import app.clawcharm.calls.ports.VoiceLine
import app.clawcharm.shared.testbench.TestBench
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** El altavoz: suena en continuo y se calla al momento. */
class Speaker(private val rate: Int, attrs: AudioAttributes, private val started: (String) -> Unit, private val written: () -> Unit, private val drained: () -> Unit) : Thread("voz"), VoiceLine {
    private val h = Handler(Looper.getMainLooper())
    private val q = LinkedBlockingQueue<Pair<String, ByteArray>>()
    @Volatile private var dead = false
    @Volatile private var paused = false
    @Volatile var queued = 0; private set
    private val tail = rate / 4
    private val track: AudioTrack
    init {
        val fmt = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min, rate * 2 / 5)).build()
        if (Build.VERSION.SDK_INT >= 31) runCatching { track.setStartThresholdInFrames(rate / 50) }
    }
    override val aheadMs get() = queued * 1000L / (rate * 2)
    override fun say(text: String, pcm: ByteArray) { synchronized(this) { queued += pcm.size }; q += text to pcm }
    override fun hold(on: Boolean) { if (dead || paused == on) return; paused = on; runCatching { if (on) track.pause() else track.play() }; if (BuildConfig.PRUEBA && on) TestBench.quiet() }
    override fun kill() { if (dead) return; dead = true; runCatching { track.pause(); track.flush() }; if (BuildConfig.PRUEBA) TestBench.quiet(); interrupt() }
    override fun run() {
        try {
            track.play(); var total = 0L; var real = 0L; var active = false; val zeros = ByteArray(tail * 2)
            fun put(b: ByteArray) { var i = 0
                while (i < b.size && !dead) {
                    val n = if (paused) 0 else track.write(b, i, minOf(b.size - i, rate / 25), AudioTrack.WRITE_NON_BLOCKING)
                    if (n < 0) { dead = true; return }
                    if (n == 0) sleep(6) else { if (BuildConfig.PRUEBA) TestBench.echo(b, i, n, rate); i += n; total += n / 2 } } }
            while (!dead) {
                val k = q.poll(20, TimeUnit.MILLISECONDS)
                if (k == null) {
                    if (active && !paused && (track.playbackHeadPosition.toLong() and 0xffffffffL) >= real) { active = false; h.post { if (!dead) drained() } }
                    continue }
                active = true; h.post { if (!dead) started(k.first) }
                put(k.second); real = total; synchronized(this) { queued -= k.second.size }
                h.post { if (!dead) written() }
                // Un poco de silencio detrás para que salga hasta la última sílaba.
                if (q.isEmpty()) put(zeros)
            }
        } catch (_: InterruptedException) {} catch (_: IllegalStateException) {} finally { runCatching { track.release() } }
    }
}
