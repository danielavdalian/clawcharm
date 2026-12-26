package app.clawcharm.notices.domain

/** Cuándo un mensaje de tu agente merece un aviso en el móvil, y si se puede enseñar lo que dice. */
object MessageNotice {
    /** Tareas que tu agente hace por dentro: no son mensajes para ti. */
    private val INTERNAL = setOf("subagent", "cron", "hook")

    /** Conversaciones con más gente: lo que contesta ahí no es solo para ti. */
    private val SHARED = setOf("group", "channel")
    private val APPS = mapOf("telegram" to "Telegram", "whatsapp" to "WhatsApp", "signal" to "Signal", "discord" to "Discord",
        "slack" to "Slack", "imessage" to "iMessage", "googlechat" to "Google Chat", "msteams" to "Teams", "matrix" to "Matrix")

    /** Otra conversación tuya con el mismo agente (Telegram, otro chat): no entra en este chat, pero sí avisa. Los grupos no. */
    fun otherChat(key: String, agent: String): Boolean {
        val parts = key.split(':')
        if (agent.isEmpty() || parts.size < 3 || parts[0] != "agent" || parts[1] != agent) return false
        return parts.drop(2).none { it in INTERNAL || it in SHARED }
    }
    /** El agente de esa conversación. */
    fun agentOf(key: String) = key.split(':').let { if (it.size > 2 && it[0] == "agent") it[1] else "" }
    /** La app por la que va esa conversación, o vacío si no es de ninguna conocida. */
    fun appOf(key: String) = APPS[key.split(':').getOrNull(2)].orEmpty()

    /**
     * Se avisa si lo permites y no lo estás viendo ya: ni el chat ni la app abiertos, ni en una llamada.
     * Lo que pediste tú con la mascota a la vista ya lo ves en ella.
     * Lo de otra conversación, sin [here], no se ve en ninguna pantalla de la app: avisa siempre que lo permitas.
     */
    fun wanted(alerts: Boolean, here: Boolean, chatOpen: Boolean, appOpen: Boolean, inCall: Boolean, mine: Boolean, petShown: Boolean) =
        alerts && (!here || !chatOpen && !appOpen && !inCall && !(mine && petShown))

    /** Si el chat pide la huella, el aviso solo dice que hay un mensaje nuevo, salvo que hayas elegido verlo: [chosen]. */
    fun showsText(chatAsksLock: Boolean, chosen: Boolean) = chosen || !chatAsksLock
}
