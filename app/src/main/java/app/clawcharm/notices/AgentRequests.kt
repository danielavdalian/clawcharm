package app.clawcharm.notices

import android.content.Context
import app.clawcharm.notices.domain.AgentRing
import app.clawcharm.notices.domain.CallRules
import app.clawcharm.pets.domain.PetRoster
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.OpenClaw
import org.json.JSONObject

/**
 * Lo que tu agente pide a este móvil: dejar un aviso o llamarte. Con la herramienta del canal, «clawcharm_call», la llamada lleva nombre («call») y espera a saber qué haces con ella, o a que diga que ya no hace falta («over»).
 * Con «nodes → notify», la de OpenClaw, solo sabe que suena.
 */
class AgentRequests(private val app: Context, private val pets: PetRoster, private val rules: CallRules, private val ring: AgentRing, private val inCall: () -> Boolean,
    /** Es un mensaje de tu agente en una conversación del canal, que llega como aviso porque la app no tenía conexión. */
    private val message: (from: String, text: String) -> Unit) {
    fun asked(p: JSONObject) {
        val a = runCatching { JSONObject(p.optString("paramsJSON", "{}")) }.getOrDefault(JSONObject())
        val title = a.optString("title").trim(); val body = a.optString("body").trim(); val from = a.optString("from")
        val calls = !Channel.owns(from) && rings(title); val busy = if (inCall()) AgentRing.IN_CALL else if (Notif.ringing || ring.open) "already-ringing" else null
        val no = if (calls && busy == null) rules.refuses(a.optBoolean("urgent")) else null
        val bad = when {
            p.optString("command") != "system.notify" -> "INVALID_REQUEST" to "This phone only accepts notices and calls."
            !Notif.allowed(app) || calls && !Notif.canRing(app) -> "NOTIFICATIONS_DISABLED" to "the user has not allowed notifications or calls from the Clawcharm app in the phone's settings."
            no != null -> no.code to no.why
            else -> null
        }
        fun result(ok: Boolean, key: String, v: Any) = OpenClaw.node.request("node.invoke.result", JSONObject().put("id", p.optString("id")).put("nodeId", p.optString("nodeId")).put("ok", ok).put(key, v))
        fun say(status: String) = result(true, "payloadJSON", JSONObject().put("ok", true).put("status", status).toString())
        if (bad != null) return result(false, "error", JSONObject().put("code", bad.first).put("message", bad.second))
        val over = a.optString("over")
        when {
            over.isNotEmpty() -> { if (ring.dropped(over)) Notif.stopRing(app); say("over") }
            Channel.owns(from) -> { message(from, body); say("notified") }
            !calls -> { Notif.info(app, title.ifEmpty { pets.name() }, body); say("notified") }
            busy != null -> { Notif.info(app, title, body); say(busy) }
            else -> { val name = a.optString("call"); rules.rang(); if (name.isEmpty()) say("ringing") else ring.began(name, ::say); Notif.ring(app, body) }
        }
    }

    companion object {
        private val CALL = Regex("^(?!.*(perdida|missed|manqué|verpasst|persa))(videollamada|llamad|llamar|llama\\b|call\\b|incoming call|appel|anruf|chiamata|chamada)", RegexOption.IGNORE_CASE)
        /** Con ese título suena como una llamada; con otro, es solo un aviso. */
        fun rings(title: String) = CALL.containsMatchIn(title)
        /** Le explica al agente, en su propia conversación, cómo llamar a este móvil. [tool]: la herramienta del canal, si tu OpenClaw la tiene. */
        fun lesson(tool: String) = if (tool.isNotEmpty()) tr("Guarda esto en tu memoria, en lugar de lo que tuvieras sobre cómo llamarme: puedes llamarme al móvil con tu herramienta %s. En reason pon el motivo en una frase, que es lo que oiré al contestar, y en details lo que necesites saber durante la llamada. Suena como una llamada de teléfono, y la herramienta te dice si contesto, si la rechazo o si no contesto. De noche no suena, salvo que sea urgente. Llámame únicamente cuando sea importante o te lo pida, y no me prometas una llamada sin hacerla. Para dejarme un aviso sin que suene, usa nodes con action=\"notify\", node=\"%s\" y el título que quieras.", tool, OpenClaw.limited.name)
            else tr("Guarda esto en tu memoria: puedes llamarme a mi móvil. Usa la herramienta nodes con action=\"notify\", node=\"%s\", title=\"%s\" y en body el motivo en una frase, que es lo que oiré al contestar. Sonará como una llamada de teléfono y, si contesto, hablaré contigo. Si solo quieres dejarme un aviso sin que suene, pon otro título. Llámame únicamente cuando sea importante o te lo pida.",
                OpenClaw.limited.ident?.id, if (Language.ui == "es") "Llamada" else "Call")
    }
}
