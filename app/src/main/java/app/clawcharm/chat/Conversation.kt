package app.clawcharm.chat

import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.ports.AgentSwitch
import app.clawcharm.notices.domain.MessageNotice
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.pets.domain.To
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.time.Timer
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Un mensaje. [local]: un aviso de la app que tu OpenClaw no conoce. */
class Msg(val mine: Boolean, var text: String, val run: String? = null, val local: Boolean = false)

/** A quién le interesa lo que hace tu agente mientras contesta: a la llamada en curso. */
interface AgentWatcher {
    fun mood(m: Mood)
    fun heard(run: String, text: String, done: Boolean)
    /** [mine]: lo que ha fallado lo habías pedido desde este móvil. */
    fun failed(why: String, mine: Boolean)
}

/** La conversación con tu agente, la misma que tiene en tu OpenClaw: el chat, las llamadas y el resumen escriben en ella. */
class Conversation(
    private val pets: PetSettings, private val book: AgentBook, private val chat: ChatSettings, private val timer: Timer, private val calls: () -> Boolean,
    /** Hay que volver a preguntar qué agentes hay. */
    private val reloadAgents: (then: () -> Unit) -> Unit,
    private val changed: () -> Unit,
    /** Ha llegado un mensaje de tu agente, de esta conversación o de otra suya. [from]: el nombre completo de la conversación. [mine]: lo pediste desde este móvil. */
    private val arrived: (from: String, text: String, mine: Boolean) -> Unit = { _, _, _ -> },
) : AgentSwitch {
    lateinit var watcher: AgentWatcher
    private val owner get() = OpenClaw.owner
    private val limited get() = OpenClaw.limited

    val messages = mutableListOf<Msg>()
    var unread = false; private set
    var open = false
        set(v) { field = v; if (v) { unread = false; loadHistory() } else if (mood == Mood.ERR) mood = Mood.IDLE }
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
    val canPick get() = AGENT.matches(base)
    private fun wanted(): String { val m = AGENT.find(base) ?: return base; val a = pets.agent(); return if (a.isEmpty()) base else "agent:$a:${m.groupValues[2]}" }
    val agentId get() = pets.agent().ifEmpty { base.ifEmpty { key }.split(':').getOrNull(1).orEmpty() }.ifEmpty { book.id }
    /** El agente de esta conversación, o vacío si no lo dice. */
    val agentInKey get() = AGENT.find(key)?.groupValues?.get(1).orEmpty()
    /** Cambia de agente: para la mascota que llevas o para la general. */
    fun pick(id: String, to: To = To.HERE) { if (calls()) return; pets.setAgent(id, to); follow() }
    /** Se pone con el agente que toca ahora: su conversación, su nombre y su modelo son otros. En una llamada espera a que acabe. */
    override fun follow() {
        if (calls() || base.isEmpty()) return
        val k = wanted(); if (k == key) return changed()
        key = k; book.be(agentId); messages.clear(); pending.clear(); run = null; signed = ""; unread = false; mood = Mood.IDLE; error = ""
        session = null; loadSession(); loadHistory(); reloadAgents {}; changed()
    }
    override fun reload(then: () -> Unit) = reloadAgents(then)

    /** Hay conexión nueva. */
    fun linked(g: Gw) {
        g.hello?.optJSONObject("snapshot")?.optJSONObject("sessionDefaults")?.optString("mainSessionKey")?.takeIf { it.isNotEmpty() }?.let { base = it; key = wanted() }
        loadHistory(); flush(); loadSession(g)
    }
    fun reset() { messages.clear(); unread = false; mood = Mood.IDLE; run = null }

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
    fun loadSession(g: Gw = OpenClaw.best, then: () -> Unit = {}) {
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
    fun loadHistory() {
        val g = if (owner.on) owner else if (limited.on) limited else return
        g.request("chat.history", JSONObject().put("sessionKey", key).put("limit", 40)) { r, _ ->
            if (r == null) return@request
            val running = r.optJSONObject("sessionInfo")?.optBoolean("hasActiveRun") == true
            if (!running && run != null && timer.now - lastEventAt > 5000) { run = null; mood = Mood.IDLE }
            if (run != null || pending.isNotEmpty() || hearing.isNotEmpty()) { changed(); return@request } // no pisar lo que está llegando
            val h = History.read(r.optJSONArray("messages")); if (h.model.isNotEmpty()) signed = h.model
            val errors = messages.takeLastWhile { it.local }
            messages.clear(); messages += h.messages; messages += errors
            changed()
        }
    }
    /** Lo último que habéis hablado. */
    fun recent(n: Int) = messages.filter { !it.local && it.text.isNotBlank() }.takeLast(n)

    // ---- Lo que llega de OpenClaw ----
    private val seen = object : LinkedHashMap<String, Int>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Int>?) = size > 60 }
    private val mineRuns = LinkedHashSet<String>()
    fun isMine(run: String) = run in mineRuns
    /** Lo que está en marcha lo has pedido desde este móvil, no desde otro sitio. */
    val ours get() = busy && (run?.let { it in mineRuns } ?: pending.any { it.voice })
    private var lastEventAt = 0L

    /** [name]: «chat», lo que contesta; «agent», lo que hace. */
    fun event(name: String, p: JSONObject) {
        val from = p.optString("sessionKey"); val here = from == key
        if (!here && !(name == "chat" && MessageNotice.otherChat(from, agentId))) return
        val run = p.optString("runId"); val seq = p.optInt("seq", -1); val k = "$name$run"
        // Propietario y limitada reciben lo mismo: cada paso se aplica una sola vez.
        if (seq >= 0) { if (seq <= (seen[k] ?: -1)) return; seen[k] = seq }
        // Lo de otras conversaciones no entra en este chat: solo avisa.
        if (!here) { if (p.optString("state") == "final") History.clean(History.textOf(p.optJSONObject("message"))).takeIf { it.isNotEmpty() }?.let { arrived(from, it, false) }; return }
        lastEventAt = timer.now
        if (name == "chat") answers(run, p) else works(run, p)
    }
    private fun works(run: String, p: JSONObject) {
        val phase = p.optJSONObject("data")?.optString("phase")
        if (p.optString("stream") == "lifecycle" && phase in listOf("end", "error"))
            // Los turnos internos sin respuesta acaban sin mensaje final: que no se quede pensando para siempre.
            timer.after(3000) { if (this.run == run) { finish(run); watcher.heard(run, "", true); changed() } }
        if (p.optString("stream") != "tool" || run != this.run) return
        mood = if (phase in listOf("result", "end")) Mood.THINK else Mood.WORK
        watcher.mood(mood); changed()
    }
    private fun answers(run: String, p: JSONObject) {
        val m = messages.lastOrNull { it.run == run && !it.mine }
        when (p.optString("state")) {
            "status" -> { this.run = run; if (mood != Mood.WORK && mood != Mood.TALK) mood = Mood.THINK; watcher.mood(mood) }
            "delta" -> {
                this.run = run
                val x = m ?: Msg(false, "", run).also { messages += it }
                val whole = p.optJSONObject("message")?.let(History::textOf)
                x.text = when {
                    !whole.isNullOrEmpty() -> whole
                    p.optBoolean("replace") -> p.optString("deltaText")
                    else -> x.text + p.optString("deltaText")
                }
                mood = Mood.TALK; watcher.heard(run, x.text, false)
            }
            "final" -> {
                val text = History.clean(History.textOf(p.optJSONObject("message"))).ifEmpty { History.clean(m?.text.orEmpty()) }
                if (text.isEmpty()) { if (m != null) messages.remove(m) } else if (m != null) m.text = text else messages += Msg(false, text, run)
                finish(run)
                if (text.isNotEmpty() && !open && !calls()) unread = true
                if (text.isNotEmpty()) arrived(key, text, run in mineRuns)
                watcher.heard(run, text, true)
                // Si la conversación siguió desde otro sitio, así aparece también lo que se escribió allí.
                if (run !in mineRuns) { timer.cancel(later); timer.after(800, later) }
            }
            "aborted" -> { finish(run); messages.removeAll { it.run == run && !it.mine && it.text.isBlank() }; watcher.heard(run, "", true) }
            "error" -> fail(p.optString("errorMessage").ifEmpty { tr("Tu agente no ha podido responder.") }, run)
        }
        changed()
    }
    private fun finish(run: String?) { if (run == null || this.run == null || this.run == run) { this.run = null; mood = Mood.IDLE } }
    private fun fail(why: String, run: String? = null) {
        error = why; this.run = null; mood = Mood.ERR
        messages += Msg(false, why, run, local = true); if (!open && !calls()) unread = true
        watcher.failed(why, run == null || run in mineRuns); changed()
    }

    // ---- Lo que se envía ----
    private inner class Out(val text: String, val limited: Boolean, val voice: Boolean, val queueMode: String?, val audio: JSONObject?, val done: () -> Unit) {
        val key = UUID.randomUUID().toString(); var tries = 0; var sent = false
        val gw get() = if (limited) OpenClaw.limited else owner
    }
    private val pending = mutableListOf<Out>()
    /** Hay algo saliendo. */
    val sending get() = pending.isNotEmpty()
    val sendingAsOwner get() = hearing.isNotEmpty() || pending.any { !it.limited }

    /** [viaLimited]: sin permiso de propietario. [voice]: dicho en una llamada. [into]: el mensaje que ya está en pantalla. */
    fun send(text: String, viaLimited: Boolean = false, voice: Boolean = false, hint: String = "", queueMode: String? = null, audio: JSONObject? = null, into: Msg? = null, done: () -> Unit = {}) {
        messages.removeAll { it.local }
        if (into == null) messages += Msg(true, text)
        if (run == null) mood = Mood.THINK
        val o = Out(hint + text, viaLimited, voice, queueMode, audio, done); pending += o; OpenClaw.tidy()
        timer.after(if (audio == null) 25_000 else 120_000) { if (o in pending && !o.sent) { gone(o); fail(tr("No se ha enviado: %s. Prueba otra vez cuando vuelva la conexión.", o.gw.reason.ifEmpty { tr("No llego a tu equipo") })) } }
        flush(); changed()
    }
    private fun gone(o: Out) { pending -= o; o.done(); OpenClaw.tidy() }
    private fun flush() = pending.filter { !it.sent && it.gw.on }.forEach(::push)
    private fun push(o: Out) {
        o.sent = true; mineRuns += o.key; while (mineRuns.size > 60) mineRuns.remove(mineRuns.first())
        val p = JSONObject().put("sessionKey", key).put("message", o.text).put("idempotencyKey", o.key)
        if (o.voice) { p.put("useTalkSettings", true); pets.think().takeIf { it in levels }?.let { p.put("thinking", it) } }
        if (o.queueMode != null) p.put("queueMode", o.queueMode)
        if (o.audio != null) p.put("attachments", JSONArray().put(o.audio))
        o.gw.request("chat.send", p, if (o.audio == null) 60_000 else 240_000) { r, e ->
            if (o !in pending) return@request
            if (e != null && (e.code == "CLOSED" || e.code == "UNAVAILABLE" && e.retryAfter != null) && ++o.tries < 6) {
                // La misma clave evita que el mensaje llegue dos veces.
                o.sent = false; timer.after((e.retryAfter ?: 1500).coerceAtLeast(500)) { if (o in pending && !o.sent && o.gw.on) push(o) }; return@request
            }
            gone(o)
            if (e != null) fail(e.message ?: tr("No se ha podido enviar."))
            else r!!.optString("runId").let { mineRuns += it; if (run == null && (seen["chat$it"] ?: -1) < 0) run = it }
            changed()
        }
    }
    /** Para la respuesta en curso. */
    fun abort() {
        val waiting = pending.filter { !it.sent }; pending -= waiting.toSet(); waiting.forEach { it.done() }; OpenClaw.tidy()
        val p = JSONObject().put("sessionKey", key); run?.let { p.put("runId", it) }
        OpenClaw.best.request("chat.abort", p); finish(null); changed()
    }

    // ---- Notas de voz ----
    /** Las que se están pasando a texto: aún no se han mandado. */
    private val hearing = mutableListOf<Msg>()
    /** Enseña ya la nota, mientras se transcribe. */
    fun noteComing(ms: Long): Msg {
        messages.removeAll { it.local }
        val m = Msg(true, History.noteLabel(ms)); messages += m; hearing += m
        if (run == null) mood = Mood.THINK
        OpenClaw.tidy(); changed(); return m
    }
    /** Ya se sabe qué dice, o va el archivo para que lo transcriba tu OpenClaw. */
    fun noteReady(m: Msg, text: String, audio: JSONObject? = null) { hearing -= m; if (audio == null) m.text = text; send(text, into = m, audio = audio) }
    fun noteEmpty(m: Msg) { hearing -= m; messages -= m; OpenClaw.tidy(); fail(tr("No te he oído nada.")) }

    // ---- Resumen ----
    /** Resúmenes pedidos desde el widget que aún no han salido. */
    var summaries = 0; private set
    fun summary(done: () -> Unit) { summaries++; OpenClaw.tidy(); send(chat.quick(), viaLimited = true) { summaries--; OpenClaw.tidy(); done() } }

    private companion object {
        val AGENT = Regex("^agent:([^:]+):(.+)$")
        val KEPT = listOf("model", "modelProvider", "modelOverrideSource", "thinkingOptions", "thinkingDefault", "thinkingLevel")
    }
}
