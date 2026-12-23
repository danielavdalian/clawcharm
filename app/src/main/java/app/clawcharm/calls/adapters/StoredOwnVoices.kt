package app.clawcharm.calls.adapters

import app.clawcharm.calls.domain.OwnVoice
import app.clawcharm.calls.ports.OwnVoices
import app.clawcharm.shared.design.text
import app.clawcharm.shared.storage.Store
import org.json.JSONObject

class StoredOwnVoices(private val s: Store) : OwnVoices {
    // «own» y «ownfor» son de cuando solo se guardaba la de un agente.
    override fun known(agent: String) = "own_$agent" in s || "ownfor" in s && s.text("ownfor") == agent
    override fun of(agent: String): OwnVoice? = (if ("own_$agent" in s) s.text("own_$agent") else if ("ownfor" in s && s.text("ownfor") == agent) s.text("own") else "")
        .takeIf { it.isNotEmpty() }?.let { t -> runCatching {
            val o = JSONObject(t); val shape = o.getJSONObject("shape")
            OwnVoice(o.getString("agent"), o.getString("service"), o.getString("id"), shape.keys().asSequence().associateWith { shape.get(it) }, o.getString("from"))
        }.getOrNull() }
    override fun save(agent: String, voice: OwnVoice?) = s.put("own_$agent" to voice?.let {
        JSONObject().put("agent", it.agent).put("service", it.service).put("id", it.id).put("shape", JSONObject(it.shape)).put("from", it.from).toString() }.orEmpty())
}
