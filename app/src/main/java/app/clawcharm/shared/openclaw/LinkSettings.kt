package app.clawcharm.shared.openclaw

import app.clawcharm.shared.design.text
import app.clawcharm.shared.storage.Store

class LinkSettings(private val s: Store) {
    fun host() = s.text("host")
    fun setHost(v: String) = s.put("host" to v)
    fun paired() = s.yes("paired")
    fun setPaired(v: Boolean) = s.put("paired" to v)
    /** Seguir conectada de fondo para recibir avisos y llamadas. */
    fun alerts() = s.yes("alerts") && paired()
    fun setAlerts(v: Boolean) = s.put("alerts" to v)
    /** La conversación del canal, con «{agent}» en el sitio del agente. Vacío: no se habla por él. */
    fun channel() = s.text("channel")
    /** El agente principal de tu OpenClaw, para cuando no has elegido otro. */
    fun channelAgent() = s.text("channelagent")
    fun setChannel(v: String, agent: String) = s.put("channel" to v, "channelagent" to agent)
}
