package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.domain.CallEngine
import app.clawcharm.calls.domain.Voices
import app.clawcharm.calls.ports.Ears
import app.clawcharm.calls.ports.Opening
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.Transcription
import org.json.JSONObject

class OpenClawEars(private val voices: Voices) : Ears {
    private val gw get() = OpenClaw.owner
    override fun service() = voices.ears()
    override fun apart() = voices.apart(voices.ears())
    override fun punctuates() = voices.ears() == Voices.ELEVEN
    override fun open(service: String, language: String?, done: (Opening) -> Unit) = Transcription.open(gw, service, language, 15_000) { o, e ->
        done(when {
            o == null -> Opening.Refused(e?.message.orEmpty(), e?.code == "CLOSED")
            !o.fits -> { close(o.id); Opening.WrongFormat }
            else -> Opening.Ready(o.id)
        })
    }
    override fun send(id: String, ulaw: ByteArray) = Transcription.send(gw, id, ulaw)
    override fun close(id: String) = Transcription.close(gw, id)

    /** Lo que llega de tu OpenClaw, contado al motor de la llamada. */
    fun event(p: JSONObject, to: CallEngine) {
        val id = p.optString("transcriptionSessionId"); if (id.isEmpty()) return
        when (p.optString("type")) {
            "ready" -> to.earsReady(id)
            "partial" -> to.earsHeard(id, p.optString("text"), false)
            "transcript" -> to.earsHeard(id, p.optString("text"), true)
            "error" -> to.earsFailed(id, p.optString("message").take(90))
            "close" -> to.earsClosed(id)
        }
    }
}
