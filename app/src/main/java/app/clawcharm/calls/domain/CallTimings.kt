package app.clawcharm.calls.domain

import app.clawcharm.calls.ports.Journal

/** Cuánto se tarda en cada paso de la llamada. Solo números: nunca lo que se dice. */
class CallTimings(private val journal: Journal) {
    private class Turn(val end: Long, val sent: Long) { var who = ""; var text = 0L; var sound = 0L; var voice = 0L; var via = ""; var light = false }
    private val turns = ArrayList<Turn>()
    private val lines = ArrayList<String>()
    private val agents = ArrayList<Long>()
    private var askedAt = 0L

    fun turn(end: Long, sent: Long) { turns += Turn(end, sent) }
    fun answered(who: String, at: Long, light: Boolean = false) { turns.lastOrNull()?.let { if (it.text == 0L) { it.text = at; it.who = who; it.light = light } } }
    /** Le ha llegado el encargo a tu agente. */
    fun asked(at: Long) { askedAt = at }
    fun info(s: String) { lines += s; journal.log(s) }
    fun agent(who: String, at: Long) {
        if (askedAt > 0) { info("$who: primeras palabras a los ${at - askedAt} ms"); agents += at - askedAt; askedAt = 0 }
        answered(who, at)
    }
    fun voice(ms: Long, via: String) { turns.lastOrNull()?.let { if (it.voice == 0L) { it.voice = ms; it.via = via } } }
    fun sound(at: Long) {
        val t = turns.lastOrNull() ?: return
        if (t.sound > 0 || t.text == 0L) return
        t.sound = at
        info("turno: oírte ${t.sent - t.end}, pensar ${t.text - t.sent} (${t.who}), voz ${t.sound - t.text} (${t.via} ${t.voice}), total ${t.sound - t.end}")
    }
    fun save(settings: CallSettings) {
        if (lines.isEmpty()) return
        journal.save(lines)
        if (agents.isEmpty() && turns.none { it.light }) return
        fun half(l: List<Long>) = l.filter { it > 0 }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        val heard = turns.filter { it.sound > 0 && it.text > 0 }
        settings.setTook(mapOf(
            "oir" to half(turns.map { it.sent - it.end }.filter { it < 20_000 }),
            "pensar" to half(turns.filter { it.text > 0 && (it.light || it.who.startsWith(PASSED)) }.map { it.text - it.sent }),
            "agente" to half(agents),
            "voz" to half(heard.map { it.sound - it.text })))
    }
    companion object { const val PASSED = "pasa a " }
}
