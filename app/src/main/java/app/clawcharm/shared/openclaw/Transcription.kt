package app.clawcharm.shared.openclaw

import android.util.Base64
import org.json.JSONObject

/** Una escucha en directo en tu OpenClaw. La usan las llamadas y las notas de voz. */
object Transcription {
    class Opened(val id: String, private val audio: JSONObject?) {
        /** Acepta μ-law a 8 kHz, que es lo que manda la app. */
        val fits get() = audio == null || audio.optString("inputEncoding", "g711_ulaw") == "g711_ulaw" && audio.optInt("inputSampleRateHz", 8000) == 8000
    }
    /** [language]: null para que lo adivine. */
    fun open(gw: Gw, service: String, language: String?, wait: Long, done: (Opened?, GwError?) -> Unit) {
        val p = JSONObject().put("mode", "transcription").put("transport", "gateway-relay").put("brain", "none").put("provider", service)
        if (language != null) p.put("language", language)
        gw.request("talk.session.create", p, wait) { r, e -> done(r?.let { Opened(it.optString("sessionId"), it.optJSONObject("audio")) }, e) }
    }
    fun send(gw: Gw, id: String, ulaw: ByteArray, done: Reply = { _, _ -> }) =
        gw.request("talk.session.appendAudio", JSONObject().put("sessionId", id).put("audioBase64", Base64.encodeToString(ulaw, Base64.NO_WRAP)), 10_000, done)
    fun close(gw: Gw, id: String) = gw.request("talk.session.close", JSONObject().put("sessionId", id))
}
