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
}
