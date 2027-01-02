package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.ports.AgentLine
import app.clawcharm.chat.AgentWatcher
import app.clawcharm.chat.Conversation
import app.clawcharm.chat.History
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.Wires
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.time.Timer
import java.util.UUID
import org.json.JSONObject

/** La voz habla con el agente en una sesión en memoria, nunca en el chat ni en una rama persistente. */
internal class CallLine(
    private val net: Wires, private val chat: Conversation, private val voices: () -> Boolean,
    private val loadVoices: (() -> Unit) -> Unit, private val pets: PetSettings, private val timer: Timer,
    private val changed: () -> Unit,
) : AgentLine {
    lateinit var watcher: AgentWatcher
    private val owner get() = net.owner

    private var active = false
    private var key: String? = null
    private var opening = false
    private var problem = ""
    private var attempt = 0
    private val closing = LinkedHashSet<String>()

    fun begin() { end(); active = true; problem = "" }
    fun end() {
        active = false; opening = false; attempt++
        key?.let(::drop); key = null
        pending.clear(); mine.clear(); seen.clear(); texts.clear(); written.clear(); own = null; mood = Mood.IDLE
    }

    override fun ready(then: () -> Unit) {
        if (!active) return
        var left = 2
        fun one() { if (--left == 0) then() }
        if (voices()) one() else loadVoices(::one)
        open(::one)
    }
    private fun open(then: () -> Unit) {
        if (key != null) { listen(); recover(); flush(); return then() }
        if (opening || problem.isNotEmpty()) return
        opening = true; val n = ++attempt
        val agent = chat.agentId
        val k = "agent:$agent:dashboard:incognito-clawcharm-${UUID.randomUUID()}"
        owner.request("sessions.create", JSONObject().put("key", k).put("agentId", agent).put("incognito", true), 12_000) { r, e ->
            val got = r?.optString("key") == k
            if (n != attempt || !active) { if (got || e?.code == "CLOSED" || e?.code == "TIMEOUT") drop(k); return@request }
            opening = false
            if (!got) {
                if (e?.code == "CLOSED" || e?.code == "TIMEOUT") drop(k)
                if (e?.code != "CLOSED") problem = tr("No he podido abrir una llamada privada.")
                return@request
            }
            key = k; listen(); then()
        }
    }
    private fun drop(k: String) {
        closing += k
        if (!owner.on) return
        owner.request("sessions.delete", JSONObject().put("key", k)) { _, e ->
            if (e?.code !in setOf("CLOSED", "TIMEOUT", "UNAVAILABLE")) closing -= k
        }
    }
    fun linked() = closing.toList().forEach(::drop)
    private fun listen() { key?.let { owner.request("sessions.messages.subscribe", JSONObject().put("key", it)) } }

    // ---- Lo que hace tu agente ----
    private var mood = Mood.IDLE
    private var own: String? = null
    override val run get() = own
    private val mine = LinkedHashSet<String>()
    private val seen = HashMap<String, Int>(); private val texts = HashMap<String, String>()
    /** Lo que ha dejado escrito cada respuesta. La de un mensaje que esperaba en cola acaba sin texto: el final se saca de aquí. */
    private val written = HashMap<String, String>()
    override val connected get() = owner.on
    override val why get() = problem.ifEmpty { owner.reason }
    override val busy get() = own != null || mood != Mood.IDLE || pending.isNotEmpty()
    override val ours get() = busy && (own?.let { it in mine } ?: pending.isNotEmpty())
    override val working get() = mood == Mood.WORK
    override val answering get() = mood == Mood.TALK
    override fun isMine(run: String) = run in mine

    /** Algo que llega de OpenClaw. Devuelve si es de una llamada, de esta o de otra que ya colgaste: eso no es cosa del chat. */
    fun event(name: String, p: JSONObject): Boolean {
        val from = p.optString("sessionKey"); if (":dashboard:incognito-clawcharm-" !in from) return false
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
    private class Out(val text: String, val mode: String?) { val id = UUID.randomUUID().toString(); var tries = 0; var sent = false }
    private val pending = ArrayList<Out>()
    override fun say(text: String, hint: String, mode: String?) {
        if (key == null) return failed(why.ifEmpty { tr("No he podido abrir una llamada privada.") })
        val o = Out(hint + text, mode); pending += o; if (own == null) mood = Mood.THINK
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
        val k = key ?: return
        pending.clear(); owner.request("chat.abort", JSONObject().put("sessionKey", k).apply { own?.let { put("runId", it) } }); own = null; mood = Mood.IDLE; changed()
    }

}
