package app.clawcharm.calls.ports

/** Tu agente, visto desde una llamada. */
interface AgentLine {
    val connected: Boolean
    /** Por qué no hay conexión. */
    val why: String
    /** Contesta o trabaja en algo, lo hayas pedido desde donde sea. */
    val busy: Boolean
    /** Lo que tiene en marcha lo has pedido desde este móvil. */
    val ours: Boolean
    /** Está usando herramientas. */
    val working: Boolean
    val answering: Boolean
    val run: String?
    fun isMine(run: String): Boolean
    /** Sabe ya qué voces y quién escucha hay en tu OpenClaw. */
    fun ready(then: () -> Unit)
    /** [mode]: «steer» suma lo dicho a la tarea, «interrupt» sustituye la respuesta y null empieza de nuevo. */
    fun say(text: String, hint: String, mode: String?)
    fun abort()
}

/** La app alrededor de la llamada. */
interface CallHost {
    fun changed()
    fun end(why: String)
    fun toggleMute()
}

/** Una pregunta suelta a un modelo: sin agente, sin herramientas y sin dejar conversación guardada. */
interface ModelRunner {
    val connected: Boolean
    val why: String
    /** El carácter que tu agente tiene escrito. */
    fun character(agent: String, done: (String) -> Unit)
    fun run(agent: String, model: String, text: String, wait: Long, done: (text: String?, why: String, ms: Long) -> Unit)
    /** Vuelve a mirar qué agentes y modelos hay. */
    fun reload(then: () -> Unit)
}

/** Lo que queda apuntado de una llamada: tiempos y motivos, nunca lo que se dice. */
interface Journal {
    fun log(s: String)
    fun save(lines: List<String>)
}
