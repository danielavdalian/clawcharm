package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.domain.CallHint
import app.clawcharm.calls.ports.AgentLine
import app.clawcharm.chat.AgentWatcher
import app.clawcharm.chat.Conversation
import app.clawcharm.chat.History
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.Wires
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.time.Timer
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import org.json.JSONObject

/**
 * La llamada va en una rama del chat: tu agente sabe todo lo que habéis hablado, pero lo que se dice en ella no entra allí. Al colgar, el chat recibe un resumen.
 * Si tu OpenClaw no puede abrirla, se habla en la misma conversación que el chat, con [same].
 */
class CallBranch(
    private val net: Wires, private val chat: Conversation, private val same: AgentLine, private val pets: PetSettings, private val timer: Timer,
    /** Mantiene abierta la conexión de propietario hasta que se llama a lo que devuelve. */
    private val hold: () -> (() -> Unit),
    private val changed: () -> Unit,
) : AgentLine {
    lateinit var watcher: AgentWatcher
    private val owner get() = net.owner

    // ---- Abrirla ----
    private enum class Step { NEW, OPENING, DONE }
    private var step = Step.NEW
    /** La conversación de esta llamada, o null si no tiene una propia. */
    private var key: String? = null
    /** Cambia con cada intento de abrirla y con cada llamada: lo que se pidió para otra ya no vale. */
    private var attempt = 0
    private val waiting = ArrayList<() -> Unit>()
    /** Los resúmenes de otras llamadas que tu agente aún no ha leído: van con tu primera frase. */
    private var notes = ""
    /** Se habla en el chat, así que a la llamada le interesa lo que pase en él. */
    val shared get() = step == Step.DONE && key == null

    /** La llamada de tu agente que has contestado: con su nombre se recupera lo que apuntó para ella. Vacío si llamas tú. */
    private var answers = ""

    /** Empieza una llamada. */
    fun begin(answers: String = "") { attempt++; step = Step.NEW; key = null; spoken = false; notes = ""; this.answers = answers; clear() }
    private fun clear() { waiting.clear(); pending.clear(); mine.clear(); seen.clear(); texts.clear(); written.clear(); own = null; mood = Mood.IDLE }

    override fun ready(then: () -> Unit) { var left = 2; fun one() { if (--left == 0) then() }; same.ready(::one); open(::one) }
    private fun open(then: () -> Unit) {
        if (step == Step.DONE) { listen(); recover(); flush(); return then() }
        waiting += then; if (step == Step.OPENING) return
        step = Step.OPENING; val n = ++attempt
        fun over(k: String?) {
            if (n != attempt || step != Step.OPENING) { k?.let(::drop); return }
            key = k; step = Step.DONE; listen(); val l = waiting.toList(); waiting.clear(); l.forEach { it() }
        }
        if (!Channel.owns(chat.key) || !owner.has(PREPARE)) return over(null)
        timer.after(OPENING) { over(null) }
        val k = Channel.call(chat.agentInKey, UUID.randomUUID().toString())
        // Se corta a medias: al volver la conexión se pide otra.
        fun failed(e: GwError?) { if (e?.code == "CLOSED" && n == attempt && step == Step.OPENING) { step = Step.NEW; waiting.clear() } else over(null) }
        // El nombre no se puede repetir: por eso lleva los segundos.
        owner.request("sessions.create", JSONObject().put("key", k).put("agentId", chat.agentInKey).put("parentSessionKey", chat.key).put("fork", true).put("forkFrom", "last-completed")
            .put("label", tr("Llamada %s", DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date())))) { r, e ->
            if (r == null) return@request failed(e)
            owner.request(PREPARE, JSONObject().put("sessionKey", k).apply { if (answers.isNotEmpty()) put("answers", answers) }) { x, f -> if (x == null) { drop(k); failed(f) } else { if (n == attempt) notes = x.optString("notes"); over(k) } }
        }
    }
    /** Una rama en la que no se ha dicho nada. */
    private fun drop(k: String) = owner.request("sessions.delete", JSONObject().put("key", k))
    private fun listen() { key?.let { owner.request("sessions.messages.subscribe", JSONObject().put("key", it)) } }

    // ---- Lo que hace tu agente ----
    private var mood = Mood.IDLE
    private var own: String? = null
    override val run get() = if (key != null) own else same.run
    private val mine = LinkedHashSet<String>()
    private val seen = HashMap<String, Int>(); private val texts = HashMap<String, String>()
    /** Lo que ha dejado escrito cada respuesta. La de un mensaje que esperaba en cola acaba sin texto: el final se saca de aquí. */
    private val written = HashMap<String, String>()
    override val connected get() = same.connected
    override val why get() = same.why
    override val busy get() = if (key != null) own != null || mood != Mood.IDLE || pending.isNotEmpty() else same.busy
    override val ours get() = if (key != null) busy && (own?.let { it in mine } ?: pending.isNotEmpty()) else same.ours
    override val working get() = if (key != null) mood == Mood.WORK else same.working
    override val answering get() = if (key != null) mood == Mood.TALK else same.answering
    override fun isMine(run: String) = if (key != null) run in mine else same.isMine(run)

    /** Algo que llega de OpenClaw. Devuelve si es de una llamada, de esta o de otra que ya colgaste: eso no es cosa del chat. */
    fun event(name: String, p: JSONObject): Boolean {
        val from = p.optString("sessionKey"); if (!Channel.isCall(from)) return false
        if (from != key) return true
        val run = p.optString("runId"); val seq = p.optInt("seq", -1); val k = "$name$run"
        when (name) {
            "session.message" -> p.optJSONObject("message")?.takeIf { it.optString("role") == "assistant" }?.let { written[run] = History.answer(it, emptyList()) }
            "chat", "agent" -> { if (seq >= 0) { if (seq <= (seen[k] ?: -1)) return true; seen[k] = seq }; if (name == "chat") answers(run, p) else works(run, p) }
        }
        return true
    }
    private fun answers(run: String, p: JSONObject) {
        when (p.optString("state")) {
            "status" -> { own = run; if (mood != Mood.WORK && mood != Mood.TALK) mood = Mood.THINK; watcher.mood(mood) }
            "delta" -> {
                own = run; val whole = p.optJSONObject("message")?.let(History::textOf)
                val t = if (!whole.isNullOrEmpty()) whole else if (p.optBoolean("replace")) p.optString("deltaText") else texts[run].orEmpty() + p.optString("deltaText")
                texts[run] = t; mood = Mood.TALK; watcher.heard(run, History.voice(t, true), false)
            }
            "final" -> {
                over(run, History.voice(History.said(p.optJSONObject("message"), emptyList())).ifEmpty { ending(History.voice(History.clean(texts[run].orEmpty())), written[run].orEmpty()) })
            }
            "aborted" -> over(run, "")
            "error" -> { over(run, null); watcher.failed(p.optString("errorMessage").ifEmpty { tr("Tu agente no ha podido responder.") }, run in mine) }
        }
        changed()
    }
    private fun works(run: String, p: JSONObject) {
        val phase = p.optJSONObject("data")?.optString("phase")
        // Los turnos internos sin respuesta acaban sin mensaje final: que no se quede pensando para siempre.
        if (p.optString("stream") == "lifecycle" && phase in listOf("end", "error")) timer.after(3000) { if (own == run) { over(run, ""); changed() } }
        if (p.optString("stream") != "tool" || run != own) return
        mood = if (phase in listOf("result", "end")) Mood.THINK else Mood.WORK; watcher.mood(mood); changed()
    }
    /** [soFar]: lo que ha ido llegando, a lo que le pueden faltar las últimas palabras. [last]: su último párrafo, entero. */
    private fun ending(soFar: String, last: String): String {
        val n = (minOf(soFar.length, last.length) downTo 0).first { soFar.endsWith(last.take(it)) }
        return if (n == 0 && soFar.isNotEmpty()) soFar else soFar.dropLast(n) + last
    }
    /** Ha acabado esa respuesta. [text]: entera, o null si no hay nada que contar. */
    private fun over(run: String, text: String?) {
        // Un mensaje que se suma a lo que estaba en marcha también acaba, sin decir nada: lo demás sigue.
        val aside = own != null && own != run; if (!aside) { own = null; mood = Mood.IDLE }
        texts.remove(run); written.remove(run); if (text != null && !(aside && text.isEmpty())) watcher.heard(run, text, true)
    }
    /** Vuelve la conexión: si la respuesta acabó mientras no estaba, se lee de donde haya quedado. */
    private fun recover() {
        val k = key ?: return; val r = own ?: return
        owner.request("chat.history", JSONObject().put("sessionKey", k).put("limit", 4)) { h, _ ->
            if (h == null || k != key || r != own || h.optJSONObject("sessionInfo")?.optBoolean("hasActiveRun") == true) return@request
            over(r, h.optJSONArray("messages").objects().lastOrNull()?.takeIf { it.optString("role") == "assistant" }?.let { History.answer(it, emptyList()) }.orEmpty()); changed()
        }
    }

    // ---- Lo que dices ----
    private class Out(val said: String, val text: String, val mode: String?) { val id = UUID.randomUUID().toString(); var tries = 0; var sent = false }
    private val pending = ArrayList<Out>()
    private var spoken = false
    override fun say(text: String, hint: String, mode: String?) {
        if (key == null) return same.say(text, hint, mode)
        spoken = true; val o = Out(text, notes + hint + text, mode); notes = ""; pending += o; if (own == null) mood = Mood.THINK
        timer.after(25_000) { if (o in pending && !o.sent) { pending -= o; failed(tr("No se ha enviado: %s. Prueba otra vez cuando vuelva la conexión.", owner.reason.ifEmpty { tr("No llego a tu equipo") })) } }
        flush(); changed()
    }
    private fun flush() { if (owner.on) pending.filter { !it.sent }.forEach(::push) }
    private fun push(o: Out) {
        val k = key ?: return; o.sent = true; mine += o.id
        val p = JSONObject().put("sessionKey", k).put("idempotencyKey", o.id).put("message", o.text).put("useTalkSettings", true)
        pets.think().takeIf { it in chat.levels }?.let { p.put("thinking", it) }; if (o.mode != null) p.put("queueMode", o.mode)
        owner.request("chat.send", p, 60_000) { r, e ->
            if (o !in pending) return@request
            // Se repite con la misma clave: a tu agente le llega una vez.
            if (e != null && (e.code == "CLOSED" || e.code == "UNAVAILABLE" && e.retryAfter != null) && ++o.tries < 6) { o.sent = false; return@request timer.after((e.retryAfter ?: 1500).coerceAtLeast(500), ::flush) }
            pending -= o; if (e != null) return@request failed(e.message ?: tr("No se ha podido enviar."))
            val id = r!!.optString("runId"); mine += id; if (own == null && (seen["chat$id"] ?: -1) < 0) { own = id; mood = Mood.THINK }; changed()
        }
    }
    private fun failed(why: String) { if (own == null) mood = Mood.IDLE; watcher.failed(why, true); changed() }
    override fun abort() {
        val k = key ?: return same.abort()
        pending.clear(); owner.request("chat.abort", JSONObject().put("sessionKey", k).apply { own?.let { put("runId", it) } }); own = null; mood = Mood.IDLE; changed()
    }

    // ---- Al colgar ----
    private class Hung(val key: String, val head: String, val ask: String, val free: () -> Unit) { val id = UUID.randomUUID().toString(); var tries = 0 }
    private val hung = ArrayList<Hung>()
    /**
     * Has colgado. Tu agente deja en el chat un resumen de la llamada; lo pide el complemento, así que sale aunque cierres la app.
     * [time]: lo que ha durado. [untold]: lo hablado con la voz rápida, que él no ha oído. Si no se ha hablado nada, no queda rastro.
     */
    fun hang(time: String, untold: String) {
        val k = key; val late = pending.filter { !it.sent }.joinToString(" ") { it.said }; val any = spoken || untold.isNotEmpty(); begin(); if (k == null) return
        if (!any) { drop(k); return }
        val h = Hung(k, tr("Llamada de %s", time.removePrefix("0")), CallHint.summary(untold.takeLast(5000), late.take(1000)), hold()); hung += h; tell(h)
        // La llave de propietario no se queda abierta esperando: si para entonces no ha vuelto la conexión, sale la próxima vez que abras el chat o llames.
        timer.after(HOLD) { h.free() }
    }
    private fun tell(h: Hung) {
        if (h !in hung || !owner.on) return
        owner.request("clawcharm.hang", JSONObject().put("sessionKey", h.key).put("idempotencyKey", h.id).put("head", h.head).put("ask", h.ask), 60_000) { r, e ->
            if (r != null || e?.code == "INVALID_REQUEST" || e?.code == "FORBIDDEN" || ++h.tries > 8) { hung -= h; h.free() }
            else if (e?.code != "CLOSED") timer.after(3000) { tell(h) }
        }
    }
    /** Ha vuelto la conexión de propietario. */
    fun linked() = hung.toList().forEach(::tell)

    private companion object { const val PREPARE = "clawcharm.call"; const val OPENING = 12_000L; const val HOLD = 120_000L }
}
