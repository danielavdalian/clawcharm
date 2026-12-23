package app.clawcharm.agents.domain

import app.clawcharm.agents.ports.AgentHost
import app.clawcharm.agents.ports.AgentSwitch
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.language.tr

/** Crear, cambiar y eliminar agentes en tu OpenClaw. */
class AgentOffice(
    private val host: AgentHost, private val book: AgentBook, private val notes: AgentNotes,
    private val settings: PetSettings, private val consults: Consults, private val switch: AgentSwitch,
) {
    /**
     * Lo crea, le escribe sus instrucciones y le da permiso para consultar.
     * [done]: su identificador, si se ha llegado a crear, y lo que haya fallado.
     */
    fun create(name: String, prompt: String, model: String, who: String, step: (String) -> Unit, done: (id: String?, error: String?, blocked: Boolean) -> Unit) {
        step(tr("Creando a %s", name))
        host.ids { taken ->
            host.create(slug(name, taken ?: book.all.map { it.id }), name, model) { id, error ->
                if (id == null) return@create done(null, error, false)
                step(tr("Escribiendo sus instrucciones"))
                // Con sus instrucciones puestas, OpenClaw se salta la presentación con la que empieza un agente sin configurar.
                host.write(id, SOUL, "# $name\n\n$prompt\n", null) { e ->
                    if (e != null) return@write done(id, e, false)
                    writeRules(id, who, onlyOurs = false) { x ->
                        if (x != null) return@writeRules done(id, x, false)
                        step(tr("Dándole permiso para consultar")); allow(id, who) { err, blocked -> done(id, err, blocked) }
                    }
                }
            }
        }
    }

    /** Le da permiso para escribir a esos agentes. [done]: el error, o un aviso si el ajuste general lo impide. */
    fun allow(id: String, who: String, done: (error: String?, blocked: Boolean) -> Unit) = host.allow(id, Consults.list(who)) { e, blocked ->
        if (e == null) notes.setAsks(id, if (blocked) Consults.NOBODY else who)
        done(e, e == null && who != Consults.NOBODY && blocked)
    }
    /** [onlyOurs]: solo si la app ya escribió ahí. Las normas de un agente que no ha creado ella no se tocan. */
    fun writeRules(id: String, who: String, onlyOurs: Boolean, done: (String?) -> Unit) = host.read(id, RULES) { f, e ->
        when {
            f == null -> done(e)
            onlyOurs && !consults.writtenIn(f.text) -> done(null)
            else -> host.write(id, RULES, consults.merge(f.text, who), f, done)
        }
    }

    /** En OpenClaw, en sus instrucciones y en la lista de los agentes creados aquí que pueden consultarle. Su identificador no cambia. */
    fun rename(id: String, old: String, new: String, done: (String?) -> Unit) = host.rename(id, new) { e ->
        if (e != null) return@rename done(e)
        val word = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(old) + "(?![\\p{L}\\p{N}])"); val to = Regex.escapeReplacement(new)
        val mates = book.mine().map { it.id }.filter { it != id }
        fun next(i: Int) { val m = mates.getOrNull(i) ?: return done(null); edit(m, RULES, { consults.renamed(it, id, old, new) }) { next(i + 1) } }
        edit(id, SOUL, { it.replace(word, to) }) { x -> if (x != null) done(x) else next(0) }
    }
    private fun edit(id: String, file: String, change: (String) -> String, done: (String?) -> Unit) = host.read(id, file) { f, e ->
        if (f == null) return@read done(e)
        val new = change(f.text)
        if (f.text.isEmpty() || new == f.text) done(null) else host.write(id, file, new, f, done)
    }

    /**
     * Si hablabas con él, vuelves al principal.
     * [done]: el error si sigue ahí, o un aviso si ya no está pero le ha quedado algo por limpiar.
     */
    fun delete(id: String, done: (error: String?, left: String?) -> Unit) = host.delete(id) { e ->
        fun gone(left: String?) { settings.unlink(id); notes.dropMade(id); switch.follow(); switch.reload { done(null, left) } }
        if (e == null) return@delete gone(null)
        host.ids { left -> if (!left.isNullOrEmpty() && id !in left) gone(e) else done(e, null) }
    }

    companion object {
        private const val SOUL = "SOUL.md"; private const val RULES = "AGENTS.md"
        /** Un identificador legible y libre: «Luna del día» pasa a «luna-del-dia». */
        fun slug(name: String, taken: Collection<String>): String {
            val s = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32).trim('-').ifEmpty { "agent" }
            val busy = taken.toSet() + "main"; if (s !in busy) return s
            return (2..999).map { "$s-$it" }.first { it !in busy }
        }
    }
}
