package app.clawcharm.chat

import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.ports.AgentSwitch
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.pets.domain.To
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.Wire
import app.clawcharm.shared.openclaw.Wires
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.time.Timer
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Un mensaje. [local]: un aviso de la app que tu OpenClaw no conoce. [clips]: los audios que trae. [kept]: los botones y archivos que guarda el canal.
 * Del historial, además: [at], cuándo; [of], de qué respuesta es; [mirror], que salió por el canal; [press], el botón que pulsaste; [begins], que con él empieza una conversación nueva.
 * [id]: el nombre con el que mandaste uno tuyo. [waiting]: es un audio que aún no ha llegado, y su texto lo pone la app.
 */
class Msg(val mine: Boolean, var text: String, val run: String? = null, val local: Boolean = false, var clips: List<Clip> = emptyList(),
    val at: Long = 0, val of: String = "", val mirror: Boolean = false, val press: String = "", var kept: List<Kept> = emptyList(), val begins: Boolean = false, val id: String = "", val call: CallCard? = null, val seenAt: Long = at) {
    var waiting = false
    val sounds get() = if (kept.isEmpty()) clips else clips + kept.flatMap { it.clips }
}

/** A quién le interesa lo que hace tu agente mientras contesta: a la llamada en curso. */
interface AgentWatcher {
    fun mood(m: Mood)
    fun heard(run: String, text: String, done: Boolean)
    /** [mine]: lo que ha fallado lo habías pedido desde este móvil. */
    fun failed(why: String, mine: Boolean)
}

/** La conversación con tu agente, la misma que tiene en tu OpenClaw: las fichas de llamadas se muestran aparte. */
class Conversation(
    private val pets: PetSettings, private val book: AgentBook, private val chat: ChatSettings, private val net: Wires, private val channel: Channel, private val timer: Timer, private val calls: () -> Boolean,
    /** Hay que volver a preguntar qué agentes hay. */
    private val reloadAgents: (then: () -> Unit) -> Unit,
    private val changed: () -> Unit,
    /** Ha llegado un mensaje de tu agente, de esta conversación o de la de otro de tus agentes en Clawcharm. [from]: el nombre completo de la conversación. [mine]: lo pediste desde este móvil. */
    private val arrived: (from: String, text: String, mine: Boolean) -> Unit = { _, _, _ -> },
) : AgentSwitch {
    private val owner get() = net.owner
    private val limited get() = net.limited

    val messages = mutableListOf<Msg>()
    private val callCards = CallCards()
    private var callsSince = 0L
    internal val chatRows get() = callCards.merge(messages, key, callsSince)
    internal fun callCard(card: CallCard) { if (callCards.put(card) && card.key == key) changed() }
    /** Ya se sabe qué hay en esta conversación: hasta entonces, que no haya mensajes no quiere decir que esté vacía. */
    var loaded = false; private set
    var unread = false; private set
    var open = false
        set(v) { field = v; if (v) { unread = false; loadHistory() } else { if (mood == Mood.ERR) mood = Mood.IDLE; if (channel.digs) past.trim(ENOUGH) } }
    /** Lo que hace tu agente, aunque en la llamada esté hablando la voz rápida. */
    var mood = Mood.IDLE; private set
    var error = ""
    /** La respuesta en marcha. */
    var run: String? = null; private set
    val busy get() = run != null || mood == Mood.THINK || mood == Mood.WORK || mood == Mood.TALK

    // ---- Con quién ----
    /** Su nombre completo en tu OpenClaw. */
    var key = "main"; private set
    /** La conversación principal que ofrece tu OpenClaw, antes de aplicar el agente que hayas elegido. */
    private var base = ""
    /** Hay instalaciones con una sola conversación para todo: ahí no se puede elegir agente. */
    val canPick get() = channel.on || AGENT.matches(base)
    private fun wanted(): String {
        val m = AGENT.find(base); val a = pets.agent()
        if (channel.on) return channel.key(a.ifEmpty { m?.groupValues?.get(1).orEmpty() })
        return if (m == null || a.isEmpty()) base else "agent:$a:${m.groupValues[2]}"
    }
    val agentId get() = pets.agent().ifEmpty { base.ifEmpty { key }.split(':').getOrNull(1).orEmpty() }.ifEmpty { book.id }
    /** El agente de esta conversación, o vacío si no lo dice. */
    val agentInKey get() = AGENT.find(key)?.groupValues?.get(1).orEmpty()
    /** Cambia de agente: para la mascota que llevas o para la general. */
    fun pick(id: String, to: To = To.HERE) { if (calls()) return; pets.setAgent(id, to); follow() }
    /** Se pone con el agente que toca ahora: su conversación, su nombre y su modelo son otros. En una llamada espera a que acabe. */
    override fun follow() {
        if (calls() || base.isEmpty()) return
        val k = wanted(); if (k == key) return changed()
        key = k; afresh(); book.be(agentId); messages.clear(); pending.clear(); stored.clear(); run = null; signed = ""; unread = false; mood = Mood.IDLE; error = ""
        missed = false; session = null; loadSession(); loadHistory(); watch(owner); watch(limited); reloadAgents {}; changed()
    }
    /** Se empieza o se deja de hablar por el canal. Si hay algo a medias, espera: cambiar de conversación lo perdería. */
    fun moved() { if (sending || run != null) timer.after(1500, ::moved) else follow() }
    override fun reload(then: () -> Unit) = reloadAgents(then)

    /** Hay conexión nueva. */
    fun linked(g: Wire) {
        val was = key; g.main.takeIf { it.isNotEmpty() }?.let { base = it; key = wanted() }; if (key != was) afresh()
        watched.remove(g); loadHistory(); watch(g); flush(); loadSession(g)
    }
    /** La conversación de la que avisa cada conexión. */
    private val watched = HashMap<Wire, String>()
    /** Pide que avise de lo que se vaya escribiendo aquí. La de propietario solo está con el chat o la llamada abiertos. Lo del canal, OpenClaw no se lo cuenta a nadie que no lo pida: la otra también lo hace, o no habría avisos. */
    private fun watch(g: Wire) {
        if (!g.on) return
        val old = watched[g]; val k = if (g === owner || Channel.owns(key)) key else null; if (old == k) return
        if (old != null) { watched.remove(g); g.request("sessions.messages.unsubscribe", JSONObject().put("key", old)) }
        if (k != null) { watched[g] = k; g.request("sessions.messages.subscribe", JSONObject().put("key", k)) }
    }
    fun reset() { callCards.clear(); afresh(); messages.clear(); stored.clear(); pressing.clear(); unread = false; mood = Mood.IDLE; run = null }

    // ---- Su modelo ----
    /** El modelo que firmó la última respuesta de tu agente. */
    var signed = ""; private set
    /** Lo que tu OpenClaw dice de esta conversación: su modelo y cuánto piensa. */
    private var session: JSONObject? = null
    private fun said(k: String) = session?.optString(k).orEmpty()
    /** El modelo con el que trabaja tu agente aquí. */
    val brain get() = said("model").let { m -> val p = said("modelProvider"); if (m.isEmpty()) "" else if (p.isEmpty()) m else "$p/$m" }.ifEmpty { signed.ifEmpty { book.model } }
    /** Lo elegiste tú para esta conversación; si no, es el suyo. */
    val brainPicked get() = said("modelOverrideSource") == "user"
    /** Cuánto puede pensar. Sin «ultra»: con él, OpenClaw reparte el trabajo entre subagentes, y en una llamada eso estorba. */
    val levels get() = session?.optJSONArray("thinkingOptions")?.let { l -> (0 until l.length()).map { l.optString(it) } }.orEmpty().filter { it != "ultra" }
    /** Cuánto piensa si no le dices nada. */
    val level get() = said("thinkingLevel").ifEmpty { said("thinkingDefault") }
    fun loadSession(g: Wire = net.best, then: () -> Unit = {}) {
        val k = key; if (!g.on) return then()
        g.request("sessions.list", JSONObject().put("search", k).put("limit", 20)) { r, _ ->
            if (r != null && k == key) {
                val s = r.optJSONArray("sessions").objects().firstOrNull { it.optString("key") == k } ?: r.optJSONObject("defaults")
                session = s?.let { x -> JSONObject().apply { for (n in KEPT) if (!x.isNull(n)) put(n, x.get(n)) } }; changed()
            }
            then()
        }
    }
    /** Cambia el modelo de esta conversación, o vuelve al de tu agente con "". Solo se llama si lo has aceptado. */
    fun setBrain(m: String, done: (String?) -> Unit) = owner.request("sessions.patch", JSONObject().put("key", key).put("model", m.ifEmpty { JSONObject.NULL })) { r, e ->
        if (r == null) done(e?.message.orEmpty()) else { signed = ""; loadSession(owner) { done(null) } } }

    // ---- Historial ----
    private val later = Runnable { loadHistory() }
    /** Había cosas nuevas, pero estaba llegando una respuesta: se mira al acabar. */
    private var missed = false
    private fun soon(ms: Long) { timer.cancel(later); timer.after(ms, later) }
    /** Lo que guarda el canal de esta conversación. */
    private val stored = LinkedHashMap<String, Kept>()
    /** Lo que ya se ha leído. */
    private val past = Past()
    /** Cuántos de [messages] salen de ahí. Detrás va lo que aún no cuenta tu OpenClaw: lo que acabas de mandar, lo que está llegando o un fallo. */
    private var settledCount = 0
    /** Es otra conversación, o aún no se sabe cuál. */
    private fun afresh() { callsSince = 0; loaded = false; past.clear(); settledCount = 0; dig = null; balked = false; behind = false; raw.clear(); owed.clear() }
    fun loadHistory() {
        val g = wire() ?: return; val k = key
        if (!Channel.owns(k)) return read(g, k)
        // Si no contesta, vale lo que ya se sabía.
        cards(g, k) { read(g, k) }
    }
    private fun wire() = if (owner.on) owner else if (limited.on) limited else null
    /** Pide lo que guarda el canal, desde lo más antiguo que se ve. */
    private fun cards(g: Wire, k: String, then: () -> Unit) = g.request("clawcharm.outbox", JSONObject().put("sessionKey", k).apply { if (past.deep) put("since", past.since - 60_000) }) { r, _ -> if (k != key) return@request
        if (r != null) {
            stored.clear(); Kept.all(r.optJSONArray("messages")).associateByTo(stored) { it.id }
            var changedCards = false
            for (p in r.optJSONArray("callSummaries").objects()) CallCard.read(p)?.takeIf { it.key == k }?.let { changedCards = callCards.put(it) || changedCards }
            if (changedCards) changed()
        }
        then() }
    private fun read(g: Wire, k: String) {
        g.request("chat.history", JSONObject().put("sessionKey", k).put("limit", LAST)) { r, e ->
            if (k != key) return@request
            // Si se ha cortado, se vuelve a pedir al conectar.
            if (r == null) { if (e?.code != "CLOSED" && !loaded) { loaded = true; changed() }; return@request }
            val running = r.optJSONObject("sessionInfo")?.optBoolean("hasActiveRun") == true
            if (!running && run != null && timer.now - lastEventAt > 5000) { run = null; mood = Mood.IDLE }
            if (run != null || pending.isNotEmpty()) { loaded = true; missed = true; changed(); return@request } // no pisar lo que está llegando
            missed = false; balked = false
            // Si es otra conversación, lo de antes que se estuviera leyendo iba con la que ya no está.
            if (!past.tail(r.optJSONArray("messages").objects(), r.optString("olderCursor"), LAST)) dig = null; if (!past.clean) behind = false
            build(messages.takeLastWhile { it.local })
            // Recién empezada una conversación solo hay unos pocos: se busca antes lo anterior, para no enseñarla a medias y empujarla después.
            if (!loaded && short) return@request dig(g, k)
            loaded = true; fill(); changed()
            if (past.clean && !past.end && !behind && Channel.owns(k) && channel.digs) g.request("clawcharm.earlier", place(past.first)) { p, _ -> if (k == key && p != null && past.clean) { if (p.has("messageId")) behind = true else past.end = true; changed() } }
        }
    }
    /** Rehace los mensajes con lo leído, y detrás [live]. */
    private fun build(live: List<Msg>) {
        val h = History.read(past.rows, past.starts && !past.end); callsSince = if (past.whole) h.from else maxOf(h.from, h.messages.firstOrNull { it.at > 0 }?.at ?: 0L); if (h.model.isNotEmpty()) signed = h.model
        if (h.messages.any { m -> m.kept.any { l -> l.files.any { it.id in just && it.at.isNotEmpty() } } }) just.clear()
        // Lo que ya va en uno que está llegando no se pone otra vez.
        val there = live.flatMap { m -> m.kept.map { it.id } }.toSet(); val kept = stored.values.filter { it.id !in there }; val l = if (kept.isEmpty()) h.messages else Kept.merge(h.messages, kept, past.whole, h.from)
        val still = owed.map { it.m }; val all = l.toMutableList(); owed.removeAll { !it.keep(all) }
        messages.clear(); messages += all; settledCount = all.size; messages += live.filter { it !in still }
    }

    // ---- Lo que solo se oye ----
    /** Una respuesta que tu agente ha escrito solo para que se oiga: [words]. Su audio llega unos segundos después, y hasta entonces OpenClaw no la guarda. [after]: detrás de qué va, que es tu mensaje. Si lo mandaste desde otro sitio no se sabe hasta que se lee. */
    private inner class Owed(val m: Msg, val words: String, private var after: Msg?) {
        private var placed = false
        /** La pone en su sitio. Devuelve si aún hace falta: no, si ya está su audio o si tu mensaje ha dejado de verse. */
        fun keep(l: MutableList<Msg>): Boolean {
            if (l.any { x -> x.sounds.isNotEmpty() && (x.of == m.run || x.kept.any { it.run == m.run }) }) return false
            val a = after ?: l.lastOrNull()?.also { after = it }; val i = if (a == null) -1 else l.indexOfLast { if (a.id.isEmpty()) it.at == a.at && it.mine == a.mine else it.id == a.id }
            // Tu mensaje puede no estar guardado todavía.
            if (i < 0) { if (!placed) l += m; return !placed }
            placed = true; l.add((i + 1 until l.size).firstOrNull { l[it].mine } ?: l.size, m); return true
        }
        /** Su audio no llega: que al menos se pueda leer. */
        fun tell() { m.text = words; m.waiting = false }
    }
    private val owed = mutableListOf<Owed>()
    private fun owe(m: Msg, words: String) {
        val o = Owed(m, words, messages.lastOrNull { it !== m && !it.local }?.takeIf { it.mine && m.run in mineRuns }); owed += o; m.text = tr("Preparando el audio"); m.waiting = true
        timer.after(VOICE) { if (o in owed) { o.tell(); changed() } }
    }

    // ---- Lo de antes ----
    private var dig: Dig? = null
    /** Se está leyendo lo de antes. */
    val digging get() = dig != null && loaded
    /** No se ha podido: no se vuelve a intentar solo. */
    private var balked = false
    /** Has empezado de cero, y antes había algo. */
    private var behind = false
    /** Hay más por encima de lo que se ve. */
    val more get() = past.cursor.isNotEmpty() || !past.end && Channel.owns(key) && channel.digs && (behind || !past.clean)
    /** Y sale solo al subir. Si has empezado de cero es porque querías el chat limpio: entonces hay que pedirlo. */
    val flows get() = more && !balked && !past.clean
    /** Lo hay, pero el complemento de tu OpenClaw es de antes de que supiera decir dónde. */
    val stuck get() = loaded && !more && !past.end && past.cut && !past.clean && channel.state == Channel.State.READY && Channel.owns(key) && !channel.digs
    private val short get() = dig == null && flows && past.rows.size < FEW
    /** Si hay poco que enseñar, busca lo de antes sin esperar a que subas. */
    fun fill() { if (loaded && short) wire()?.let { dig(it, key) } }
    /** Lee un trozo de lo de antes. */
    fun older() { val g = wire(); if (g == null || dig != null || !loaded || !more) return; balked = false; dig(g, key); changed() }
    private fun dig(g: Wire, k: String) { val d = Dig(g, k); dig = d; d.go(past.first) }
    private fun place(before: String) = JSONObject().put("agentId", agentInKey).apply { if (before.isNotEmpty()) put("before", before) }
    /** Primero lo que quede de esta conversación; después, una a una, las que hubo antes. Cada una se abre por su último mensaje, que hay que preguntar. */
    private inner class Dig(private val g: Wire, private val k: String) {
        private var asks = 0; private var got = 0
        private fun ask(method: String, p: JSONObject, then: (JSONObject) -> Unit) {
            if (++asks > 40) return over(true)
            g.request(method, p) { r, _ -> if (dig !== this) return@request; if (r == null) over(true) else then(r) }
        }
        /** [near]: junto a qué mensaje se está. */
        fun go(near: String) {
            if (got >= FEW) return over(false)
            if (past.cursor.isNotEmpty()) return page(JSONObject().put("cursor", past.cursor), near)
            if (!Channel.owns(k) || !channel.digs) return over(false)
            ask("clawcharm.earlier", place(near)) { r -> val id = r.optString("messageId")
                if (id.isEmpty()) { past.end = true; over(false) } else page(JSONObject().put("sessionId", r.optString("sessionId")).put("messageId", id), id) }
        }
        private fun page(p: JSONObject, near: String) = ask("chat.history", p.put("sessionKey", k).put("limit", LAST)) { r ->
            val n = past.above(r.optJSONArray("messages").objects(), r.optString("olderCursor"), p.has("messageId")); got += n
            // Junto a un mensaje que OpenClaw no enseña no sale nada: se sigue hacia atrás desde él.
            go(if (n > 0) past.first else near)
        }
        private fun over(bad: Boolean) {
            fun end() { if (dig !== this) return; dig = null; balked = bad; loaded = true; build(messages.drop(settledCount)); changed() }
            if (got > 0 && Channel.owns(k)) cards(g, k, ::end) else end()
        }
    }
    /** Lo último que habéis hablado. */
    fun recent(n: Int) = messages.filter { !it.local && !it.waiting && it.text.isNotBlank() }.takeLast(n)

    // ---- Lo que llega de OpenClaw ----
    private val seen = object : LinkedHashMap<String, Int>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Int>?) = size > 60 }
    private val mineRuns = LinkedHashSet<String>()
    fun isMine(run: String) = run in mineRuns
    /** Lo que está en marcha lo has pedido desde este móvil, no desde otro sitio. */
    val ours get() = busy && run in mineRuns
    private var lastEventAt = 0L

    /** [name]: «chat», lo que contesta; «agent», lo que hace. */
    fun event(name: String, p: JSONObject) {
        // Lo que hablas con tu agente en otro sitio, como Telegram, es de allí: ni entra en este chat ni avisa.
        if (p.optString("sessionKey") != key) return
        val run = p.optString("runId"); val seq = p.optInt("seq", -1); val k = "$name$run"
        // Iba a contestar solo con la voz, y tu OpenClaw no la tiene encendida: dice que no hay respuesta, pero sí la hay. Lo cuenta otra vez desde el principio, así que va antes de mirar el orden.
        if (History.nothing(p.optJSONObject("message"))) owed.firstOrNull { it.m.run == run }?.let { it.tell(); return changed() }
        // Propietario y limitada reciben lo mismo: cada paso se aplica una sola vez.
        if (seq >= 0) { if (seq <= (seen[k] ?: -1)) return; seen[k] = seq }
        lastEventAt = timer.now
        if (name == "chat") answers(run, p) else works(run, p)
    }
    /** Un mensaje ya acabado ha cambiado. Así llega el audio cuando tu agente contesta con voz: OpenClaw se lo añade al texto unos segundos después. */
    fun rewritten(p: JSONObject) { if (p.optString("sessionKey") == key && p.optString("phase") == "message") soon(300) }
    /** Se ha escrito algo en una conversación, quizá con un audio. */
    fun written(p: JSONObject) { if (p.optString("sessionKey") == key && History.clipsIn(p.optJSONObject("message")).isNotEmpty()) soon(300) }
    /** Lo que se cuenta de un mensaje en un aviso. */
    private fun brief(text: String, clips: List<Clip>, kept: List<Kept>) = text.ifEmpty { clips.firstOrNull()?.let { c -> History.noteLabel(c.ms.takeIf { it > 0 }) }.orEmpty() }
        .ifEmpty { kept.firstNotNullOfOrNull { k -> k.blocks.firstOrNull { it.text.isNotEmpty() }?.text?.replace("**", "") ?: k.clips.firstOrNull()?.let { History.noteLabel(null) } ?: k.files.firstOrNull()?.name }.orEmpty() }
    private fun works(run: String, p: JSONObject) {
        val phase = p.optJSONObject("data")?.optString("phase")
        if (p.optString("stream") == "lifecycle" && phase in listOf("end", "error"))
            // Los turnos internos sin respuesta acaban sin mensaje final: que no se quede pensando para siempre.
            timer.after(3000) { if (this.run == run) { finish(run); changed() } }
        if (p.optString("stream") != "tool" || run != this.run) return
        mood = if (phase in listOf("result", "end")) Mood.THINK else Mood.WORK
        changed()
    }
    /** Lo que va llegando de cada respuesta, tal cual. */
    private val raw = HashMap<String, String>()
    private fun answers(run: String, p: JSONObject) {
        val m = messages.lastOrNull { it.run == run && !it.mine }
        when (p.optString("state")) {
            "status" -> { this.run = run; if (mood != Mood.WORK && mood != Mood.TALK) mood = Mood.THINK }
            "delta" -> {
                this.run = run
                val whole = p.optJSONObject("message")?.let(History::textOf)
                val t = if (!whole.isNullOrEmpty()) whole else if (p.optBoolean("replace")) p.optString("deltaText") else raw[run].orEmpty() + p.optString("deltaText"); raw[run] = t
                val text = History.bare(t, true); if (m != null) m.text = text else if (text.isNotEmpty()) messages += Msg(false, text, run, seenAt = System.currentTimeMillis())
                mood = Mood.TALK
            }
            "final" -> {
                val got = p.optJSONObject("message"); val clips = History.clipsIn(got)
                val t = History.said(got, clips).takeIf { History.voice(it).isNotEmpty() } ?: History.clean(raw[run] ?: m?.text.orEmpty()); raw.remove(run)
                val text = History.bare(t); val words = if (text.isEmpty() && clips.isEmpty() && m?.kept.isNullOrEmpty()) History.aloud(t).spoken else ""; val told = if (words.isEmpty()) brief(text, clips, m?.kept.orEmpty()) else History.noteLabel(null)
                if (words.isNotEmpty()) owe(m ?: Msg(false, "", run).also { messages += it }, words)
                else if (told.isEmpty()) { if (m != null) messages.remove(m) } else if (m != null) { m.text = text; m.clips = clips } else messages += Msg(false, text, run, clips = clips, seenAt = System.currentTimeMillis())
                finish(run)
                if (told.isNotEmpty() && !open && !calls()) unread = true
                if (told.isNotEmpty()) arrived(key, told, run in mineRuns)
                // Si la conversación siguió desde otro sitio, así aparece también lo que se escribió allí.
                if (run !in mineRuns) soon(800)
            }
            "aborted" -> { raw.remove(run); finish(run); messages.removeAll { it.run == run && !it.mine && it.text.isBlank() } }
            "error" -> { raw.remove(run); fail(p.optString("errorMessage").ifEmpty { tr("Tu agente no ha podido responder.") }, run) }
        }
        changed()
    }

    // ---- Lo que llega por el canal ----
    /** Respuestas que ya han acabado, aunque OpenClaw no lo haya contado: una orden con «/» o un mensaje que se suma a lo que estaba en marcha. */
    private val settled = LinkedHashSet<String>()
    /** Un mensaje con botones o archivos, uno que tu agente manda por su cuenta, la respuesta a una orden o lo que se ha contestado. */
    fun told(p: JSONObject) {
        val from = p.optString("sessionKey"); val here = from == key; val run = p.optString("runId"); val id = p.optString("id")
        p.optJSONObject("callSummary")?.let { CallCard.read(it)?.takeIf { c -> here && c.key == from }?.let(::callCard); return }
        // Compatibilidad con avisos de resúmenes guardados por el complemento anterior.
        if (p.has("note")) { if (seen.put("note$id", 0) == null) rang(from, p.optString("note"), true); return }
        if (p.optBoolean("settled")) { if (here && settled.add(run)) { while (settled.size > 60) settled.remove(settled.first()); timer.after(1500) { if (this.run == run) { finish(run); changed() } } }; return }
        if (!p.has("at")) { Kept.answerIn(p)?.let { a -> card(id)?.answer = a; changed() }; return }
        // Llega por las dos conexiones: se aplica una vez.
        val k = Kept.read(p) ?: return; if (seen.put("kept$id", 0) != null) return
        val news = brief(k.text, k.clips, listOf(k))
        if (!here) { if (k.own) arrived(from, news, false); return }
        lastEventAt = timer.now; if (!k.plain) stored[id] = k
        val m = if (k.run.isEmpty() || k.said.isNotEmpty()) null else messages.lastOrNull { !it.mine && (it.run == k.run || it.of == k.run) }
        if (m != null && k.clips.isNotEmpty() && owed.removeAll { it.m === m }) { m.text = ""; m.waiting = false }
        if (m != null) m.kept += k else messages += Msg(false, k.text, k.run.ifEmpty { null }, at = k.at, kept = if (k.plain) emptyList() else listOf(k))
        // Lo que acompaña a una respuesta no avisa: ya avisa ella.
        if (k.own || k.said.isNotEmpty()) { if (!open && !calls()) unread = true; arrived(key, news, run in mineRuns) }
        changed()
    }
    /** Hay un mensaje que ya está en la conversación. Así llega también el aviso con la app sin conexión. */
    fun rang(from: String, text: String, mine: Boolean = false) { if (from == key) { if (!open) unread = true; loadHistory() }; arrived(from, text, mine); changed() }
    private fun card(id: String) = stored[id] ?: messages.firstNotNullOfOrNull { m -> m.kept.firstOrNull { it.id == id } }

    /** Lo que se está contestando, hasta que tu OpenClaw diga que le ha llegado. */
    private val pressing = HashMap<String, Int>()
    /** El botón elegido, o null si aún se puede contestar. */
    fun chosen(k: Kept) = k.answer?.n ?: pressing[k.id]
    /** Contesta con un botón. Va siempre por la conexión de propietario. Aunque se repita por un corte, a tu agente le llega una vez. */
    fun press(k: Kept, b: Choice) {
        if (b.url.isNotEmpty() || chosen(k) != null) return
        pressing[k.id] = b.n; val once = UUID.randomUUID().toString(); var tries = 0
        fun go() {
            owner.request("clawcharm.press", JSONObject().put("id", k.id).put("button", b.n).put("idempotencyKey", once), 60_000) { r, e ->
                if (e != null && passing(e, true) && ++tries < 10) { timer.after(if (slow(e, true)) 4000 else (e.retryAfter ?: 2000).coerceAtLeast(500), ::go); return@request }
                pressing.remove(k.id); net.tidy()
                if (r == null) return@request fail(tr("Tu respuesta no ha llegado: %s", e?.message.orEmpty()))
                if (b.again) messages += Msg(true, b.label) else card(k.id).let { (it ?: k).answer = Kept.answerIn(r) ?: Answer(b.n, b.label) }
                if (!r.optBoolean("duplicate")) started(r.optString("runId")); changed()
            }
        }
        net.tidy(); go(); changed()
    }
    /** Tu agente se ha puesto con ello. */
    private fun started(id: String) { if (id.isEmpty()) return; mineRuns += id; if (id in settled) { if (run == null) mood = Mood.IDLE } else if (run == null && (seen["chat$id"] ?: -1) < 0) { run = id; mood = Mood.THINK; lastEventAt = timer.now } }

    private fun finish(run: String?) { if (run == null || this.run == null || this.run == run) { this.run = null; mood = Mood.IDLE; if (missed) soon(800) } }
    private fun fail(why: String, run: String? = null) {
        error = why; this.run = null; mood = Mood.ERR
        messages += Msg(false, why, run, local = true); if (!open && !calls()) unread = true
        changed()
    }

    // ---- Lo que se envía ----
    private inner class Out(val key: String, val text: String, val limited: Boolean, val audio: JSONObject?, val files: List<Picked>, val msg: Msg, val done: () -> Unit) {
        var tries = 0; var sent = false
        val gw get() = if (limited) net.limited else owner
        /** Cuánto ha subido de cada archivo. */
        val got = IntArray(files.size)
        /** Cuándo avanzó por última vez. */
        var at = timer.now
        fun left() = files.indices.firstOrNull { got[it] < files[it].bytes.size }
    }
    private val pending = mutableListOf<Out>()
    /** Hay algo saliendo. */
    val sending get() = pending.isNotEmpty() || pressing.isNotEmpty()
    val sendingAsOwner get() = pending.any { !it.limited } || pressing.isNotEmpty()
    /** Los archivos del último mensaje, hasta que tu OpenClaw diga dónde los guarda: mientras, se sacan de aquí. */
    private val just = HashMap<String, ByteArray>()
    /** Lo que cabe ahora en un mensaje. */
    val room: Room get() = channel.uploads?.takeIf { Channel.owns(key) }?.let { Room(it.optInt("files"), it.optLong("file"), it.optLong("all"), true) } ?: Room.SMALL
    /** Por qué tanto por ciento van los archivos que están subiendo, o null si no sube ninguno. */
    val uploading: Int? get() = pending.filter { it.left() != null }.takeIf { it.isNotEmpty() && room.parts }?.let { l -> (l.sumOf { o -> o.got.sumOf { it.toLong() } } * 100 / l.sumOf { o -> o.files.sumOf { it.bytes.size.toLong() } }).toInt() }

    /** [viaLimited]: sin permiso de propietario. [audio]: lo que se manda, y [clip], cómo se ve en el chat. [files]: los archivos que has adjuntado. */
    fun send(text: String, viaLimited: Boolean = false, audio: JSONObject? = null, clip: Clip? = null, files: List<Picked> = emptyList(), id: String = UUID.randomUUID().toString(), done: () -> Unit = {}) {
        messages.removeAll { it.local }
        val (heard, seen) = files.partition { it.kind == "audio" }
        val m = Msg(true, text, seenAt = System.currentTimeMillis(), clips = listOfNotNull(clip) + heard.mapIndexed { i, _ -> Clip(Clip.sent(id, i), 0) }, kept = Attached.together(id, seen.mapIndexed { i, f -> Attached(Attached.sent(id, i), f.name, f.kind, f.mime, f.bytes.size.toLong(), whole = true) }), id = id); messages += m
        if (seen.isNotEmpty()) { just.clear(); seen.forEachIndexed { i, f -> just[Attached.sent(id, i)] = f.bytes } }
        if (run == null) mood = Mood.THINK
        val o = Out(id, text, viaLimited, audio, files, m, done); pending += o; net.tidy()
        val wait = if (audio == null && files.isEmpty()) 25_000L else 120_000L
        // Con conexión y repitiéndolo, no es que no llegue: de eso se encarga [push]. Lo que sube a trozos cuenta desde el último.
        fun late() { if (o !in pending || o.sent) return; val more = o.at + wait - timer.now; if (more > 0) return timer.after(more, ::late); if (o.gw.on && o.tries > 0) return timer.after(wait, ::late)
            gone(o); fail(tr("No se ha enviado: %s. Prueba otra vez cuando vuelva la conexión.", o.gw.reason.ifEmpty { tr("No llego a tu equipo") })) }
        timer.after(wait, ::late)
        flush(); changed()
    }
    private fun gone(o: Out) { pending -= o; o.done(); net.tidy() }
    private fun flush() = pending.filter { !it.sent && it.gw.on }.forEach(::push)
    private fun push(o: Out) {
        o.sent = true; mineRuns += o.key; while (mineRuns.size > 60) mineRuns.remove(mineRuns.first())
        // En una conversación del canal se escribe por el canal. La conexión sin huella no manda texto: solo puede pedir el resumen que ya guarda tu OpenClaw.
        // Si falla, falla: escribir entonces como la web se saltaría la lista de móviles permitidos. Las llamadas siguen por su sitio.
        val own = Channel.owns(key); val method = if (!own) "chat.send" else if (o.limited) "clawcharm.summary" else "clawcharm.send"
        val parts = own && room.parts; if (parts) o.left()?.let { return part(o, it) }
        val p = JSONObject().put("idempotencyKey", o.key).apply { if (own) put("agentId", agentInKey) else put("sessionKey", key); if (!own || !o.limited) put("message", o.text) }
        val with = listOfNotNull(o.audio) + o.files.mapIndexed { i, f -> JSONObject().put("type", f.kind).put("mimeType", f.mime).put("fileName", f.name).apply { if (parts) put("upload", upload(o, i)) else put("content", Base64.getEncoder().encodeToString(f.bytes)) } }
        if (with.isNotEmpty()) p.put("attachments", JSONArray(with))
        o.gw.request(method, p, if (with.isEmpty()) 60_000 else 240_000) { r, e ->
            if (o !in pending || again(o, e, own)) return@request
            // Tu OpenClaw se ha reiniciado entre medias y ya no los tiene.
            if (parts && e?.message == "unknown upload" && ++o.tries < 3) { o.got.fill(0); return@request push(o) }
            gone(o)
            if (e == null) started(r!!.optString("runId"))
            // Primero se cambia de conversación: si no, el aviso se borraría con ella. Lo que escribiste se queda a la vista, para que puedas copiarlo.
            else if (own && Channel.unknown(e)) channel.lost(o.gw, !o.limited) { if (!o.limited && o.text.isNotBlank()) messages += Msg(true, o.text, local = true)
                fail(tr("Tu OpenClaw ya no tiene el canal de Clawcharm, así que esto no se ha enviado. Si lo escribes otra vez, irá como si fuera la web.")) }
            else if (own && e.code == "FORBIDDEN") { fail(tr("Tu OpenClaw no acepta mensajes de este móvil por el canal de Clawcharm. Actívalo otra vez en Ajustes.")); channel.linked(o.gw, !o.limited) }
            else fail(e.message ?: tr("No se ha podido enviar."))
            changed()
        }
    }
    private fun upload(o: Out, i: Int) = "${o.key}-$i"
    /** Sube un trozo del archivo [i] y sigue. Tu OpenClaw contesta cuánto tiene: tras un corte se continúa desde ahí. */
    private fun part(o: Out, i: Int) {
        val b = o.files[i].bytes; val from = o.got[i]; val to = minOf(from + PART, b.size)
        o.gw.request("clawcharm.upload", JSONObject().put("id", upload(o, i)).put("size", b.size).put("offset", from).put("data", Base64.getEncoder().encodeToString(b.copyOfRange(from, to))), 60_000) { r, e ->
            if (o !in pending || again(o, e, true)) return@request
            val now = r?.optInt("got") ?: -1
            if (now < 0 || now <= from && ++o.tries > 6) { gone(o); fail(tr("No se ha enviado: %s. Prueba otra vez cuando vuelva la conexión.", e?.message ?: tr("Respuesta no válida"))); return@request }
            if (now > from) { o.tries = 0; o.at = timer.now; lastEventAt = timer.now }
            o.got[i] = now.coerceAtMost(b.size); push(o); changed()
        }
    }
    /** Lo repite dentro de un momento, si es de lo que se arregla solo. La misma clave evita que el mensaje llegue dos veces. */
    private fun again(o: Out, e: GwError?, own: Boolean): Boolean {
        if (e == null || !passing(e, own) || ++o.tries >= if (slow(e, own)) 12 else 6) return false
        o.sent = false; timer.after(if (slow(e, own)) 4000 else (e.retryAfter ?: 1500).coerceAtLeast(500)) { if (o in pending && !o.sent && o.gw.on) push(o) }; return true
    }
    /** Es cosa de un momento: se cortó, OpenClaw está arrancando o, por el canal, tarda. Repetirlo con la misma clave no lo manda dos veces. */
    private fun passing(e: GwError, own: Boolean) = e.code == "CLOSED" || e.code == "UNAVAILABLE" && e.retryAfter != null || own && (e.code == "TIMEOUT" || Channel.unknown(e))
    /** Los complementos tardan en estar listos cuando OpenClaw arranca: se insiste durante más rato y más despacio. */
    private fun slow(e: GwError, own: Boolean) = own && (Channel.unknown(e) || Channel.starting(e))
    /** Para la respuesta en curso. */
    fun abort() {
        // Lo que todavía estaba subiendo no ha llegado a tu agente: se quita del todo.
        val up = pending.filter { it.files.isNotEmpty() && (!it.sent || room.parts && it.left() != null) }; messages -= up.map { it.msg }.toSet()
        val waiting = pending.filter { !it.sent || it in up }; pending -= waiting.toSet(); waiting.forEach { it.done() }; net.tidy()
        val p = JSONObject().put("sessionKey", key); run?.let { p.put("runId", it) }
        net.best.request("chat.abort", p); finish(null); changed()
    }

    // ---- Audios ----
    /** Manda un audio tal cual: lo escucha tu agente, no lo pasa antes a texto la app. Devuelve su nombre en el chat. */
    fun sendNote(ogg: ByteArray, ms: Long): String {
        val id = UUID.randomUUID().toString(); val c = Clip(Clip.sent(id), ms)
        send("", id = id, clip = c, audio = JSONObject().put("type", "audio").put("mimeType", "audio/ogg").put("fileName", "nota.ogg")
            .put("durationMs", ms).put("sizeBytes", ogg.size).put("content", Base64.getEncoder().encodeToString(ogg)))
        return c.id
    }
    /** Trae uno de los tuyos. Recién mandado, todavía no se sabe dónde lo ha guardado tu OpenClaw: se mira en el historial. */
    private fun fetchSent(id: String, place: String, done: (ByteArray?, String?) -> Unit) {
        just[id]?.let { return done(it, null) }
        val g = net.best; val k = key
        fun get(at: String) = g.download("/__openclaw__/assistant-media?source=" + URLEncoder.encode(at, "UTF-8") + "&sessionKey=" + URLEncoder.encode(k, "UTF-8"), signed = true, cb = done)
        if (place.isNotEmpty()) return get(place)
        g.request("chat.history", JSONObject().put("sessionKey", k).put("limit", 40)) { r, e ->
            val l = History.read(r?.optJSONArray("messages")).messages
            val at = l.flatMap { it.clips }.firstOrNull { it.id == id }?.at ?: l.flatMap { m -> m.kept.flatMap { it.files } }.firstOrNull { it.id == id }?.at
            if (at != null) get(at) else done(null, e?.message ?: tr("Tu OpenClaw no encuentra ese archivo."))
        }
    }
    /** Trae un audio. Para los de tu agente se pide cada vez un pase nuevo, que caduca a los pocos minutos. Devuelve el audio o por qué no se puede. */
    fun fetch(c: Clip, done: (ByteArray?, String?) -> Unit) {
        if (c.mine) return fetchSent(c.id, c.at, done)
        if (c.file.isNotEmpty()) return fetchFile(c.file, done = done)
        val g = net.best
        g.request("artifacts.download", JSONObject().put("sessionKey", key).put("artifactId", c.id)) { r, e ->
            val url = r?.optString("url").orEmpty(); val data = r?.optString("data").orEmpty()
            when {
                e != null -> done(null, e.message)
                url.isNotEmpty() -> g.download(url, cb = done)
                data.isNotEmpty() -> runCatching { Base64.getMimeDecoder().decode(data) }.getOrNull().let { done(it, if (it == null) tr("Respuesta no válida") else null) }
                else -> done(null, tr("Tu OpenClaw no encuentra ese audio."))
            }
        }
    }

    /** Trae un archivo: uno de tu agente o uno que mandaste tú. */
    fun fetchFile(f: Attached, done: (ByteArray?, String?) -> Unit) = if (f.mine) fetchSent(f.id, f.at, done) else fetchFile(f.id, done = done)
    /** Trae a trozos un archivo que guarda el canal, para no atascar la conexión con uno grande. [step]: por qué tanto por ciento va. */
    fun fetchFile(id: String, step: (Int) -> Unit = {}, done: (ByteArray?, String?) -> Unit) {
        val out = java.io.ByteArrayOutputStream()
        fun next() {
            net.best.request("clawcharm.file", JSONObject().put("id", id).put("offset", out.size())) { r, e ->
                val part = r?.let { runCatching { Base64.getDecoder().decode(it.optString("data")) }.getOrNull() }; val size = r?.optInt("size") ?: 0
                if (part != null) out.write(part, 0, part.size)
                when { part == null -> done(null, e?.message ?: tr("Respuesta no válida")); out.size() >= size -> done(out.toByteArray(), null); part.isEmpty() -> done(null, tr("Respuesta no válida")); else -> { step((out.size() * 100L / size).toInt()); next() } }
            }
        }
        next()
    }

    // ---- Resumen ----
    /** Resúmenes pedidos desde el widget que aún no han salido. */
    var summaries = 0; private set
    fun summary(done: () -> Unit) { summaries++; net.tidy(); send(if (Channel.owns(key)) channel.kept.ifEmpty { chat.quick() } else chat.quick(), viaLimited = true) { summaries--; net.tidy(); done() } }

    private companion object {
        val AGENT = Regex("^agent:([^:]+):(.+)$")
        /** Cuántos mensajes se piden. */
        const val LAST = 40
        /** Con menos que estos, el chat parece vacío. */
        const val FEW = 16
        /** Los que se guardan con el chat cerrado. */
        const val ENOUGH = 80
        /** Lo que se espera un audio antes de enseñar lo que dice. */
        const val VOICE = 20_000L
        /** Lo que sube de una vez. Con trozos pequeños, lo demás que viaja por la misma conexión no espera. */
        const val PART = 384 * 1024
        val KEPT = listOf("model", "modelProvider", "modelOverrideSource", "thinkingOptions", "thinkingDefault", "thinkingLevel")
    }
}
