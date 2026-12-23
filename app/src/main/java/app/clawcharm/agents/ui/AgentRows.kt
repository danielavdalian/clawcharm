package app.clawcharm.agents.ui

import android.widget.LinearLayout
import app.clawcharm.R
import app.clawcharm.agentBook
import app.clawcharm.agentDesk
import app.clawcharm.agentNotes
import app.clawcharm.agentOffice
import app.clawcharm.agents.domain.Agent
import app.clawcharm.agents.domain.Consults
import app.clawcharm.calls
import app.clawcharm.consults
import app.clawcharm.conversation
import app.clawcharm.petRoster
import app.clawcharm.petSettings
import app.clawcharm.pets.domain.Part
import app.clawcharm.settings.Rows
import app.clawcharm.shared.design.Check
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.check
import app.clawcharm.shared.design.choose
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.sheet
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.voiceDesk

/** El agente con el que hablas: cuál, a quién consulta, y crear, cambiar o eliminar los tuyos. */
class AgentRows(private val r: Rows) {
    private val a = r.a
    fun agentName(): String = agentBook.all.firstOrNull { it.id == petSettings.agent() }?.label
        ?: if (petSettings.agent().isNotEmpty()) petSettings.agent() else tr("El principal (ahora, %s)", agentBook.mainName)

    fun agent() {
        if (!free()) return
        val l = listOf("") + agentBook.all.map { it.id }
        a.choose(tr("Agente"), l.map { id -> if (id.isEmpty()) tr("El principal (ahora, %s)", agentBook.mainName) else tr("Siempre %s", agentBook.all.first { it.id == id }.name.ifEmpty { id }) }, l.indexOf(petSettings.agent()),
            foot = r.like(Part.AGENT) + listOfNotNull(tr("Crear un agente nuevo") to { NewAgent(a, r, this).show() }, if (agentBook.mine().isEmpty()) null else tr("Eliminar un agente") to { pickDelete() })) { i -> r.keep { conversation.pick(l[i], it) } }
    }

    private fun pickDelete() { val l = agentBook.mine(); a.choose(tr("Eliminar un agente"), l.map { it.label }, -1, tr("Aquí salen los que has creado desde esta app.")) { i -> val g = l[i]; val n = g.label
        a.dialog(tr("¿Eliminar a %s?", n)).setMessage(gone(n)).setPositiveButton(tr("Eliminar")) { _, _ -> deleteAgents(listOf(g)) {} }.setNegativeButton(tr("Cancelar"), null).show() } }
    fun gone(n: String) = tr("Se borra de tu OpenClaw con sus conversaciones y su memoria, también fuera de esta app: %s. Sus archivos van a la papelera de ese equipo.", n)

    /** [then]: solo si se han eliminado todos. */
    fun deleteAgents(l: List<Agent>, then: () -> Unit) { if (!free()) return
        r.withOwner(tr("Eliminar un agente")) { end -> a.toast(tr("Eliminando el agente en tu OpenClaw. Puede tardar un poco."))
            var rest = ""
            fun next(i: Int) { val g = l.getOrNull(i); if (g == null) { end(); if (!a.isDestroyed) { then(); r.redraw(); val who = l.joinToString(", ") { it.label }
                    if (rest.isEmpty()) a.toast(tr("Eliminado: %s", who)) else a.dialog(tr("Eliminado: %s", who)).setMessage(tr("Ya no está en tu OpenClaw, pero no ha podido limpiar todos sus archivos: %s", rest)).setPositiveButton(tr("Entendido"), null).show() }; return }
                agentOffice.delete(g.id) { e, left -> if (left != null) rest = left.take(300); if (e == null) next(i + 1) else { end(); if (!a.isDestroyed) { a.toast(tr("Tu OpenClaw no lo ha eliminado: %s", e)); r.redraw() } } } }
            next(0) } }

    /** Se puede cambiar de agente ahora; si no, dice por qué. */
    fun free(): Boolean { val why = if (calls.on) tr("Espera a que acabe la llamada.") else if (conversation.canPick) return true else if (agentBook.all.isEmpty()) tr("Aún no he podido preguntar a tu OpenClaw.") else tr("Tu OpenClaw usa una sola conversación para todo, así que no se puede elegir.")
        a.toast(why); return false }

    /** El formulario con esa mascota y su nombre ya puestos. */
    fun agentWith(pet: String) { if (free()) NewAgent(a, r, this, petRoster.given(pet), pet = pet).show() }

    /** La mascota ha cambiado de nombre: si su agente se creó desde aquí, se ofrece cambiar también el suyo. A los demás no se les toca. */
    fun offerName(n: String) {
        val id = conversation.agentId; val old = agentBook.name
        if (n.isEmpty() || old.isEmpty() || n == old || id !in agentNotes.made() || petSettings.petAgent(petRoster.current()) != id || petSettings.shared(id, petRoster.current()) || !conversation.canPick || calls.on || a.isFinishing || agentBook.all.any { it.id != id && it.name.equals(n, true) }) return
        a.dialog(tr("¿Cambiar también el nombre de %s?", old)).setMessage(tr("Tu agente pasará a llamarse %s en tu OpenClaw y en sus instrucciones, también fuera de esta app. Su memoria sigue igual.", n))
            .setPositiveButton(tr("Cambiar")) { _, _ -> r.withOwner(tr("Cambiar el nombre del agente")) { end -> a.toast(tr("Cambiando el nombre en tu OpenClaw. Tarda unos segundos.")); agentOffice.rename(id, old, n) { e -> agentDesk.load(OpenClaw.owner) { end(); if (!a.isDestroyed) { a.toast(if (e != null) tr("Tu OpenClaw no lo ha cambiado: %s", e) else tr("Tu agente ahora se llama %s.", n)); r.redraw() } } } } }
            .setNegativeButton(tr("Solo la mascota"), null).show()
    }

    /** Marcar a qué agentes puede escribir otro. [me]: él mismo no sale en la lista. */
    fun consults(title: String, me: String, now: String, set: (String) -> Unit) {
        val l = agentBook.all.filter { it.id != me }; if (l.isEmpty()) return a.toast(tr("No hay más agentes en tu OpenClaw."))
        val on = now.split(',').toHashSet(); var all = now == Consults.ALL
        a.sheet(title, tr("Cuando se lo pidas, en el chat o en una llamada, podrá preguntarles o encargarles trabajo.")) { body, close -> val rows = ArrayList<Check>()
            rows += a.check(tr("A cualquiera"), tr("También a los que añadas más adelante."), now = { all }) { all = it; rows.forEach(Check::refresh) }
            l.forEach { g -> rows += a.check(g.label, now = { all || g.id in on }) { v -> if (all) { all = false; on.clear(); on += l.map { it.id } }; if (v) on += g.id else on -= g.id; rows.forEach(Check::refresh) } }
            body.addView(a.group(*rows.map { it.view }.toTypedArray(), color = R.color.lowest), LinearLayout.LayoutParams(MATCH, WRAP))
            body.addView(a.main(tr("Guardar")) { close(); set(if (all) Consults.ALL else l.map { it.id }.filter { it in on }.joinToString(",").ifEmpty { Consults.NOBODY }) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = a.dp(16) }) }
    }

    /** Es un ajuste de tu OpenClaw: solo el propietario lo ve y lo cambia. */
    fun asks() {
        val id = conversation.agentId; if (id.isEmpty() || agentBook.all.isEmpty()) return a.toast(tr("Aún no he podido preguntar a tu OpenClaw."))
        fun open() = consults(tr("A quién puede consultar %s", agentBook.label), id, agentNotes.asks(conversation.agentId)) { w -> if (w == agentNotes.asks(conversation.agentId)) return@consults
            r.withOwner(tr("Cambiar a quién consulta")) { end -> agentOffice.allow(id, w) { e, blocked -> if (e != null) { end(); a.toast(tr("Tu OpenClaw no lo ha cambiado: %s", e)); return@allow }
                agentOffice.writeRules(id, w, true) { voiceDesk.readOwn { end(); r.redraw(); if (blocked) a.toast(tr("Lo impide un ajuste general de tu OpenClaw (tools.agentToAgent).")) } } } } }
        if (agentNotes.asks(conversation.agentId).isNotEmpty()) open() else r.withOwner(tr("Ver a quién consulta")) { end -> voiceDesk.readOwn { end(); r.redraw(); if (agentNotes.asks(conversation.agentId).isNotEmpty()) open() else a.toast(tr("Tu OpenClaw no me ha dado la lista.")) } }
    }

}
