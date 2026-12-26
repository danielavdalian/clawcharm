package app.clawcharm

import app.clawcharm.pets.domain.Pet
import app.clawcharm.pets.domain.PetRoster
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.pets.ports.PetShelf
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.Reply
import app.clawcharm.shared.openclaw.Wire
import app.clawcharm.shared.openclaw.Wires
import app.clawcharm.shared.storage.Store
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/** Un almacén en memoria. */
class MemoryStore(vararg start: Pair<String, Any?>) : Store {
    override val all = start.toMap().toMutableMap()
    override fun put(vararg values: Pair<String, Any?>) { for ((k, v) in values) if (v == null) all.remove(k) else all[k] = v }
}
/** Un reloj que solo avanza cuando se le dice. */
class FakeTimer : Timer {
    private class Job(val at: Long, val n: Int, val r: Runnable)
    private val jobs = ArrayList<Job>(); private var n = 0
    override var now = 1_000_000L; private set
    override fun after(ms: Long, r: Runnable) { jobs += Job(now + ms, n++, r) }
    override fun cancel(r: Runnable) { jobs.removeAll { it.r === r } }
    fun run(ms: Long) {
        val end = now + ms
        while (true) { val j = jobs.filter { it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.n })) ?: break; jobs -= j; now = maxOf(now, j.at); j.r.run() }
        now = end
    }
}
class Pets(vararg start: Pair<String, Any?>, ids: List<String> = listOf("p1", "p2"), agentNow: String = "main") {
    val store = MemoryStore(*start)
    private var shelf = ids.map { Pet(it, "") }
    val roster = PetRoster(store, object : PetShelf { override fun load() = shelf; override fun save(pets: List<Pet>) { shelf = pets } })
    val settings = PetSettings(store, roster, { agentNow }, { "elevenlabs" })
}
/** Una conexión de mentira: apunta lo que se le pide y contesta cuando se le dice. */
class FakeWire(override var on: Boolean = true) : Wire {
    class Ask(val method: String, val params: JSONObject, val cb: Reply)
    val asks = ArrayList<Ask>()
    /** Lo que contesta sola a cada método. */
    val answers = HashMap<String, (JSONObject) -> Any?>()
    override val reason = ""; override var main = "agent:main:main"; var methods = emptySet<String>()
    override fun has(method: String) = method in methods
    override fun request(method: String, params: JSONObject, timeout: Long, cb: Reply) {
        val a = Ask(method, params, cb); asks += a; if (!on) return cb(null, GwError("CLOSED", "sin conexión", null, null))
        answers[method]?.invoke(params)?.let { if (it is GwError) cb(null, it) else cb(it as JSONObject, null) } }
    override fun download(path: String, signed: Boolean, cb: (ByteArray?, String?) -> Unit) = cb(null, "no")
    fun all(method: String) = asks.filter { it.method == method }
    fun last(method: String) = asks.last { it.method == method }
}
class FakeWires : Wires {
    override val owner = FakeWire(); override val limited = FakeWire()
    override val best get() = if (owner.on) owner else limited
    override fun tidy() {}
}
