package app.clawcharm.agents.domain

import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.language.tr

/** [name]: vacío si nadie le ha puesto uno. [model]: el que tiene puesto en tu OpenClaw. */
class Agent(val id: String, val name: String, val model: String) { val label get() = name.ifEmpty { id } }

/** Los agentes que hay en tu OpenClaw y con cuál hablas ahora. */
class AgentBook(private val settings: PetSettings, private val notes: AgentNotes) {
    /** El principal, delante. */
    var all = emptyList<Agent>(); private set
    /** Con el que hablas. */
    var id = ""; private set
    var name = ""; private set
    /** El modelo que tiene puesto en OpenClaw. */
    var model = ""; private set
    val label get() = name.ifEmpty { tr("tu agente") }
    /** El principal de tu OpenClaw, uses el que uses ahora. */
    val mainName get() = all.firstOrNull()?.label ?: label
    /** De qué proveedor es su modelo. */
    val provider get() = model.substringBefore('/')
    fun find(id: String) = all.firstOrNull { it.id == id }

    /** Pasa a ser este, con lo que ya se sabe de él, mientras se pregunta lo demás. */
    fun be(id: String) { find(id)?.let(::set) }
    private fun set(a: Agent) { id = a.id; name = a.name; model = a.model }

    /**
     * Ha llegado la lista. [main]: el principal; [now]: con el que se habla, o vacío si es el principal.
     * Devuelve false si el que elegiste ya no existe: hay que volver al principal.
     */
    fun arrived(list: List<Agent>, main: String, now: String): Boolean {
        id = now.ifEmpty { main }; all = list.sortedBy { if (it.id == main) 0 else 1 }
        if (all.isEmpty()) return true
        settings.migrate(all.map { it.id }, main.ifEmpty { all[0].id }, notes.made())
        val wanted = settings.agent()
        if (wanted.isEmpty() || find(wanted) != null) return true
        settings.unlink(wanted); return false
    }
    fun settle() = set(find(id) ?: Agent(id, id.takeIf { it != "main" }.orEmpty().replaceFirstChar(Char::uppercase), ""))

    /** Los que ha creado esta app y siguen en tu OpenClaw. Los demás no se pueden eliminar desde aquí. */
    fun mine() = notes.made().let { m -> all.filter { it.id in m } }
}
