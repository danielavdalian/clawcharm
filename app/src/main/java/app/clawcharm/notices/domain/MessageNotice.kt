package app.clawcharm.notices.domain

/** Cuándo un mensaje de tu agente merece un aviso en el móvil, y si se puede enseñar lo que dice. */
object MessageNotice {
    /** Tareas que tu agente hace por dentro: no son mensajes para ti. */
    private val INTERNAL = setOf("subagent", "cron", "hook")

    /** Otra conversación del mismo agente (Telegram, otro chat, un aviso suyo): no entra en este chat, pero sí avisa. */
    fun otherChat(key: String, agent: String): Boolean {
        val parts = key.split(':')
        if (agent.isEmpty() || parts.size < 3 || parts[0] != "agent" || parts[1] != agent) return false
        return parts.drop(2).none { it in INTERNAL }
    }

    /**
     * Se avisa si lo permites y no lo estás viendo ya: ni el chat ni la app abiertos, ni en una llamada.
     * Lo que pediste tú con la mascota a la vista ya lo ves en ella.
     */
    fun wanted(alerts: Boolean, chatOpen: Boolean, appOpen: Boolean, inCall: Boolean, mine: Boolean, petShown: Boolean) =
        alerts && !chatOpen && !appOpen && !inCall && !(mine && petShown)

    /** Si el chat pide la huella, el aviso solo dice que hay un mensaje nuevo. */
    fun showsText(chatAsksLock: Boolean) = !chatAsksLock
}
