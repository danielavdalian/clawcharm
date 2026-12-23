package app.clawcharm.agents.adapters

import app.clawcharm.agents.domain.Agent
import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.AgentNotes
import app.clawcharm.agents.domain.Consults
import app.clawcharm.agents.domain.ModelInfo
import app.clawcharm.agents.domain.Models
import app.clawcharm.agents.ports.AgentFile
import app.clawcharm.agents.ports.AgentHost
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.Reply
import app.clawcharm.shared.openclaw.agentEntry
import app.clawcharm.shared.openclaw.config
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.openclaw.strings
import org.json.JSONArray
import org.json.JSONObject

/** Los agentes y los modelos de tu OpenClaw. Lo que cambia algo va siempre por la conexión de propietario. */
class OpenClawAgents(
    private val book: AgentBook, private val models: Models, private val notes: AgentNotes,
    /** El agente con el que se habla, o vacío si es el principal. */
    private val now: () -> String,
    private val inCall: () -> Boolean,
    /** El que habías elegido ya no existe: hay que ponerse con otro. */
    private val lost: () -> Unit,
    private val changed: () -> Unit,
) : AgentHost {
    private val gw get() = OpenClaw.owner

    // ---- Leer ----
    /** Mira qué agentes y qué modelos hay. */
    fun load(g: Gw = OpenClaw.best, then: () -> Unit = {}) = g.request("agents.list") { r, _ ->
        val l = r?.optJSONArray("agents").objects().filter { it.optString("kind") != "system" && it.optString("id").isNotEmpty() }.map { a ->
            val id = a.optString("id"); val n = a.optJSONObject("identity")?.optString("name").orEmpty().ifEmpty { a.optString("name") }.ifEmpty { id }
            Agent(id, if (n == "main") "" else n.take(30).replaceFirstChar(Char::uppercase), a.optJSONObject("model")?.optString("primary") ?: a.optString("model")) }
        if (!book.arrived(l, r?.optString("defaultId").orEmpty(), now()) && !inCall()) return@request lost()
        book.settle()
        g.request("models.list") { m, _ ->
            if (m?.optJSONArray("models") != null) models.arrived(m.optJSONArray("models").objects().map { ModelInfo(it.optString("provider"), it.optString("id"), it.optBoolean("available", true)) }, book.provider)
            changed(); then()
        }
    }
    override fun ids(done: (List<String>?) -> Unit) = gw.request("agents.list") { r, _ -> done(r?.optJSONArray("agents")?.objects()?.map { it.optString("id") }) }

    /** Apunta a quién puede consultar cada agente, según la configuración. */
    fun readAsks(cfg: JSONObject, ids: List<String>) = ids.forEach { notes.setAsks(it, asksIn(cfg, it)) }
    /** El ajuste general de tu OpenClaw no deja que este agente escriba a otros, se ponga lo que se ponga en él. */
    private fun shut(cfg: JSONObject, id: String): Boolean {
        val g = cfg.optJSONObject("tools")?.optJSONObject("agentToAgent") ?: return false
        if (g.has("enabled") && !g.optBoolean("enabled", true)) return true
        val l = g.optJSONArray("allow").strings(); return l.isNotEmpty() && id !in l && l.none { '*' in it }
    }
    /** Sin nada puesto, OpenClaw deja escribir a todos. */
    private fun asksIn(cfg: JSONObject, id: String): String {
        if (shut(cfg, id)) return Consults.NOBODY
        val send = cfg.agentEntry(id)?.optJSONObject("tools")?.optJSONObject("agentToAgent")?.optJSONArray("send")
        if (send == null) { val v = cfg.optJSONObject("tools")?.optJSONObject("sessions")?.optString("visibility").orEmpty(); return if (v.isEmpty() || v == "all") Consults.ALL else Consults.NOBODY }
        val l = send.strings(); return if (l.isEmpty()) Consults.NOBODY else if (Consults.ALL in l) Consults.ALL else l.joinToString(",")
    }

    // ---- Cambiar ----
    /** Puede tardar: OpenClaw prepara su carpeta y su memoria. */
    override fun create(id: String, name: String, model: String, done: (String?, String) -> Unit) {
        val p = JSONObject().put("name", name).put("agentId", id); if (model.isNotEmpty()) p.put("model", model)
        gw.request("agents.create", p, 120_000) { r, e -> val got = r?.optString("agentId").orEmpty(); if (got.isEmpty()) done(null, e?.message ?: tr("respuesta vacía")) else done(got, "") }
    }
    override fun rename(id: String, name: String, done: (String?) -> Unit) = gw.request("agents.update", JSONObject().put("agentId", id).put("name", name), 120_000, answer(done))
    override fun delete(id: String, done: (String?) -> Unit) = gw.request("agents.delete", JSONObject().put("agentId", id).put("deleteFiles", true), 180_000, answer(done))
    private fun answer(done: (String?) -> Unit): Reply = { r, e -> done(if (r != null) null else e?.message.orEmpty()) }

    override fun read(id: String, file: String, done: (AgentFile?, String) -> Unit) = gw.request("agents.files.get", JSONObject().put("agentId", id).put("name", file)) { r, e ->
        val f = r?.optJSONObject("file"); done(if (r == null) null else AgentFile(f?.optString("content").orEmpty(), f?.optString("hash").orEmpty()), e?.message.orEmpty()) }
    override fun write(id: String, file: String, text: String, seen: AgentFile?, done: (String?) -> Unit) {
        val p = JSONObject().put("agentId", id).put("name", file).put("content", text); if (!seen?.hash.isNullOrEmpty()) p.put("expectedHash", seen!!.hash)
        gw.request("agents.files.set", p, cb = answer(done))
    }

    override fun allow(id: String, others: List<String>, done: (String?, Boolean) -> Unit) = gw.request("config.get") { r, e ->
        val cfg = r?.config() ?: return@request done(e?.message.orEmpty(), false)
        val l = JSONArray(others); val set = JSONObject().put("subagents", JSONObject().put("allowAgents", l)).put("tools", JSONObject().put("agentToAgent", JSONObject().put("send", l)))
        val keyed = cfg.optJSONObject("agents")?.optJSONObject("entries") != null
        val agents = if (keyed) JSONObject().put("entries", JSONObject().put(id, set)) else JSONObject().put("list", JSONArray().put(set.put("id", id)))
        val at = if (keyed) "agents.entries.$id" else "agents.list[]"
        // Acortar una lista hay que decirlo a propósito: si no, OpenClaw no lo acepta.
        val p = JSONObject().put("raw", JSONObject().put("agents", agents).toString()).put("baseHash", r.optString("hash")).put("replacePaths", JSONArray(listOf("$at.subagents.allowAgents", "$at.tools.agentToAgent.send")))
        gw.request("config.patch", p, 120_000) { ok, x -> done(if (ok != null) null else x?.message.orEmpty(), shut(cfg, id)) }
    }
}
