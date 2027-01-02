package app.clawcharm.calls.adapters.openclaw

import android.util.Base64
import app.clawcharm.calls.domain.SoundFormat
import app.clawcharm.calls.domain.Voices
import app.clawcharm.calls.ports.Mouth
import app.clawcharm.calls.ports.Spoken
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.Reply
import org.json.JSONObject

/** Pide la voz a tu OpenClaw. La voz puede estar puesta en «talk» o en «tts», y no todos los servicios admiten los mismos ajustes: si una forma falla, prueba la siguiente. */
class OpenClawMouth(private val voices: Voices, private val wire: () -> Gw = { OpenClaw.owner }) : Mouth {
    private val gw get() = wire()
    private enum class Tune {
        /** En el formato y el modelo más rápidos. */
        FAST,
        /** Solo con la voz elegida. */
        VOICE,
        /** Tal como esté puesta. */
        PLAIN
    }
    private var tune = Tune.FAST
    private var viaTts = false
    private var making = 0
    override val busy get() = making > 0
    override fun reset() { tune = Tune.FAST; viaTts = false; making = 0 }

    override fun speak(text: String, wanted: () -> Boolean, note: (String) -> Unit, done: (Spoken?, String) -> Unit) = Job(text, wanted, note, done).run()

    private inner class Job(private val text: String, private val wanted: () -> Boolean, private val note: (String) -> Unit, private val done: (Spoken?, String) -> Unit) {
        private var ttsFailed = false
        fun run() { if (viaTts || voices.isTts) tts(null) else talk() }

        private fun ask(method: String, p: JSONObject, cb: Reply) { making++; gw.request(method, p, 30_000) { r, e -> making = maxOf(0, making - 1); if (wanted()) cb(r, e) } }
        private fun got(r: JSONObject) {
            val b = runCatching { Base64.decode(r.optString("audioBase64"), Base64.DEFAULT) }.getOrNull() ?: ByteArray(0)
            val (audio, rate) = if (b.isEmpty()) b to 0 else SoundFormat.read(b, r.optString("outputFormat"))
            done(Spoken(audio, rate, r.optString("provider")), "")
        }
        private fun lost(e: GwError?) = done(null, e?.message.orEmpty())

        /** [first]: el fallo de las llamadas, que es el que interesa contar si esto tampoco va. */
        private fun tts(first: GwError?) = ask("tts.speak", JSONObject().put("text", text)) { r, e ->
            if (r != null) { viaTts = true; got(r) } else if (first == null && !ttsFailed) { ttsFailed = true; talk() } else lost(first ?: e)
        }
        private fun talk() {
            val step = tune; val own = voices.mine; val voice = own?.id ?: voices.id; val model = voices.model
            val p = JSONObject().put("text", text)
            if (step != Tune.PLAIN && voice.isNotEmpty()) p.put("voiceId", voice)
            if (step == Tune.FAST) {
                if (Language.chosen) p.put("language", Language.talk)
                own?.shape?.forEach { (k, v) -> p.put(k, v) }
                p.put("outputFormat", "pcm_24000"); if (model.isNotEmpty()) p.put("modelId", model)
            }
            ask("talk.speak", p) { r, e ->
                when {
                    r != null -> got(r)
                    e!!.code == "CLOSED" -> lost(e)
                    // Quizá no admite esos ajustes: con los tuyos tal cual.
                    step == Tune.FAST -> { tune = if (voice.isEmpty()) Tune.PLAIN else Tune.VOICE; talk() }
                    step == Tune.VOICE -> { tune = Tune.PLAIN; note(tr("Esa voz no funciona. Uso la que tiene puesta tu OpenClaw.")); talk() }
                    else -> tts(e)
                }
            }
        }
    }
}
