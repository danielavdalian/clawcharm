package app.clawcharm.notices

import android.content.Context
import app.clawcharm.pets.domain.PetRoster
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.OpenClaw
import org.json.JSONObject

/** Lo que tu agente pide a este móvil con su herramienta «nodes → notify»: dejar un aviso o llamarte. */
class AgentRequests(private val app: Context, private val pets: PetRoster, private val inCall: () -> Boolean,
    /** Es un mensaje de tu agente en una conversación del canal, que llega como aviso porque la app no tenía conexión. */
    private val message: (from: String, text: String) -> Unit) {
    fun asked(p: JSONObject) {
        val a = runCatching { JSONObject(p.optString("paramsJSON", "{}")) }.getOrDefault(JSONObject())
        val title = a.optString("title").trim(); val body = a.optString("body").trim()
        val bad = when {
            p.optString("command") != "system.notify" -> "INVALID_REQUEST" to "This phone only accepts notices and calls."
            !Notif.allowed(app) -> "NOTIFICATIONS_DISABLED" to "NOTIFICATIONS_DISABLED: the user has not allowed notifications for the Clawcharm app."
            else -> null
        }
        val o = JSONObject().put("id", p.optString("id")).put("nodeId", p.optString("nodeId")).put("ok", bad == null)
        if (bad != null) o.put("error", JSONObject().put("code", bad.first).put("message", bad.second))
        else {
            val from = a.optString("from"); val how = when {
                Channel.owns(from) -> { message(from, body); "notified" }
                !rings(title) -> { Notif.info(app, title.ifEmpty { pets.name() }, body); "notified" }
                inCall() -> { Notif.info(app, title, body); "already-in-call" }
                else -> { Notif.ring(app, body); "ringing" }
            }
            o.put("payloadJSON", JSONObject().put("ok", true).put("status", how).toString())
        }
        OpenClaw.node.request("node.invoke.result", o)
    }

    companion object {
        private val CALL = Regex("^(?!.*(perdida|missed|manqué|verpasst|persa))(videollamada|llamad|llamar|llama\\b|call\\b|incoming call|appel|anruf|chiamata|chamada)", RegexOption.IGNORE_CASE)
        /** Con ese título suena como una llamada; con otro, es solo un aviso. */
        fun rings(title: String) = CALL.containsMatchIn(title)
        /** Le explica al agente, en su propia conversación, cómo llamar a este móvil. */
        fun lesson() = tr("Guarda esto en tu memoria: puedes llamarme a mi móvil. Usa la herramienta nodes con action=\"notify\", node=\"%s\", title=\"%s\" y en body el motivo en una frase, que es lo que oiré al contestar. Sonará como una llamada de teléfono y, si contesto, hablaré contigo. Si solo quieres dejarme un aviso sin que suene, pon otro título. Llámame únicamente cuando sea importante o te lo pida.",
            OpenClaw.limited.ident?.id, if (Language.ui == "es") "Llamada" else "Call")
    }
}
