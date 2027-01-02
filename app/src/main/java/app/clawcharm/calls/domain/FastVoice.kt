package app.clawcharm.calls.domain

import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.ports.Journal
import app.clawcharm.calls.ports.ModelRunner
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.time.Timer

/**
 * La voz rápida: un modelo ligero que contesta la charla de la llamada al momento.
 * Va sin herramientas y sin sesión en tu OpenClaw, así que no puede hacer nada: los encargos se los pasa a tu agente.
 */
class FastVoice(
    private val runner: ModelRunner, private val book: AgentBook, private val models: Models,
    private val pets: PetSettings, private val settings: CallSettings, private val timer: Timer, private val journal: Journal,
    /** Enseña algo en la llamada mientras no haya nada más importante; vacío, lo quita. */
    private val tell: (String) -> Unit,
) {
    private val prompt = HandoverPrompt(book)
    val agent get() = book.label

    // ---- Qué modelo ----
    /** El que toca para la charla; null, siempre tu agente. */
    val model: String? get() = when (val w = pets.light()) { "" -> auto(); Models.NONE -> null; else -> w }
    /** El que se usaría en automático. */
    fun auto(): String? = settings.lightOk().takeIf { it in models.fast } ?: models.fast.firstOrNull()
    /** Lo que se dice en voz alta al pasarle un encargo: tu frase, o la de siempre en el idioma de la llamada. */
    fun phrase(own: String = pets.pass()) = if (own.isBlank()) Language.pack.pass.format(who) else named(own)
    private val who get() = book.name.ifEmpty { Language.pack.yours }
    private fun named(s: String) = s.replace("{agente}", who, true).replace("{agent}", who, true)
    /** Con lo que contesta a tu llamada, en el idioma en que se habla; vacío si has elegido que no salude. */
    fun greeting(saved: String = pets.greet()) = named(Greeting.of(saved))

    // ---- En la llamada ----
    private val talk = ArrayDeque<Line>()
    private val recap = ArrayDeque<Line>()
    private var told = 0                      // hasta dónde sabe ya tu agente
    private var call = 0                      // cambia con cada llamada
    private var question = 0                  // y con cada pregunta
    private var fails = 0; private var active = false
    private val open = ArrayDeque<String>()   // lo que has dicho y aún no tiene respuesta
    private var soul = ""
    var busy = false; private set
    /** El que contesta en esta llamada. Solo entra uno que haya demostrado que sabe pasar los encargos. */
    var using: String? = null; private set
    val on get() = active && fails < 2 && using != null && book.id.isNotEmpty()
    /** Por qué le ha tocado a tu agente, si no lo ha decidido el modelo. */
    var why = ""; private set

    /** [recent]: lo último que hablaste con tu agente, para no empezar de cero. Él ya lo sabe. */
    fun start(reason: String?, recent: List<Line> = emptyList()) {
        question++; call++; talk.clear(); recap.clear(); missed.clear(); fails = 0; open.clear(); busy = false; active = true; tries = 0; warm = false; heard = false
        using = model?.takeIf { it == settings.lightOk() }
        recent.forEach { add(it.who, it.text, record = false) }; told = talk.size
        if (!reason.isNullOrBlank()) add(Line.AGENT, reason)
        if (runner.connected) ready()
    }
    fun stop() { question++; call++; active = false; busy = false; talk.clear(); recap.clear(); missed.clear(); open.clear(); using = null }

    private var warm = false
    /** Primer contacto, antes de que hables, para que la primera respuesta no pague el arranque. */
    fun ready() {
        if (!active || warm) return
        warm = true; val g = call
        fun go() { if (g != call) return; runner.character(book.id) { soul = it.take(1500) }; probe() }
        if (book.id.isEmpty() || models.fast.isEmpty()) runner.reload { go() } else go()
    }
    /**
     * Un encargo de prueba: si no sabe pasarlo o no contesta, le toca al siguiente y, si no hay, a tu agente.
     * Un atasco pasajero no lo descarta: se repite y, mientras, contesta tu agente.
     */
    private fun probe() {
        val g = call
        val l = if (pets.light() == "") (listOfNotNull(model) + models.fast).distinct().filter { it.substringBefore('/') !in shut } else listOfNotNull(model)
        fun next(i: Int, left: Int) {
            if (l.getOrNull(i)?.substringBefore('/') in shut) return next(i + 1, 2)
            val m = l.getOrNull(i) ?: run { if (l.isNotEmpty()) off(); return }
            alive = false
            runner.run(book.id, m, prompt.of(listOf(Line(Line.YOU, Language.pack.errand)), pets.lightHow(), soul), 8000) { s, e, ms ->
                if (g != call) return@run
                val slow = ms > 5000; val good = s != null && prompt.passes(s)
                write("ligera $m: ${if (good) "lista en $ms ms" else if (s != null) "no sabe pasar encargos" else "no va: ${e.take(80)}"}")
                if (good && !slow) { using = m; fails = 0; settings.setLightOk(m); tell(""); return@run }
                if (!(slow && alive && settings.lightOk() == m)) using = null
                if (s == null && denied(e)) shut += m.substringBefore('/')
                if (slow && left > 0) return@run next(i, left - 1)
                if (!slow && settings.lightOk() == m) settings.setLightOk("")
                next(i + 1, 2)
            }
        }
        next(0, 2)
    }
    /** No responde: contesta tu agente, y en un rato se vuelve a probar. */
    private fun off() {
        using = null; tell(tr("%s no responde. Te contesta %s.", model?.let(Models::nice) ?: tr("El modelo elegido"), agent))
        val g = call; if (tries++ < 3 && model?.substringBefore('/') !in shut) timer.after(20_000) { if (g == call) probe() }
    }
    private var tries = 0
    /** Proveedores a los que tu OpenClaw no tiene acceso por esta vía: no se insiste, porque OpenClaw los apartaría un rato también para tu agente. */
    internal val shut = HashSet<String>()
    internal fun denied(why: String) = DENIED.containsMatchIn(why)
    /** Solo el modelo, los tiempos y el motivo de un fallo. */
    internal fun write(s: String) { journal.log(s); journal.save(listOf(s)) }
    private fun add(who: Int, t: String, record: Boolean = true) {
        val line = Line(who, t.replace(Regex("\\s+"), " ").trim()); talk += line
        if (record) { recap += line; if (recap.size > 80) recap.removeFirst() }
        while (talk.size > 24) { val x = talk.removeFirst(); if (told > 0) told-- else missed += x }
    }
    /** Lo que ya no se le va a contar en la llamada. */
    private val missed = ArrayList<Line>()
    private fun caughtUp(kept: Int = 0) { missed += talk.drop(told).dropLast(kept); told = talk.size }

    /** Lo que ha dicho tu agente en la llamada, para poder seguir la conversación. */
    fun agentSaid(t: String) { if (active && t.isNotBlank()) { caughtUp(); add(Line.AGENT, t.take(600)); told = talk.size } }
    /** Lo que le has dicho directamente a él. */
    fun toAgent(t: String) { if (active) { heard = true; caughtUp(); add(Line.YOU, t); told = talk.size } }
    fun cancel() { question++; busy = false; open.clear() }
    /**
     * El modelo ya está contestando, aunque el texto llegue al final. Un rato por minuto OpenClaw entrega con unos segundos de retraso:
     * si la respuesta ya existe, esperarla es más rápido que empezar de cero con tu agente.
     */
    fun alive() { alive = true }
    private var alive = false

    /** Contesta con una frase, o con null si le toca a tu agente. [words]: todo lo que has dicho desde la última respuesta. */
    fun ask(t: String, reply: (text: String?, words: String) -> Unit) {
        heard = true
        // Si solo faltaba el final de la frase, llega entera otra vez.
        val last = open.lastOrNull()
        if (last != null && Words.starts(Words.split(t), Words.split(last)) && talk.lastOrNull()?.who == Line.YOU) { open[open.size - 1] = t; talk.last().text = t }
        else { open += t; add(Line.YOU, t) }
        val g = ++question; val m = using ?: return; busy = true
        val words = open.joinToString(" ")
        fun end(s: String?) { if (g != question) return; busy = false; question++; open.clear(); if (s != null) add(Line.FAST, s); reply(s, words) }
        fun failed(reason: String, log: String) { fails++; why = reason; journal.log("ligera: $log"); if (fails == 2) off(); end(null) }
        alive = false; var more = 1; why = ""
        val late = object : Runnable { override fun run() {
            if (g != question) return
            if (alive && more-- > 0) timer.after(5000, this) else failed(", sin respuesta a tiempo", "sin respuesta a tiempo") } }
        timer.after(5000, late)
        runner.run(book.id, m, prompt.of(talk, pets.lightHow(), soul), 15_000) { s, e, _ ->
            timer.cancel(late); if (g != question) return@run
            if (s == null) return@run failed(", fallo: ${e.take(60)}", e.take(60))
            fails = 0; val slip = !prompt.passes(s) && Language.pack.promises(s)
            if (slip) why = ", por prometer algo"
            end(if (slip || prompt.passes(s)) null else s)
        }
    }
    /** Lo hablado con la voz rápida que tu agente aún no sabe. */
    fun catchUp(words: String): String {
        val l = talk.drop(told).filter { it.text !in words }; caughtUp(kept = talk.size - told); missed += l.dropLast(6)
        return written(l.takeLast(6))
    }
    /** Has dicho algo en esta llamada. */
    private var heard = false
    /** Todo lo de esta llamada que tu agente no ha oído, para que entre en el resumen. Si solo ha hablado ella, como al decirte por qué llama, no hay nada que resumir. */
    fun untold() = if (heard) written(missed + talk.drop(told)) else ""
    private fun written(l: List<Line>): String {
        val (me, you) = if (Language.talk == "es") "Yo: " to "Tú: " else "Me: " to "You: "
        return l.joinToString(" ") { (if (it.who == Line.YOU) me else you) + it.text.take(200) }.replace('[', '(').replace(']', ')')
    }

    fun transcript(): String = if (!heard) "" else recap.joinToString("\n") {
        (if (it.who == Line.YOU) "User: " else "Assistant: ") + it.text.take(1200)
    }.let { if (it.length <= 8000) it else it.take(2300).substringBeforeLast('\n', "") + "\n…\n" + it.takeLast(5650).substringAfter('\n', "") }

    /** Una pregunta suelta para configurar la app: con el modelo de la charla o, si no hay, con el de tu agente. */
    fun once(text: String, agentId: String = book.id, done: (String?, String) -> Unit) {
        val l = listOfNotNull(model?.takeIf { it == settings.lightOk() }, book.model.takeIf { '/' in it }, model).distinct()
        fun go(i: Int, why: String) { val m = l.getOrNull(i) ?: return done(null, why); runner.run(agentId, m, text, 40_000) { s, e, _ -> if (s != null) done(s, "") else go(i + 1, e) } }
        go(0, tr("No veo ningún modelo en tu OpenClaw."))
    }

    private companion object { val DENIED = Regex("sign in|api key|auth|credential|forbidden|billing|40[123]", RegexOption.IGNORE_CASE) }
}
