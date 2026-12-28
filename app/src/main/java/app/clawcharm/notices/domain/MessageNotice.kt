package app.clawcharm.notices.domain

/** Cuándo un mensaje de tu agente merece un aviso en el móvil, y si se puede enseñar lo que dice. */
object MessageNotice {
    /** El agente de esa conversación. */
    fun agentOf(key: String) = key.split(':').let { if (it.size > 2 && it[0] == "agent") it[1] else "" }
    /** Sin las marcas del formato, que en un aviso se leerían tal cual. */
    fun plain(text: String) = text.replace(Regex("(?m)^#{1,6}\\s+"), "").replace(Regex("(?m)^(\\s*)[-*]\\s+"), "$1• ").replace(Regex("\\*\\*([^*\\n]+)\\*\\*"), "$1").replace(Regex("`([^`\\n]+)`"), "$1")

    /**
     * Se avisa si lo permites y no lo estás viendo ya: ni el chat ni la app abiertos, ni en una llamada.
     * Lo que pediste tú con la mascota a la vista ya lo ves en ella.
     * Lo de otro de tus agentes, sin [here], no se ve en ninguna pantalla de la app: avisa siempre que lo permitas.
     */
    fun wanted(alerts: Boolean, here: Boolean, chatOpen: Boolean, appOpen: Boolean, inCall: Boolean, mine: Boolean, petShown: Boolean) =
        alerts && (!here || !chatOpen && !appOpen && !inCall && !(mine && petShown))

    /** Si el chat pide la huella, el aviso solo dice que hay un mensaje nuevo, salvo que hayas elegido verlo: [chosen]. */
    fun showsText(chatAsksLock: Boolean, chosen: Boolean) = chosen || !chatAsksLock
}
