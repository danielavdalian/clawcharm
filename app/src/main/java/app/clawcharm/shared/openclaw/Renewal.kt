package app.clawcharm.shared.openclaw

import org.json.JSONObject

/**
 * Cuándo empieza OpenClaw una conversación nueva en el canal. Lo hace él, con tu primer mensaje pasado ese tiempo: aquí solo se lee y se cambia su configuración.
 * [idle]: tras cuántos minutos sin escribir. [hour]: a qué hora, cada día. Sin ninguno, solo con «/new».
 */
data class Renewal(val idle: Int = 0, val hour: Int = -1) {
    /** Lo que hay que cambiar, solo de este canal. «none» y no borrarlo: sin nada propio, valdría lo general de tu OpenClaw. */
    fun patch() = JSONObject().put("session", JSONObject().put("resetByChannel", JSONObject().put("clawcharm", JSONObject()
        .put("mode", if (hour >= 0) "daily" else if (idle > 0) "idle" else "none").put("idleMinutes", if (idle > 0) idle else JSONObject.NULL).put("atHour", if (hour >= 0) hour else JSONObject.NULL))))

    companion object {
        /** Las que ofrece la app. En tu OpenClaw puede haber otra. */
        val CHOICES = listOf(Renewal(), Renewal(240), Renewal(480), Renewal(1440))

        /** La que vale para el canal: la suya o, si no tiene, la de los chats de dos y la general, con las mismas reglas que OpenClaw. */
        fun read(cfg: JSONObject): Renewal {
            val s = cfg.optJSONObject("session") ?: return Renewal(); val own = s.optJSONObject("resetByChannel")?.optJSONObject("clawcharm")
            val all = own ?: s.optJSONObject("reset"); val two = if (own != null) null else s.optJSONObject("resetByType")?.optJSONObject("direct")
            fun mode(o: JSONObject?) = o?.optString("mode").orEmpty().ifEmpty { null }
            val mode = mode(two) ?: if (two != null) mode(all)?.takeIf { it != "none" } ?: "daily" else mode(all) ?: if (all != null) "daily" else "none"
            fun of(k: String) = listOfNotNull(two, all).firstOrNull { it.has(k) }?.optInt(k)
            return when (mode) { "idle" -> Renewal(of("idleMinutes") ?: 0); "daily" -> Renewal(of("idleMinutes") ?: 0, of("atHour") ?: 4); else -> Renewal() }
        }
    }
}
