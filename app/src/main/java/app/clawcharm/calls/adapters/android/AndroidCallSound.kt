package app.clawcharm.calls.adapters.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import app.clawcharm.calls.domain.CallSettings
import app.clawcharm.calls.ports.CallSound
import app.clawcharm.calls.ports.OpenMic
import app.clawcharm.calls.ports.SoundRoute
import app.clawcharm.calls.ports.VoiceFile
import app.clawcharm.calls.ports.VoiceLine
import app.clawcharm.shared.language.tr

class AndroidCallSound(private val app: Context, private val settings: CallSettings) : CallSound {
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val am = app.getSystemService(AudioManager::class.java)

    override val micAllowed get() = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    override fun mic(each: (ShortArray) -> Unit, broken: () -> Unit): OpenMic = Mic(each, broken).also { it.start() }
    override fun route(moved: () -> Unit): SoundRoute = Route(app, settings, moved)
    override fun line(rate: Int, started: (String) -> Unit, written: () -> Unit, drained: () -> Unit): VoiceLine = Speaker(rate, attrs, started, written, drained).also { it.start() }

    // ---- Altavoz compartido con otras apps ----
    private var asked: AudioFocusRequest? = null
    override fun take(phoneListens: () -> Boolean, lost: () -> Unit, back: () -> Unit) {
        leave()
        asked = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).setOnAudioFocusChangeListener({ f ->
            val gone = f == AudioManager.AUDIOFOCUS_LOSS || f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            // Cuando escucha el móvil, su reconocedor también pide el sonido: eso no es una interrupción.
            val ours = phoneListens() && am.mode != AudioManager.MODE_IN_CALL && am.mode != AudioManager.MODE_RINGTONE
            if (gone && !ours) lost() else if (f == AudioManager.AUDIOFOCUS_GAIN) back()
        }, Handler(Looper.getMainLooper())).build().also { am.requestAudioFocus(it) }
    }
    override fun leave() { asked?.let { am.abandonAudioFocusRequest(it) }; asked = null }

    override fun file(audio: ByteArray, ready: () -> Boolean, done: () -> Unit, bad: (String) -> Unit): VoiceFile {
        val m = MediaPlayer(); var over = false
        val f = object : VoiceFile {
            override fun hold(on: Boolean) { if (!over) runCatching { if (on) m.pause() else m.start() } }
            override fun stop() { if (!over) { over = true; runCatching { m.stop() }; m.release() } }
        }
        try {
            m.setAudioAttributes(attrs)
            m.setDataSource(object : MediaDataSource() {
                override fun getSize() = audio.size.toLong(); override fun close() {}
                override fun readAt(pos: Long, b: ByteArray, off: Int, n: Int): Int {
                    if (pos >= audio.size) return -1
                    val k = minOf(n, audio.size - pos.toInt()); System.arraycopy(audio, pos.toInt(), b, off, k); return k
                }
            })
            m.setOnPreparedListener { if (!over && ready()) it.start() }
            m.setOnCompletionListener { done() }
            m.setOnErrorListener { _, _, _ -> bad(tr("Sin voz: el móvil no entiende ese audio.")); true }
            m.prepareAsync()
        } catch (e: Exception) { Handler(Looper.getMainLooper()).post { if (!over) bad(tr("Sin voz: %s", e.message)) } }
        return f
    }
}
