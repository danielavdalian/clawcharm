package app.clawcharm.chat

import android.util.Base64
import app.clawcharm.calls.domain.Voices
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/** Manda una nota de voz. Se transcribe con la escucha en directo, que es lo más rápido; si no se puede, va el archivo y lo transcribe tu OpenClaw. */
class VoiceNotes(private val talk: Conversation, private val voices: Voices, private val timer: Timer) {
    /** Lo tiene que transcribir el móvil. */
    val byPhone get() = voices.notesByPhone()
    fun send(ogg: ByteArray, ms: Long) = go(talk.noteComing(ms), ogg, ms, 100)

    private fun go(m: Msg, ogg: ByteArray, ms: Long, left: Int) {
        val on = OpenClaw.owner.on
        // Espera a la conexión y, algo menos, a saber quién escucha.
        if (!on && left > 0 || on && !voices.known && left > 60) { timer.after(250) { go(m, ogg, ms, left - 1) }; return }
        val by = (if (on) voices.ears() else null) ?: return talk.noteReady(m, "", file(ogg, ms))
        FastDictation.of(OpenClaw.owner, by, ogg) { t -> when {
            t == null -> talk.noteReady(m, "", file(ogg, ms))
            t.isEmpty() -> talk.noteEmpty(m)
            else -> talk.noteReady(m, t)
        } }
    }
    private fun file(ogg: ByteArray, ms: Long) = JSONObject().put("type", "audio").put("mimeType", "audio/ogg").put("fileName", "nota.ogg")
        .put("durationMs", ms).put("sizeBytes", ogg.size).put("content", Base64.encodeToString(ogg, Base64.NO_WRAP))
}
