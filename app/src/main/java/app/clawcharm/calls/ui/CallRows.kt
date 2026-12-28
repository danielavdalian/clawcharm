package app.clawcharm.calls.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.clawcharm.App
import app.clawcharm.R
import app.clawcharm.agentBook
import app.clawcharm.agents.domain.Models
import app.clawcharm.callSettings
import app.clawcharm.calls.domain.CallSettings
import app.clawcharm.calls.domain.Greeting
import app.clawcharm.calls.domain.Voices
import app.clawcharm.conversation
import app.clawcharm.fastVoice
import app.clawcharm.models
import app.clawcharm.petRoster
import app.clawcharm.petSettings
import app.clawcharm.pets.domain.Part
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.pets.domain.To
import app.clawcharm.settings.HearCard
import app.clawcharm.settings.Rows
import app.clawcharm.shared.design.Check
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.choose
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.size
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.voices

/** Una llamada, paso a paso: quién hace cada cosa, cuánto tarda y cómo cambiarlo. */
class CallRows(private val r: Rows, private val voice: VoiceRows) {
    private val a = r.a
    init { r.more = { draw(); bar() } }
    fun whose() = r.live(15f) { tr("Los pasos y el modelo que usa cada uno con %s. Toca uno para cambiarlo.", petRoster.name()) }
    fun talk() = r.pick(tr("Idioma de la llamada"), listOf("") + Language.CODES, petSettings.talkLang(), ::spoken, r.like(Part.TALK)) { v -> r.keep { petSettings.setTalkLang(v, it); (a.application as App).language() } }
    fun spoken(c: String) = if (c.isEmpty()) tr("El mismo que la app") else Language.name(c)

    /** Lo que tardó ese paso en la última llamada. */
    private fun took(k: String) = r.live(14f, bold = true) { callSettings.took(k)?.let { "%.1f s".format(Language.locale, it / 1000f) }.orEmpty() }
    private fun head(k: String, title: () -> String) = a.row(r.live(17f, R.color.on, true, title).weight(), took(k), gap = 8)
    private val solo get() = fastVoice.model == null
    /** Sin nadie en medio: tu agente oye todo lo que dices en la llamada y contesta él. */
    private val direct get() = petSettings.light() == Models.NONE
    private fun setDirect(v: Boolean) { if (v == direct) return; r.to = To.HERE; val now = petSettings.light(); val was = petSettings.lightWas(); r.keep { if (v) petSettings.setLight(Models.NONE, it, now) else petSettings.setLight(was.takeIf { w -> w != Models.NONE }.orEmpty(), it, "") } }
    private val box = a.column(); private var drawn: Boolean? = null
    private var mine = emptyList<Pair<TextView, () -> String>>(); private var mine2 = emptyList<Check>()
    fun steps(): View { draw(); return box }

    /** Con tu agente al teléfono hay un paso menos: la lista se rehace al cambiar. */
    fun draw() { if (drawn == direct) return; drawn = direct; r.values.removeAll(mine.toSet()); r.checks.removeAll(mine2.toSet()); val n = r.values.size; val m = r.checks.size
        box.removeAllViews(); list().forEach { box.addView(it, LinearLayout.LayoutParams(MATCH, WRAP)) }
        mine = r.values.drop(n); mine2 = r.checks.drop(m) }

    private fun list(): List<View> {
        fun alone() = r.switch(tr("Hablar directo con tu agente"), tr("Sin un modelo rápido en medio. Puede tardar más en contestar."), now = { direct }) { setDirect(it) }
        fun talks(n: Int) = a.step(n, true, head("voz") { tr("Te habla") }, r.live(14f) { tr("Convierte la respuesta en voz.") }, r.callRow(tr("Voz"), voice::voiceName) { voice.voice() }, r.callRow(tr("Modelo de voz"), voice::voiceModel) { voice.voiceModels() })
        val hear = a.step(1, false, head("oir") { tr("Te escucha") }, r.live(14f) { tr("Pasa lo que dices a texto.") },
            r.line(tr("Modelo"), ::earsNow) { ears() },
            r.switch(tr("Cancelación de ruido (software)"), now = { callSettings.hush() }) { callSettings.setHush(it); r.redraw() })
        val own = arrayOf(r.callRow(tr("Instrucciones para las llamadas"), { brief(petSettings.how()) }) { how() }, r.line(tr("Modelo de tu agente"), ::brain) { brains() }, r.callRow(tr("Cuánto piensa en las llamadas"), { thinkName(petSettings.think()) }) { thinking() })
        if (direct) return listOf(hear, a.step(2, false, head("agente") { tr("Te contesta %s", agentBook.label) }, r.live(14f) { tr("Recibe todo lo que dices y contesta con sus herramientas y permisos.") }, alone(), *own), talks(3))
        return listOf(hear, a.step(2, false, head("pensar") { tr("Te contesta") },
            r.live(14f) { if (solo) tr("No hay modelo rápido: todo va directo a %s.", agentBook.label) else tr("Si solo charlas, responde al momento y salta al paso 4. Si es un encargo, se lo pasa a %s.", agentBook.label) },
            alone(), r.callRow(tr("Modelo"), { fastVoice.model?.let { Models.nice(it) } ?: tr("Ninguno: siempre %s", agentBook.label) }) { model() },
            r.callRow(tr("Instrucciones para las llamadas"), { brief(petSettings.lightHow()) }) { lightHow() },
            r.callRow(tr("Qué dice al pasar un encargo"), { if (solo) tr("Nada: %s contesta a todo", agentBook.label) else "«${fastVoice.phrase()}»" }) { phrase() }),
            a.step(3, false, head("agente") { tr("%s hace el encargo", agentBook.label).replaceFirstChar(Char::uppercase) }, r.live(14f) { if (solo) tr("Con sus herramientas y permisos.") else tr("Con sus herramientas y permisos. Solo entra si hace falta.") }, *own), talks(4))
    }

    // La espera de la última llamada, repartida entre los pasos que la forman. El encargo no cuenta: va aparte.
    private var bar: Bar? = null; private var total: TextView? = null; private var wait: View? = null

    private fun bar() { val l = (if (direct) listOf(1 to "oir", 2 to "agente", 3 to "voz") else listOf(1 to "oir", 2 to "pensar", 4 to "voz")).mapNotNull { (n, k) -> callSettings.took(k)?.let { n to it } }
        wait?.visibility = if (l.size == 3) View.VISIBLE else View.GONE; bar?.set(l); total?.text = "%.1f s".format(Language.locale, l.sumOf { it.second } / 1000f) }

    fun waits(): View { val b = Bar(a).size(MATCH, a.dp(28)); val t = a.text("", 20f, R.color.on, true); bar = b; total = t
        return a.column(a.row(a.text(tr("De tu última palabra a su voz"), 14f).weight(), t, gap = 8).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, b, gap = 6).also { wait = it; bar() } }

    /** Fuera de las llamadas no hay modelo rápido. */
    fun outside() = r.live(14f) { val m = conversation.brain; val who = if (m.isEmpty()) agentBook.label else tr("%s con %s", agentBook.label, Models.nice(m)); tr("En el chat y en los audios te contesta siempre %s.", who) }
    fun times() = r.live(14f) { if (callSettings.took("voz") == null) tr("Tras una llamada verás aquí cuánto tarda cada paso.") else tr("Los segundos son los de tu última llamada.") + if ((callSettings.took(if (direct) "agente" else "pensar") ?: 0) > 3000) " " + (if (direct) tr("Para que conteste antes, en el paso 2 elige un modelo más ligero o que piense menos.") else tr("Para que conteste antes, elige un modelo más ligero en el paso 2.")) else "" }

    /** Lo que se oye al pasar un encargo. El nombre va aparte, para que valga con cualquier agente. */
    private fun phrase() = r.write(tr("Qué dice al pasar un encargo"), tr("Escribe {agente} donde quieras que diga su nombre. Déjalo vacío para volver a la frase de siempre."), petSettings.pass().replace("{agent}", "{agente}"), tr("Guardar"), 2, more = r.like(Part.PASS)) { v -> r.keep { petSettings.setPass(v.replace(Regex("\\s+"), " ").take(PHRASE), it) } }

    private fun earsNow(): String { val e = voices.ears() ?: return if (!voices.known) tr("Lo sabré al conectar") else tr("Este móvil")
        val s = voices.listeners.firstOrNull { it.id == e } ?: return e; return if (s.model.isEmpty()) s.label else "${s.label}, ${Voices.nice(s.model)}" }
    private fun brain(): String { val m = conversation.brain; return if (m.isEmpty()) tr("El que tiene puesto") else if (conversation.brainPicked) Models.nice(m) else tr("%s, el suyo", Models.nice(m)) }

    private fun brains() {
        if (models.every.isEmpty()) return a.toast(tr("Aún no he podido preguntar a tu OpenClaw."))
        val mine = agentBook.model; val now = if (conversation.brainPicked) conversation.brain else ""
        fun name(m: String) = if (m.isEmpty()) if (mine.isEmpty()) tr("El suyo") else tr("El suyo (%s)", Models.nice(mine)) else Models.nice(m)
        fun set(m: String) { if (m == now) return
            a.dialog(name(m)).setMessage(tr("Cambia el modelo de esta conversación con %s, en las llamadas y en el chat de la app. Si la compartes con otros sitios, también ahí. Sus otras conversaciones siguen igual.", agentBook.label))
                .setPositiveButton(tr("Cambiar")) { _, _ -> r.work(tr("Cambiar el modelo de %s", agentBook.label)) { end -> conversation.setBrain(m) { e -> end.with(if (e != null) tr("Tu OpenClaw no lo ha cambiado: %s", e) else tr("Listo."), e == null); r.redraw() } } }.setNegativeButton(tr("Cancelar"), null).show() }
        val l = (listOf("") + listOf(now) + models.main).distinct()
        a.choose(tr("Modelo de %s", agentBook.label), l.map(::name), l.indexOf(now), foot = listOf(tr("Ver todos") to { r.pick(tr("Todos los modelos"), models.every, now, { it }, set = ::set) })) { set(l[it]) }
    }

    private fun level(s: String) = when (s) { "off" -> tr("Nada"); "minimal" -> tr("Lo mínimo"); "low" -> tr("Poco"); "medium" -> tr("Normal"); "high" -> tr("Mucho"); "xhigh" -> tr("Muchísimo"); "max" -> tr("Lo máximo"); "adaptive" -> tr("Según la pregunta"); else -> s.replaceFirstChar(Char::uppercase) }

    fun thinkName(s: String): String { val w = if (s in conversation.levels) s else ""; if (w.isNotEmpty()) return level(w)
        val d = conversation.level; return if (d.isEmpty()) tr("Como siempre") else tr("Como siempre (%s)", level(d).lowercase()) }

    private fun thinking() { if (conversation.levels.isEmpty()) return a.toast(tr("Aún no he podido preguntar a tu OpenClaw."))
        r.pick(tr("Cuánto piensa en las llamadas"), listOf("") + conversation.levels, petSettings.think().let { if (it in conversation.levels) it else "" }, ::thinkName, r.like(Part.THINK)) { v -> r.keep { petSettings.setThink(v, it) } } }
    fun modelName(m: String) = when (m) { "" -> fastVoice.auto()?.let { tr("Automático (ahora, %s)", Models.nice(it)) } ?: tr("Automático"); Models.NONE -> tr("Siempre %s, más lento", r.who()); else -> Models.nice(m) }

    fun model() {
        val now = petSettings.light(); val l = (listOf("") + models.fast + listOf(now) + if (r.to == To.HERE) emptyList() else listOf(Models.NONE)).distinct()
        fun set(m: String) = r.keep { petSettings.setLight(m, it) }
        a.choose(tr("Quién contesta en las llamadas"), l.map(::modelName), l.indexOf(now), foot = r.like(Part.LIGHT) + listOf(tr("Medir y usar el más rápido") to { r.keep { a.race(it) } },
            tr("Ver todos") to { if (models.every.isEmpty()) a.toast(tr("Aún no he podido preguntar a tu OpenClaw.")) else r.pick(tr("Todos los modelos"), models.every, now, { it }, set = ::set) })) { set(l[it]) }
    }

    fun earsName(id: String) = when (id) { "" -> tr("Automático"); "phone" -> tr("Este móvil"); else -> voices.listeners.firstOrNull { it.id == id }?.label ?: id }
    private fun earsAuto() = if (!voices.known) tr("Automático") else tr("Automático (ahora, %s)", voices.earsAuto()?.let(::earsName) ?: tr("este móvil"))
    fun earsPick(w: String) = if (w.isEmpty()) earsAuto() else earsName(w)
    private fun ears() = r.pick(tr("Quién pasa tu voz a texto"), listOf("") + voices.listeners.map { it.id } + "phone", callSettings.ears(), ::earsPick) { callSettings.setEars(it); r.redraw() }
    fun orders(s: String) = s.ifEmpty { tr("Sin instrucciones") }
    fun brief(s: String) = orders(s.replace(Regex("\\s+"), " ").let { if (it.length > 120) it.take(118).trimEnd() + "…" else it })

    fun how() { if (conversation.agentId.isEmpty()) return a.toast(tr("Aún no he podido preguntar a tu OpenClaw."))
        r.write(tr("Instrucciones para las llamadas"), tr("Solo en las llamadas de esta app: cómo te habla y qué debe comprobar. Por ejemplo: háblame de usted. Antes de decirme que un correo está enviado, míralo en la carpeta de enviados."), petSettings.how(), tr("Guardar"), 4, PetSettings.HOW_MAX, r.like(Part.HOW)) { v -> r.keep { petSettings.setHow(v, it) } } }

    fun lightHow() { if (conversation.agentId.isEmpty()) return a.toast(tr("Aún no he podido preguntar a tu OpenClaw."))
        r.write(tr("Instrucciones para el modelo rápido"), tr("Solo cuando habla en nombre de %s: cómo te habla y qué debe pasarle siempre. Por ejemplo: usa frases muy cortas. Si te pregunto si algo está hecho o enviado, pásaselo para que lo compruebe.", r.who()), petSettings.lightHow(), tr("Guardar"), 4, PetSettings.HOW_MAX, r.like(Part.FAST)) { v -> r.keep { petSettings.setLightHow(v, it) } } }

    /** Cómo habla contigo en las llamadas. */
    fun manner(hear: HearCard): Array<View> = arrayOf(r.callRow(tr("Idioma de la llamada"), { spoken(petSettings.talkLang()) }, R.drawable.i_globe) { talk() },
        r.onlyIf({ hear.useful }, r.line(tr("Idioma al escucharte"), hear::value, R.drawable.i_mic) { hear.ask() }),
        r.callRow(tr("Saludo al contestar"), { greets(petSettings.greet()) }, R.drawable.i_call) { greet() },
        r.line(tr("Mientras piensa"), { thinks(callSettings.thinking()) }, R.drawable.i_vol) { r.pick(tr("Mientras piensa"), listOf("", CallSettings.SAID, CallSettings.SILENT), callSettings.thinking(), ::thinks) { callSettings.setThinking(it); r.redraw() } })
    fun thinks(v: String) = when (v) { CallSettings.SAID -> tr("Dice que te ha oído, y un sonido suave"); CallSettings.SILENT -> tr("Silencio"); else -> tr("Un sonido suave") }
    /** Lo que dice al contestar a tu llamada, en el idioma en que habla. */
    fun greets(v: String) = if (v == Greeting.NONE) tr("Sin saludo") else "«${fastVoice.greeting(v)}»"
    fun greet() { val now = petSettings.greet(); val own = Greeting.isOwn(now)
        r.pick(tr("Saludo al contestar"), Greeting.all + (if (own) listOf(now) else emptyList()) + Greeting.NONE, now, ::greets, listOf(tr("Escribir el mío") to {
            r.write(tr("Saludo al contestar"), tr("Es lo primero que oyes cuando la llamas. Escribe {agente} donde quieras que diga su nombre."), if (own) now else "", tr("Guardar"), 2, PHRASE) { v -> val s = v.replace(Regex("\\s+"), " "); if (s.isNotEmpty()) r.keep { petSettings.setGreet(s, it) } } }) + r.like(Part.GREET)) { v -> r.keep { petSettings.setGreet(v, it) } } }
    companion object { const val PHRASE = 120 }
}
