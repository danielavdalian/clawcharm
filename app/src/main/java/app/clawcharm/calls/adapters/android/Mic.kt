package app.clawcharm.calls.adapters.android

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import app.clawcharm.BuildConfig
import app.clawcharm.calls.domain.MicFormat
import app.clawcharm.calls.ports.OpenMic
import app.clawcharm.shared.testbench.TestBench

/** El micrófono, abierto durante toda la llamada. Quita del sonido la voz de la propia mascota. */
class Mic(private val each: (ShortArray) -> Unit, private val broken: () -> Unit) : Thread("mic"), OpenMic {
    @Volatile private var run = true
    override fun quit() { run = false }
    @SuppressLint("MissingPermission")
    override fun run() {
        priority = MAX_PRIORITY
        val min = AudioRecord.getMinBufferSize(MicFormat.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try { AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MicFormat.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, MicFormat.FRAME * 2 * 10)) } catch (e: Exception) { null }
        if (r == null || r.state != AudioRecord.STATE_INITIALIZED) { r?.release(); broken(); return }
        val aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.also { it.enabled = true } }.getOrNull() else null
        val ns = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(r.audioSessionId)?.also { it.enabled = true } }.getOrNull() else null
        try {
            r.startRecording()
            while (run) {
                val f = ShortArray(MicFormat.FRAME); var k = 0
                while (k < MicFormat.FRAME && run) { val n = r.read(f, k, MicFormat.FRAME - k); if (n < 0) { if (run) broken(); return }; k += n }
                if (BuildConfig.PRUEBA) TestBench.mix(f)
                if (run) each(f)
            }
        } catch (e: Exception) { if (run) broken() } finally { runCatching { r.stop() }; aec?.release(); ns?.release(); r.release() }
    }
}
