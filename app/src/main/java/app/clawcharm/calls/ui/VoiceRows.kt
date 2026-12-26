package app.clawcharm.calls.ui

import android.view.View
import android.widget.LinearLayout
import app.clawcharm.R
import app.clawcharm.agentBook
import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.domain.OwnVoice
import app.clawcharm.calls.domain.VoiceService
import app.clawcharm.calls.domain.Voices
import app.clawcharm.conversation
import app.clawcharm.petSettings
import app.clawcharm.pets.domain.Part
import app.clawcharm.settings.Rows
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.choose
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.joined
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.language.tr
import app.clawcharm.voiceDesk
import app.clawcharm.voices

/** La voz de las llamadas: cuál suena, de qué servicio y con qué modelo. [request]: pedírselo a tu agente. */
class VoiceRows(private val r: Rows, private val request: (String) -> Unit) {
    private val a = r.a
    fun voiceName(): String {
        val id = voices.id; val via = voices.via; val o = voices.mine; val x = voices.blocked
        if (petSettings.isGeneral && via.isEmpty() && id.isEmpty()) return tr("La de cada agente")
        if (o != null) return if (o.from == "agent") tr("La de %s, con %s", agentBook.label, label(o.service)) else tr("La general de tu OpenClaw, con %s", label(o.service))
        val y = voices.other; if (y != null && via == "talk" && id == y.id) return tr("La general de tu OpenClaw, con %s", label(y.service))
        if (y != null && via != "talk") return tr("La de las llamadas de tu OpenClaw. Toca para usar la general.")
        if (x != null) return tr("Las llamadas no usan la voz de %s. Toca para arreglarlo.", agentBook.label)
        val by = voices.by
        return if (via == "talk" && id.isNotEmpty()) if (by.isEmpty()) id else tr("%s, de %s", id, label(by)) else if (by.isEmpty()) tr("La de tu OpenClaw") else tr("La de tu OpenClaw, con %s", label(by))
    }

    fun label(id: String) = voices.ttsServices.firstOrNull { it.id == id }?.label ?: voices.talking?.takeIf { it.id == id }?.label ?: id

    private fun fixVoice(o: OwnVoice) { a.dialog(tr("Usar la voz de %s", agentBook.label)).setMessage(tr("Tu OpenClaw tiene otra voz puesta para las llamadas. La cambio por la de %s, de %s. Es un ajuste de tu OpenClaw y afecta a todas sus llamadas de voz.", agentBook.label, label(o.service)))
        .setPositiveButton(tr("Cambiar")) { _, _ -> r.work(tr("Cambiar la voz de las llamadas")) { end -> voiceDesk.use(o.service, o.id) { e -> end.with(if (e != null) tr("Tu OpenClaw no lo ha cambiado: %s", e) else tr("Listo."), e == null); r.redraw() } } }.setNegativeButton(tr("Cancelar"), null).show() }

    /** Hasta que no se ha leído una vez, no se sabe qué voz tiene tu agente. */
    fun voice() { voiceDesk.refresh { conversation.loadSession() }; if (voices.knowsOwn || !conversation.canPick) voices() else r.withOwner(tr("Buscar la voz de %s", agentBook.label)) { end -> voiceDesk.readOwn { end(); r.redraw(); voices() } } }
    private fun voices() = r.seen { listVoices() }

    private fun listVoices() {
        fun put(via: String, id: String) = r.keep { petSettings.setVoice(via, id, it) }
        val t = voices.talking; val names = ArrayList<String>(); val acts = ArrayList<() -> Unit>(); var now = -1
        fun add(n: String, on: Boolean = false, f: () -> Unit) { if (on) now = names.size; names += n; acts += f }
        val x = voices.blocked; val id = voices.id; val mine = voices.via == "talk" && id.isNotEmpty(); var known = false
        if (x != null && !petSettings.isGeneral) add(tr("Usar la voz de %s", agentBook.label)) { fixVoice(x) }
        voices.other?.let { y -> val on = mine && id == y.id; known = known || on; add(tr("La general de tu OpenClaw, con %s", label(y.service)), on) { put("talk", y.id) } }
        val by = voices.base
        add(if (petSettings.isGeneral) tr("La de cada agente") else if (voices.own?.from == "agent" && x == null) tr("La de %s", agentBook.label) else if (by.isEmpty()) tr("La de tu OpenClaw") else tr("La de tu OpenClaw, con %s", label(by)), !mine && voices.via.isEmpty() && (x == null || petSettings.isGeneral)) { put("", "") }
        if (voices.via == "tts") add(tr("La general de tu OpenClaw, con %s", label(voices.tts)), true) {}
        if (t != null) {
            t.voices.take(40).forEach { v -> val on = mine && id == v; known = known || on; add("${t.label}: $v", on) { put("talk", v) } }
            add(tr("Otra voz de %s, por su identificador", t.label), mine && !known) { r.write(tr("Identificador de la voz"), tr("Lo da %s en la ficha de cada voz.", t.label), id, tr("Guardar")) { val v = it.filterNot(Char::isWhitespace); if (v.isNotEmpty()) put("talk", v) } }
        }
        // Solo se le puede pedir una voz concreta al servicio de las llamadas: para otra de ElevenLabs, antes hay que ponerlo ahí.
        if (t?.id != "elevenlabs") voices.ttsServices.firstOrNull { it.id == "elevenlabs" }?.let { s -> add(tr("Otra voz de %s, por su identificador", s.label)) {
            r.write(tr("Identificador de la voz"), tr("Lo da %s en la ficha de cada voz.", s.label), "", tr("Seguir")) { val v = it.filterNot(Char::isWhitespace); if (v.isNotEmpty()) callsVoice(s, v) } } }
        add(tr("Pedirle otra voz a mi agente")) { request(tr("Quiero que me hables con otra voz. Dime cuáles puedes usar en tu OpenClaw y pon la que yo elija.")) }
        voices.ttsServices.filter { it.id != voices.by }.forEach { s -> add(if (voices.by.isEmpty()) tr("Usar %s", s.label) else tr("Usar %s en vez de %s", s.label, label(voices.by))) { service(s) } }
        a.choose(tr("Voz"), names, now, tr("Cómo suena %s en las llamadas.", r.who()), foot = r.like(Part.VOICE), extra = speeds()) { acts[it]() }
    }

    /** Los modelos de voz que da tu OpenClaw, con una palabra para distinguirlos. */
    private fun speeds(): View? {
        val l = voices.models; if (voices.isTts || l.isEmpty()) return null
        val hold = LinearLayout(a)
        fun draw() { hold.removeAllViews(); val now = r.seen { voices.model }
            val j = a.joined(l.map { m -> val on = m == now; val w = when { "flash" in m || "turbo" in m -> tr("rápido"); "multilingual" in m -> tr("más fiel"); "v3" in m -> tr("expresivo"); else -> "" }
                a.button(listOf(Voices.nice(m), w).filter { it.isNotEmpty() }.joinToString("\n"), if (on) R.color.secondary else R.color.lowest, if (on) R.color.onsecondary else R.color.on, h = 64) { r.keep { petSettings.setVoiceModel(m, it); draw() } }.apply { textSize = 14f; maxLines = 3; isSelected = on } })
            // Con más de tres no caben a lo ancho: se deslizan.
            if (l.size <= 3) hold.addView(j, LinearLayout.LayoutParams(MATCH, a.dp(68))) else { for (i in 0 until j.childCount) (j.getChildAt(i).layoutParams as LinearLayout.LayoutParams).apply { width = a.dp(132); weight = 0f }
                hold.addView(android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(j, android.view.ViewGroup.LayoutParams(WRAP, a.dp(68))); post { (0 until j.childCount).map(j::getChildAt).firstOrNull { it.isSelected }?.let { scrollTo(it.left - a.dp(40), 0) } } }, LinearLayout.LayoutParams(MATCH, WRAP)) } }
        draw(); return a.column(a.text(tr("Modelo de voz"), 16f, R.color.on, true).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, hold, gap = 8)
    }

    private fun callsVoice(s: VoiceService, id: String) { a.dialog(tr("Voz de las llamadas")).setMessage(tr("Las llamadas de tu OpenClaw usan otro servicio. Pongo %s con esa voz. Es un ajuste de tu OpenClaw y afecta a todas sus llamadas de voz.", s.label))
        .setPositiveButton(tr("Cambiar")) { _, _ -> r.keep { w -> r.work(tr("Cambiar la voz de las llamadas")) { end -> voiceDesk.use(s.id, id, pick = true, to = w) { e -> end.with(if (e != null) tr("Tu OpenClaw no lo ha cambiado: %s", e) else tr("Listo."), e == null); r.redraw() } } } }.setNegativeButton(tr("Cancelar"), null).show() }

    private fun service(s: VoiceService) { a.dialog(s.label).setMessage(tr("Este servicio de voz se cambia en todo tu OpenClaw, no solo en esta app."))
        .setPositiveButton(tr("Cambiar")) { _, _ -> r.work(tr("Cambiar el servicio de voz")) { end -> setService(s) { e -> end.with(e ?: tr("Listo."), e == null) } } }.setNegativeButton(tr("Cancelar"), null).show() }
    fun setService(s: VoiceService, done: (String?) -> Unit) = voiceDesk.setService(s.id) { e -> if (e == null) voiceDesk.readOwn { r.redraw() }; done(e?.let { tr("Tu OpenClaw no lo ha cambiado: %s", it) }) }
    fun voiceModelName(m: String): String = when (m) { "" -> voices.modelAuto.let { if (it.isEmpty()) tr("Automático") else tr("Automático (ahora, %s)", Voices.nice(it)) }; Models.NONE -> tr("El que tiene puesto tu OpenClaw"); "eleven_v3" -> tr("%s, más expresivo y más lento", Voices.nice(m)); else -> Voices.nice(m) }
    fun voiceModel(): String { if (voices.isTts || voices.models.isEmpty()) return tr("El que tiene puesto tu OpenClaw"); val m = voices.model; return if (m.isEmpty()) tr("El que tiene puesto tu OpenClaw") else Voices.nice(m) }

    fun voiceModels() { if (voices.isTts || voices.models.isEmpty()) return a.toast(tr("Con esta voz, el modelo se elige en tu OpenClaw."))
        r.pick(tr("Modelo de voz"), listOf("") + voices.models + Models.NONE, petSettings.voiceModel().let { if (it == Models.NONE || it in voices.models) it else "" }, ::voiceModelName, r.like(Part.SPEECH)) { v -> r.keep { petSettings.setVoiceModel(v, it) } } }
}
