package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.domain.CallHint
import app.clawcharm.chat.CallCard
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.Wire
import app.clawcharm.shared.time.Timer
import java.util.UUID
import org.json.JSONObject

/** Al colgar, enseña la ficha ya. Solo su trabajo de resumen sigue, no la llamada. */
internal class CallRecaps(
    private val wire: Wire, private val timer: Timer,
    private val hold: () -> (() -> Unit),
    private val show: (CallCard) -> Unit,
    private val complete: (agent: String, prompt: String, done: (String?) -> Unit) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Work(val card: CallCard, val agent: String, val prompt: String, val free: () -> Unit) {
        var running = false
    }
    private val jobs = LinkedHashMap<String, Work>()

    fun hang(key: String, agent: String, time: String, transcript: String) {
        if (transcript.isBlank()) return
        val card = CallCard(key, UUID.randomUUID().toString(), clock(), time.removePrefix("0").ifEmpty { time }, CallCard.State.PENDING)
        val work = Work(card, agent, CallHint.summary(transcript), hold()); jobs[card.id] = work
        show(card)
        timer.after(135_000) { finish(work, null) }
        send(work)
    }
    fun linked() = jobs.values.toList().forEach(::send)
    fun clear() { val all = jobs.values.toList(); jobs.clear(); all.forEach { it.free() } }
    private fun release(w: Work): Boolean {
        if (jobs.remove(w.card.id) == null) return false
        w.free(); return true
    }
    private fun finish(w: Work, result: String?) {
        if (!release(w)) return
        val text = result?.trim()?.take(4000).orEmpty()
        show(w.card.copy(state = if (text.isEmpty()) CallCard.State.FAILED else CallCard.State.READY, summary = text))
    }
    private fun send(w: Work) {
        if (w.running || w.card.id !in jobs || !wire.on) return
        w.running = true
        val p = w.card
        if (!Channel.owns(p.key) || !wire.has(SUMMARIZE)) return complete(w.agent, w.prompt) { finish(w, it) }
        wire.request(SUMMARIZE, JSONObject().put("sessionKey", p.key).put("agentId", w.agent).put("id", p.id)
            .put("duration", p.duration).put("prompt", w.prompt), 10_000) { r, e ->
            if (p.id !in jobs) return@request
            when {
                r != null -> release(w)
                e?.code == "CLOSED" -> w.running = false
                e?.code in setOf("TIMEOUT", "UNAVAILABLE") -> { w.running = false; timer.after(3000) { send(w) } }
                else -> finish(w, null)
            }
        }
    }

    private companion object { const val SUMMARIZE = "clawcharm.callSummary" }
}
