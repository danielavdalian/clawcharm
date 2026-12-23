package app.clawcharm.agents.ports

/** Donde viven los agentes: tu OpenClaw. En todos, [String] con el motivo si falla, o null si ha ido bien. */
interface AgentHost {
    /** Los identificadores que hay ahora, o null si no contesta. */
    fun ids(done: (List<String>?) -> Unit)
    /** Vacío como [model]: el que ponga por defecto. Devuelve su identificador definitivo. */
    fun create(id: String, name: String, model: String, done: (id: String?, error: String) -> Unit)
    fun rename(id: String, name: String, done: (String?) -> Unit)
    /** Lo quita y manda sus archivos a la papelera de su equipo. */
    fun delete(id: String, done: (String?) -> Unit)
    fun read(id: String, file: String, done: (AgentFile?, error: String) -> Unit)
    /** [seen]: lo que se leyó, para no pisar lo que haya cambiado otro. */
    fun write(id: String, file: String, text: String, seen: AgentFile?, done: (String?) -> Unit)
    /** Le deja escribir a esos agentes y encargarles trabajos. [blocked]: un ajuste general de tu OpenClaw lo impide igualmente. */
    fun allow(id: String, others: List<String>, done: (error: String?, blocked: Boolean) -> Unit)
}
class AgentFile(val text: String, val hash: String)

/** Con quién habla la app. */
interface AgentSwitch {
    /** Se pone con el agente que toca ahora. */
    fun follow()
    /** Vuelve a preguntar qué agentes hay. */
    fun reload(then: () -> Unit)
}
