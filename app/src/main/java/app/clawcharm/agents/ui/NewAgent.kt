package app.clawcharm.agents.ui

import android.app.Dialog
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.agentBook
import app.clawcharm.agentNotes
import app.clawcharm.agentOffice
import app.clawcharm.agents.domain.Consults
import app.clawcharm.agents.domain.Models
import app.clawcharm.consults
import app.clawcharm.conversation
import app.clawcharm.models
import app.clawcharm.petRoster
import app.clawcharm.petSettings
import app.clawcharm.pets.adapters.PetKeeper
import app.clawcharm.settings.Rows
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.choose
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.field
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.item
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr

/** La pantalla para crear un agente contando cómo quieres que sea. [pet]: la mascota con la que hablarás con él. */
class NewAgent(private val a: MainActivity, private val r: Rows, private val s: AgentRows, name: String = "", prompt: String = "", private var pet: String = petRoster.current()) {
    private var model = ""; private var who = Consults.ALL; private var busy = false
    private val d = Dialog(a, R.style.Whole)
    private val title = a.field(tr("Por ejemplo: Luna"), InputType.TYPE_TEXT_FLAG_CAP_WORDS, R.color.container).apply { setText(name); filters = arrayOf(android.text.InputFilter.LengthFilter(NAME_MAX)) }
    private val text = a.field(tr("Por ejemplo: eres un ayudante sencillo para el día a día. Contestas corto y con buen humor. Si algo es de programación, se lo preguntas a mi agente programador."),
        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE, R.color.container).apply { setText(prompt); minLines = 6; maxLines = 14; gravity = android.view.Gravity.TOP; filters = arrayOf(android.text.InputFilter.LengthFilter(TEXT_MAX)) }
    private val brain = a.text("", 14f); private val ask = a.text("", 14f); private val face = a.text("", 14f); private val note = a.text("", 14f)
    private val go = a.main(tr("Crear agente"), h = 56) { create() }
    private fun draw() { brain.text = if (model.isEmpty()) tr("El que tu OpenClaw pone por defecto") else Models.nice(model); ask.text = consults.name(who); face.text = petRoster.name(pet); go.isEnabled = !busy }

    fun show() {
        fun part(label: String, v: View) = a.column(a.text(label, 14f, R.color.on, true).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, v, gap = 6)
        note.text = tr("Se crea en tu OpenClaw con sus propias instrucciones y su propia memoria, y pasas a hablar con él en esta app. Los demás siguen igual y puedes volver a ellos en Mascota, en Agente.")
        note.setPadding(a.dp(4), 0, a.dp(4), 0)
        val rows = a.group(a.item(tr("Modelo"), brain, R.drawable.i_gear) { if (!busy) models() }, a.item(tr("A quién puede consultar"), ask, R.drawable.i_speak) { if (!busy) s.consults(tr("A quién puede consultar"), "", who) { who = it; draw() } },
            a.item(tr("Mascota"), face, R.drawable.i_paw) { if (!busy) { val l = petRoster.all(); a.choose(tr("Mascota"), l.map { petRoster.name(it) }, l.indexOf(pet)) { pet = l[it]; draw() } } })
        val body = a.column(part(tr("Nombre"), title), part(tr("Cómo es y qué hace"), text), rows, note, gap = 16).apply { setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(16)); isFocusableInTouchMode = true }
        val head = a.row(a.iconButton(R.drawable.i_back, tr("Cancelar")) { if (!busy) d.dismiss() }, a.text(tr("Agente nuevo"), 24f, R.color.on, true).apply { isAccessibilityHeading = true }.weight(), gap = 4).apply { setPadding(a.dp(4), a.dp(10), a.dp(16), a.dp(6)) }
        val foot = a.column(go.apply { layoutParams = LinearLayout.LayoutParams(MATCH, a.dp(56)) }).apply { setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(16)) }
        d.setContentView(a.column(head, android.widget.ScrollView(a).apply { addView(body) }.also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }, foot).apply { fitsSystemWindows = true; setBackgroundColor(a.getColor(R.color.surface)) })
        d.window?.setLayout(MATCH, MATCH); @Suppress("DEPRECATION") d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE); draw(); d.show()
    }
    private fun models() { if (models.every.isEmpty()) return a.toast(tr("Aún no he podido preguntar a tu OpenClaw."))
        val l = (listOf("") + listOf(model) + models.fast + models.main).distinct()
        a.choose(tr("Modelo"), l.map { if (it.isEmpty()) tr("El que tu OpenClaw pone por defecto") else Models.nice(it) }, l.indexOf(model), tr("Para el día a día basta con uno ligero: contesta antes y gasta menos.")) { model = l[it]; draw() } }
    private fun create() {
        val n = title.text.toString().replace(Regex("\\s+"), " ").trim(); val p = text.text.toString().trim()
        if (n.isEmpty()) return a.toast(tr("Ponle un nombre.")); if (p.isEmpty()) return a.toast(tr("Cuéntale cómo es y qué hace."))
        if (agentBook.all.any { it.name.equals(n, true) }) return a.toast(tr("Ya tienes un agente que se llama así."))
        r.work(tr("Crear un agente"), away = { d.hide() }, lost = { if (!a.isDestroyed) d.show() }) { end -> busy = true; d.setCancelable(false); draw()
            agentOffice.create(n, p, model, who, { t -> go.text = t }) { id, e, blocked -> if (id != null) end() else end.with(tr("Tu OpenClaw no lo ha creado: %s", e), false); busy = false; d.setCancelable(true); go.text = tr("Crear agente"); if (a.isDestroyed) return@create; draw()
                // Si se dejó en segundo plano, el formulario vuelve con lo que habías escrito.
                if (id == null) return@create d.show()
                agentNotes.addMade(id); if (pet !in petRoster.all()) pet = petRoster.current(); petSettings.give(pet, id)
                d.dismiss(); if (pet != petRoster.current()) PetKeeper.wear(a, pet) else conversation.follow(); r.redraw()
                a.dialog(tr("%s ya está en tu OpenClaw", n)).setMessage(when { e != null -> tr("Está creado, pero no he podido terminar de configurarlo: %s", e); blocked -> tr("Ya hablas con él. Para que consulte a otros agentes, antes hay que permitirlo en los ajustes generales de tu OpenClaw (tools.agentToAgent).")
                    who == Consults.NOBODY -> tr("Ya hablas con él en la app."); else -> tr("Ya hablas con él en la app. En el chat o en una llamada puedes decirle que consulte a otro agente por su nombre.") }).setPositiveButton(tr("Entendido"), null).show() } }
    }
    companion object { const val NAME_MAX = 30; const val TEXT_MAX = 8000 }
}
