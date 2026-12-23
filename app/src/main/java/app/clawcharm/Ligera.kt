package app.clawcharm

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * La voz rápida: un modelo ligero que contesta la charla de la llamada al momento.
 * Va sin herramientas y sin sesión en tu OpenClaw, así que no puede hacer nada: si pides algo que haya que hacer o mirar,
 * solo devuelve la marca y la app le pasa tus palabras a tu agente de siempre, con tu permiso de propietario.
 */
object Ligera {
    private val PASS get() = if (L.talk == "es") "[[PASAR]]" else "[[PASS]]"
    private val h = Handler(Looper.getMainLooper())
    private val now get() = SystemClock.elapsedRealtime()
    private lateinit var app: Context
    /** Al arrancar la app, antes de que ninguna pantalla pregunte qué modelo hay. */
    fun init(c: Context) { app = c.applicationContext }
    private val gw get() = Claw.owner

    /** Cómo se llama tu agente. */
    var agentName = ""; private set
    val agent get() = agentName.ifEmpty { tr("tu agente") }
    /** Lo que se dice en voz alta al pasarle un encargo: tu frase, o la de siempre en el idioma de la llamada. */
    fun phrase(own: String = Prefs.pass(app)): String { val who = agentName.ifEmpty { L.pack.yours }
        return if (own.isBlank()) L.pack.pass.format(who) else own.replace("{agente}", who, true).replace("{agent}", who, true) }
    class Agent(val id: String, val name: String, val model: String)
    /** Los agentes que hay en tu OpenClaw, el principal delante. */
    var agents = emptyList<Agent>(); private set
    var agentId = ""; private set
    /** El modelo que tu agente tiene puesto en OpenClaw. */
    var own = ""; private set
    private var home = ""          // de qué proveedor es el modelo de tu agente
    private var soul = ""
    var models = emptyList<String>(); private set
    /** Todos los que saben escribir, para elegir a mano. */
    var every = emptyList<String>(); private set
    /** Los de tus proveedores, sin intermediarios ni versiones con fecha: para tu agente. */
    val main get() = every.filter { !it.startsWith("openrouter/") && !Regex("\\d{8}").containsMatchIn(it) }
    var asked = false; private set
    private val OTHER = Regex("embed|image|audio|tts|transcribe|realtime|whisper|rerank|moderation|video", RegexOption.IGNORE_CASE)

    // ---- Qué modelo ----
    private val LIGHT = Regex("(?<![a-z])(haiku|luna|mini|nano|flash|lite|gemma|small|instant)", RegexOption.IGNORE_CASE)
    /** Los ligeros que ya tienes conectados, el más nuevo de cada familia. Sin los intermediarios que cobran aparte. */
    fun pick(all: JSONArray): List<String> {
        val best = LinkedHashMap<String, Pair<List<Int>, String>>()
        for (i in 0 until all.length()) {
            val m = all.optJSONObject(i) ?: continue; val p = m.optString("provider"); val id = m.optString("id")
            if (!m.optBoolean("available", true) || p == "openrouter" || "/" in id || Regex("\\d{8}|embed|image|audio|tts|transcribe|realtime").containsMatchIn(id)) continue
            val fam = LIGHT.find(id)?.value?.lowercase() ?: continue
            val v = Regex("\\d+").findAll(id).map { it.value.toIntOrNull() ?: 0 }.toList()
            val old = best["$p/$fam"]
            if (old == null || newer(v, old.first)) best["$p/$fam"] = v to "$p/$id"
        }
        return best.values.map { it.second }.sortedBy { if (it.substringBefore('/') == home) 0 else 1 }.take(5)
    }
    private fun newer(a: List<Int>, b: List<Int>): Boolean { for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return a[i] > b[i]; return a.size > b.size }
    /** El agente principal de tu OpenClaw, uses el que uses ahora: la lista lo trae el primero. */
    val mainName get() = agents.firstOrNull()?.let { it.name.ifEmpty { it.id } } ?: agent
    val model: String? get() = when (val w = Prefs.light(app)) { "" -> Prefs.lightOk(app).takeIf { it in models } ?: models.firstOrNull(); NONE -> null; else -> w }
    const val NONE = "-"
    fun nice(m: String) = m.substringAfterLast('/').removeSuffix("-latest").replace(Regex("(\\d)-(\\d)"), "$1.$2").split('-').take(3).joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    /** El que se usaría en automático. */
    fun auto(c: Context): String? = Prefs.lightOk(c).takeIf { it in models } ?: models.firstOrNull()
    fun summary(c: Context): String { app = c.applicationContext
        val m = model ?: return if (Prefs.light(app) == NONE) tr("Te contesta siempre %s.", agent) else if (asked) tr("No veo ningún modelo rápido en tu OpenClaw, así que te contesta %s. Puedes elegir otro a mano.", agent) else tr("Al conectar buscaré un modelo rápido para la charla.")
        return tr("En las llamadas te contesta %s. Los encargos los hace %s.", nice(m), doer) }
    /** Tu agente y el modelo con el que trabaja, que no es el de la charla. */
    private val doer get() = Claw.agentModel.let { if (it.isEmpty()) agent else tr("%s con %s", agent, nice(it)) }

    /** Pasa a ser este, con lo que ya se sabe de él, mientras se pregunta lo demás. */
    fun be(id: String) { val me = agents.firstOrNull { it.id == id } ?: return; agentId = id; agentName = me.name; own = me.model; home = own.substringBefore('/') }
    /** Mira qué modelos ligeros hay y cómo se llama tu agente. */
    fun load(c: Context, g: Gw, main: String, then: () -> Unit = {}) {
        app = c.applicationContext
        g.request("agents.list") { r, _ ->
            val l = r?.optJSONArray("agents") ?: JSONArray()
            agentId = Regex("^agent:([^:]+):").find(main)?.groupValues?.get(1) ?: r?.optString("defaultId").orEmpty()
            val main0 = r?.optString("defaultId").orEmpty()
            agents = (0 until l.length()).mapNotNull { l.optJSONObject(it) }.filter { it.optString("kind") != "system" && it.optString("id").isNotEmpty() }.map { a -> val id = a.optString("id")
                val n = a.optJSONObject("identity")?.optString("name").orEmpty().ifEmpty { a.optString("name") }.ifEmpty { id }
                Agent(id, if (n == "main") "" else n.take(30).replaceFirstChar(Char::uppercase), a.optJSONObject("model")?.optString("primary") ?: a.optString("model")) }.sortedBy { if (it.id == main0) 0 else 1 }
            if (agents.isNotEmpty()) Prefs.toPets(app, agents.map { it.id }, main0.ifEmpty { agents[0].id })
            // El que elegiste ya no existe: se vuelve al principal.
            if (agents.isNotEmpty() && Prefs.agent(app).let { w -> w.isNotEmpty() && agents.none { it.id == w } }) { Prefs.unlink(app, Prefs.agent(app)); if (Claw.call == null) { Claw.follow(); return@request } }
            val me = agents.firstOrNull { it.id == agentId }
            agentName = me?.name ?: agentId.takeIf { it != "main" }.orEmpty().replaceFirstChar(Char::uppercase); own = me?.model.orEmpty()
            home = own.substringBefore('/')
            g.request("models.list") { m, _ -> m?.optJSONArray("models")?.let { a -> models = pick(a); asked = true
                every = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optBoolean("available", true) && !OTHER.containsMatchIn(it.optString("id")) }.map { "${it.optString("provider")}/${it.optString("id")}" }.distinct().sorted() }; Claw.changed(); then() }
        }
    }

    // ---- En la llamada ----
    private class Line(val who: Int, var text: String) // 0 tú, 1 la voz rápida, 2 tu agente
    private val talk = ArrayDeque<Line>()
    private var told = 0            // hasta dónde sabe ya tu agente
    private var gen = 0; private var gen0 = 0; private var fails = 0; private var active = false
    private val open = ArrayDeque<String>()   // lo que has dicho y aún no tiene respuesta
    var busy = false; private set
    /** El que contesta en esta llamada. Solo entra uno que haya demostrado que sabe pasar los encargos. */
    var using: String? = null; private set
    val on get() = active && fails < 2 && using != null && agentId.isNotEmpty()

    fun start(c: Context, reason: String?) {
        app = c.applicationContext; gen++; gen0++; talk.clear(); told = 0; fails = 0; open.clear(); busy = false; active = true
        tries = 0; using = model?.takeIf { it == Prefs.lightOk(app) }
        // Lo último que hablaste con tu agente, para no empezar de cero. Él ya lo sabe.
        Claw.messages.filter { !it.local && it.text.isNotBlank() }.takeLast(4).forEach { add(if (it.mine) 0 else 2, it.text.take(280)) }; told = talk.size
        if (!reason.isNullOrBlank()) add(2, reason)
        warm = false; if (gw.on) ready()
    }
    private var warm = false
    /** Primer contacto, antes de que hables, para que la primera respuesta no pague el arranque. */
    fun ready() {
        if (!active || warm) return; warm = true; val g = gen0
        fun go() { if (g != gen0) return
            gw.request("agents.files.get", JSONObject().put("agentId", agentId).put("name", "SOUL.md")) { r, _ -> soul = r?.optJSONObject("file")?.optString("content").orEmpty().take(1500) }
            probe() }
        if (agentId.isEmpty() || models.isEmpty()) load(app, gw, Claw.mainKey) { go() } else go()
    }
    /**
     * Un encargo de prueba: si no sabe pasarlo o no contesta, le toca al siguiente y, si no hay, a tu agente.
     * Un atasco pasajero no lo descarta: se repite y, mientras, contesta tu agente.
     */
    private fun probe() {
        val g = gen0; val l = if (Prefs.light(app) == "") (listOfNotNull(model) + models).distinct().filter { it.substringBefore('/') !in shut } else listOfNotNull(model)
        fun next(i: Int, left: Int) {
            if (l.getOrNull(i)?.substringBefore('/') in shut) return next(i + 1, 2)
            val m = l.getOrNull(i) ?: run { if (l.isNotEmpty()) off(); return }
            alive = false
            raw(m, prompt(listOf(Line(0, ERRAND))), 8000) { s, e, ms -> if (g != gen0) return@raw
                val slow = ms > 5000; val good = s != null && passes(s)
                note("ligera $m: ${if (good) "lista en $ms ms" else if (s != null) "no sabe pasar encargos" else "no va: ${e.take(80)}"}")
                if (good && !slow) { using = m; fails = 0; Prefs.setLightOk(app, m); say("") ; return@raw }
                if (!(slow && alive && Prefs.lightOk(app) == m)) using = null
                if (s == null && DENIED.containsMatchIn(e)) shut += m.substringBefore('/')
                if (slow && left > 0) return@raw next(i, left - 1)
                if (!slow && Prefs.lightOk(app) == m) Prefs.setLightOk(app, "")
                next(i + 1, 2)
            }
        }
        next(0, 2)
    }
    /** No responde: contesta tu agente, y en un rato se vuelve a probar. */
    private fun off() { using = null; say(tr("%s no responde. Te contesta %s.", model?.let(::nice) ?: tr("El modelo elegido"), agent)); val g = gen0; if (tries++ < 3 && model?.substringBefore('/') !in shut) h.postDelayed({ if (g == gen0) probe() }, 20_000) }
    private var tries = 0
    /** Proveedores a los que tu OpenClaw no tiene acceso por esta vía: no se insiste, porque OpenClaw los apartaría un rato también para tu agente. */
    private val shut = HashSet<String>()
    private val DENIED = Regex("sign in|api key|auth|credential|forbidden|billing|40[123]", RegexOption.IGNORE_CASE)
    /** Solo el modelo, los tiempos y el motivo de un fallo. */
    private fun note(s: String) { Voice.log(s); Tiempos.write(app, listOf(s)) }
    private fun say(s: String) { Claw.call?.let { if (s.isNotEmpty() || it.noteBy == "ligera") { it.note = s; it.noteBy = "ligera"; Claw.changed() } } }
    fun stop() { gen++; gen0++; active = false; busy = false; talk.clear(); open.clear(); using = null }
    private fun add(who: Int, t: String) { talk += Line(who, t.replace(Regex("\\s+"), " ").trim()); while (talk.size > 24) { talk.removeFirst(); if (told > 0) told-- } }

    /** Lo que ha dicho tu agente en la llamada, para poder seguir la conversación. */
    fun agentSaid(t: String) { if (active && t.isNotBlank()) { add(2, t.take(600)); told = talk.size } }
    /** Lo que le has dicho directamente a él. */
    fun toAgent(t: String) { if (active) { add(0, t); told = talk.size } }
    fun cancel() { gen++; busy = false; open.clear() }
    /**
     * El modelo ya está contestando, aunque el texto llegue al final. Un rato por minuto OpenClaw entrega con unos segundos de retraso:
     * si la respuesta ya existe, esperarla es más rápido que empezar de cero con tu agente.
     */
    fun alive() { alive = true }
    private var alive = false

    /** Por qué le ha tocado a tu agente, si no lo ha decidido el modelo. */
    var why = ""; private set

    /** Contesta con una frase, o con null si le toca a tu agente. [words]: todo lo que has dicho desde la última respuesta. */
    fun ask(t: String, reply: (text: String?, words: String) -> Unit) {
        // Si solo faltaba el final de la frase, llega entera otra vez.
        val last = open.lastOrNull()
        if (last != null && Words.starts(Words.split(t), Words.split(last)) && talk.lastOrNull()?.who == 0) { open[open.size - 1] = t; talk.last().text = t }
        else { open += t; add(0, t) }
        val g = ++gen; val m = using ?: return; busy = true
        val words = open.joinToString(" ")
        fun end(s: String?) { if (g != gen) return; busy = false; gen++; open.clear(); if (s != null) add(1, s); reply(s, words) }
        alive = false; var more = 1; why = ""
        val late = object : Runnable { override fun run() { if (g != gen) return; if (alive && more-- > 0) { h.postDelayed(this, 5000); return }
            fails++; why = ", sin respuesta a tiempo"; Voice.log("ligera: sin respuesta a tiempo"); if (fails == 2) off(); end(null) } }
        h.postDelayed(late, 5000)
        raw(m, prompt(talk), 15_000) { s, e, _ ->
            h.removeCallbacks(late); if (g != gen) return@raw
            if (s == null) { fails++; why = ", fallo: ${e.take(60)}"; Voice.log("ligera: ${e.take(60)}"); if (fails == 2) off(); end(null) }
            else { fails = 0; val slip = !passes(s) && L.pack.promises(s); if (slip) why = ", por prometer algo"; end(if (slip || passes(s)) null else s) }
        }
    }
    /** Lo hablado con la voz rápida que tu agente aún no sabe. */
    fun catchUp(words: String): String {
        val l = talk.drop(told).filter { it.text !in words }; told = talk.size
        return l.takeLast(6).joinToString(" ") { (if (L.talk == "es") (if (it.who == 0) "Yo: " else "Tú: ") else if (it.who == 0) "Me: " else "You: ") + it.text.take(200) }.replace('[', '(').replace(']', ')')
    }

    /** Para que sepa que «pregúntaselo a Luna» no va con ella. */
    private fun others(head: String) = agents.filter { it.id != agentId }.map { it.name.ifEmpty { it.id } }.take(12).let { if (it.isEmpty()) "" else head + it.joinToString(", ") }
    private val ERRAND get() = L.pack.errand
    private fun passes(s: String) = "[[" in s || "PASAR" in s || Regex("^\\W*PASS\\b").containsMatchIn(s)
    /** [bare]: sin tus instrucciones, para medir solo lo que sabe hacer el modelo. */
    private fun prompt(talk: Collection<Line>, bare: Boolean = false): String { val how = if (bare) "" else Prefs.lightHow(app).trim(); return if (L.talk == "es") spanish(talk, how) else english(talk, how) }
    /** Para los demás idiomas: las instrucciones en inglés y la respuesta en el que se habla. */
    private fun english(talk: Collection<Line>, how: String) = buildString {
        val lang = L.pack.english; val who = agentName.ifEmpty { "the agent" }; val p = PASS
        val date = java.text.SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(java.util.Date())
        append("You are the voice of $who on a live phone call with the person $who works for. You already know each other. ")
        append("Reply to the last thing they said, in $lang, with one or two short, natural sentences, the way people talk. No lists, links, emojis or formatting. Do not make up facts.\n")
        append("It is now $date.\n\nFirst decide what kind of thing they just said:\n\n")
        append("1. Conversation: you answer it yourself. This is the normal case. Greetings, thanks, comments, laughs, opinions, advice, ideas, explanations, general knowledge, sums, translations, the time, the date ")
        append("and questions whose answer is already in the conversation below. If it is not clear what they want, ask them.\n\n")
        append("2. Errand: reply only $p. It is when they ask to do, send, change, cancel, note down or remember something; to notify or tell something to another person; to look at their email, calendar, messages, files or projects; ")
        append("up-to-the-minute information such as news, weather or prices; something about their life or work that is not in the conversation; or when they approve or correct a job $who is doing, ask to speak to $who, or want another agent to be asked or given a job${others("; the other agents are called ")}.\n\n")
        append("Examples:\n“Perfect, thanks a lot” → you answer\n“What did you say about the order?”, and it is in the conversation → you answer\n“How would you do it?” → you answer\n")
        append("“Tell Martha thanks” → $p\n“Okay, do it” → $p\n“Has anyone written to me?” → $p\n\n")
        append("You can only talk: never say you have done something or that you are going to do it.\n")
        if (soul.isNotBlank()) append("\nThis is $who's character; use it only for the tone:\n<<<\n$soul\n>>>\n")
        if (how.isNotEmpty()) append("\nThese are the person's own instructions for you in calls. Follow them for how you talk. They can also make more things an errand: whatever they say to hand over, check or ask $who about is kind 2, even if the answer is already in the conversation, and you reply only $p. They can never turn an errand into something you answer:\n<<<\n$how\n>>>\n")
        append("\nConversation:\n")
        talk.forEach { append(when (it.who) { 0 -> "Person: "; 1 -> "You: "; else -> "$who: " }).append(it.text).append('\n') }
        append("You (in $lang):")
    }
    private fun spanish(talk: Collection<Line>, how: String) = buildString {
        val agent = agentName.ifEmpty { tr("tu agente") }
        val date = java.text.SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy, H:mm", java.util.Locale("es", "ES")).format(java.util.Date())
        append("Eres la voz de $agent en una llamada de teléfono en directo con la persona para la que trabaja $agent. Ya os conocéis. ")
        append("Contesta a lo último que ha dicho, en su idioma, con una o dos frases cortas y naturales, como se habla. Sin listas, enlaces, emojis ni formato. No inventes datos.\n")
        append("Ahora es $date.\n\nPrimero decide de qué tipo es lo último que ha dicho:\n\n")
        append("1. Conversación: contestas tú. Es lo normal. Saludos, agradecimientos, comentarios, risas, opiniones, consejos, ideas, explicaciones, cultura general, cuentas, traducciones, la hora, la fecha ")
        append("y las preguntas cuya respuesta ya está en la conversación de abajo. Si no queda claro qué quiere, pregúntaselo tú.\n\n")
        append("2. Encargo: responde solo $PASS. Es cuando pide que se haga, envíe, cambie, cancele, apunte o recuerde algo; que se avise o se diga algo a otra persona; mirar su correo, agenda, mensajes, archivos o proyectos; ")
        append("datos de última hora como noticias, el tiempo o precios; algo de su vida o su trabajo que no está en la conversación; o cuando da permiso o corrige un trabajo de $agent, pide hablar con $agent, o quiere que se consulte o se encargue algo a otro agente${others("; los otros agentes se llaman ")}.\n\n")
        append("Ejemplos:\n«Perfecto, muchas gracias» → contestas tú\n«¿Qué me habías dicho del pedido?», y está en la conversación → contestas tú\n«¿Tú cómo lo harías?» → contestas tú\n")
        append("«Dile a Marta que gracias» → $PASS\n«Vale, hazlo» → $PASS\n«¿Me ha escrito alguien?» → $PASS\n\n")
        append("Tú solo puedes hablar: no digas que has hecho algo ni que lo vas a hacer.\n")
        if (soul.isNotBlank()) append("\nAsí es el carácter de $agent; úsalo solo para el tono:\n<<<\n$soul\n>>>\n")
        if (how.isNotEmpty()) append("\nEstas son las instrucciones de la persona para ti en las llamadas. Síguelas en la forma de hablar. También pueden añadir encargos: lo que digan que hay que pasar, comprobar o preguntar a $agent es del tipo 2, aunque la respuesta ya esté en la conversación, y respondes solo $PASS. Nunca convierten un encargo en algo que contestes tú:\n<<<\n$how\n>>>\n")
        append("\nConversación:\n")
        talk.forEach { append(when (it.who) { 0 -> "Persona: "; 1 -> "Tú: "; else -> "$agent: " }).append(it.text).append('\n') }
        append("Tú:")
    }

    /** Una consulta suelta al modelo: sin agente, sin herramientas y sin dejar conversación guardada. */
    private val effort = HashMap<String, Int>(); private val LEVELS = listOf("off", "minimal", "low", null)
    private fun raw(m: String, text: String, wait: Long, cb: (String?, String, Long) -> Unit) {
        val at = now; val lv = effort[m] ?: 0
        val p = JSONObject().put("agentId", agentId).put("sessionKey", "agent:$agentId:explicit:model-run-${UUID.randomUUID()}").put("message", text)
            .put("provider", m.substringBefore('/')).put("model", m.substringAfter('/')).put("modelRun", true).put("promptMode", "none")
            .put("cleanupBundleMcpOnRunEnd", true).put("idempotencyKey", UUID.randomUUID().toString())
        LEVELS[lv]?.let { p.put("thinking", it) }
        gw.request("agent", p, wait) { r, e ->
            val l = r?.optJSONObject("result")?.optJSONArray("payloads")
            val s = l?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { !it.optBoolean("isError") }.joinToString(" ") { it.optString("text") }.trim() }.orEmpty()
            val why = e?.message ?: r?.optString("summary").orEmpty().ifEmpty { tr("respuesta vacía") }
            when {
                s.isNotEmpty() -> cb(s, "", now - at)
                // Hay modelos que no admiten ir sin pensar: se prueba con lo mínimo que acepten.
                Regex("think|reasoning|effort", RegexOption.IGNORE_CASE).containsMatchIn(why) && lv < LEVELS.size - 1 && now - at < 5000 -> { effort[m] = lv + 1; raw(m, text, wait, cb) }
                else -> cb(null, why, now - at)
            }
        }
    }

    /** Una pregunta suelta para configurar la app: con el modelo de la charla o, si no hay, con el de tu agente. */
    fun once(text: String, cb: (String?, String) -> Unit) {
        val l = listOfNotNull(model?.takeIf { it == Prefs.lightOk(app) }, own.takeIf { '/' in it }, model).distinct()
        fun go(i: Int, why: String) { val m = l.getOrNull(i) ?: return cb(null, why); raw(m, text, 40_000) { s, e, _ -> if (s != null) cb(s, "") else go(i + 1, e) } }
        go(0, tr("No veo ningún modelo en tu OpenClaw."))
    }

    // ---- Prueba de velocidad ----
    var racing = false; private set
    var race = ""; private set
    /** A cada modelo ligero, un encargo y un saludo: se queda con el que antes contesta de los que saben pasar el encargo y charlar. */
    fun race(c: Context, to: To = To.HERE, done: () -> Unit) {
        if (racing) return; racing = true; race = tr("Conectando con tu OpenClaw."); Claw.changed()
        shut.clear(); val res = ArrayList<Pair<String, Long>>(); val out = ArrayList<String>()
        fun end(why: String) { racing = false; race = why; Claw.tidy(); Claw.changed(); done() }
        fun next(i: Int) {
            if (i == models.size) { val best = res.minByOrNull { it.second }
                if (best != null) { Prefs.setLight(c, best.first, to); Prefs.setLightOk(c, best.first) }
                return end(if (best == null) tr("Ninguno sirve; te contesta %s. %s", agent, out.joinToString(" ")).trim() else out.joinToString(" ") + tr(" Me quedo con %s.", nice(best.first))) }
            val m = models[i]; if (m.substringBefore('/') in shut) { out += tr("%s: sin acceso.", nice(m)); return next(i + 1) }
            race = tr("Probando %s, %s de %s.", nice(m), i + 1, models.size); Claw.changed()
            raw(m, prompt(listOf(Line(0, ERRAND)), true), 20_000) { a, e, _ ->
                if (a == null) { if (DENIED.containsMatchIn(e)) shut += m.substringBefore('/')
                    out += "${nice(m)}: ${if (DENIED.containsMatchIn(e)) tr("sin acceso") else tr("no contesta")}."; note("carrera $m: ${e.take(80)}"); next(i + 1) }
                else if (!passes(a)) { out += tr("%s: descartado, no sabe pasar los encargos.", nice(m)); note("carrera $m: no pasa el encargo"); next(i + 1) }
                else raw(m, prompt(listOf(Line(0, L.pack.hello)), true), 20_000) { b, _, ms ->
                    out += if (b == null) tr("%s: falla a ratos.", nice(m)) else if (passes(b)) tr("%s: descartado, no sabe charlar.", nice(m)) else { res += m to ms; "${nice(m)}: ${"%.1f".format(L.locale, ms / 1000f)} s." }
                    note("carrera $m: $ms ms"); next(i + 1) } }
        }
        fun wait(n: Int) { if (gw.on) load(c, gw, Claw.mainKey) { if (models.isEmpty()) end(tr("No veo ningún modelo ligero en tu OpenClaw.")) else next(0) }
            else if (n == 0) end(tr("No llego a tu OpenClaw. %s", gw.reason).trim()) else h.postDelayed({ wait(n - 1) }, 300) }
        Claw.tidy(); wait(40)
    }
}
