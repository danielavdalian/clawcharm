package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.ports.ModelRunner
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.time.Timer
import java.util.UUID
import org.json.JSONObject

class OpenClawRunner(private val timer: Timer, private val again: (then: () -> Unit) -> Unit) : ModelRunner {
    private val gw get() = OpenClaw.owner
    override val connected get() = gw.on
    override val why get() = gw.reason
    override fun reload(then: () -> Unit) = again(then)
    override fun character(agent: String, done: (String) -> Unit) =
        gw.request("agents.files.get", JSONObject().put("agentId", agent).put("name", "SOUL.md")) { r, _ -> done(r?.optJSONObject("file")?.optString("content").orEmpty()) }

    /** Lo mínimo que acepta pensar cada modelo, según se va viendo. */
    private val effort = HashMap<String, Int>()
    override fun run(agent: String, model: String, text: String, wait: Long, done: (String?, String, Long) -> Unit) {
        val at = timer.now; val level = effort[model] ?: 0
        val p = JSONObject().put("agentId", agent).put("sessionKey", "agent:$agent:explicit:model-run-${UUID.randomUUID()}").put("message", text)
            .put("provider", model.substringBefore('/')).put("model", model.substringAfter('/')).put("modelRun", true).put("promptMode", "none")
            .put("cleanupBundleMcpOnRunEnd", true).put("idempotencyKey", UUID.randomUUID().toString())
        LEVELS[level]?.let { p.put("thinking", it) }
        gw.request("agent", p, wait) { r, e ->
            val s = r?.optJSONObject("result")?.optJSONArray("payloads").objects().filter { !it.optBoolean("isError") }.joinToString(" ") { it.optString("text") }.trim()
            val why = e?.message ?: r?.optString("summary").orEmpty().ifEmpty { tr("respuesta vacía") }; val ms = timer.now - at
            when {
                s.isNotEmpty() -> done(s, "", ms)
                // Hay modelos que no admiten ir sin pensar: se prueba con lo mínimo que acepten.
                THINKS.containsMatchIn(why) && level < LEVELS.size - 1 && ms < 5000 -> { effort[model] = level + 1; run(agent, model, text, wait, done) }
                else -> done(null, why, ms)
            }
        }
    }
    private companion object {
        val LEVELS = listOf("off", "minimal", "low", null)
        val THINKS = Regex("think|reasoning|effort", RegexOption.IGNORE_CASE)
    }
}
