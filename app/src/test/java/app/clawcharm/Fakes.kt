package app.clawcharm

import app.clawcharm.pets.domain.Pet
import app.clawcharm.pets.domain.PetRoster
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.pets.ports.PetShelf
import app.clawcharm.shared.storage.Store
import app.clawcharm.shared.time.Timer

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
