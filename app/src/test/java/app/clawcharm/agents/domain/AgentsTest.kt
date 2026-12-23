package app.clawcharm.agents.domain

import app.clawcharm.Pets
import app.clawcharm.agents.ports.AgentFile
import app.clawcharm.agents.ports.AgentHost
import app.clawcharm.agents.ports.AgentSwitch
import app.clawcharm.pets.domain.To
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Un OpenClaw de mentira, con sus agentes y sus archivos. */
class FakeHost(vararg start: String) : AgentHost {
    val agents = start.toMutableList(); val files = HashMap<String, String>(); val allowed = HashMap<String, List<String>>(); val names = HashMap<String, String>()
    var refuses = ""; var blocks = false; var deletesButComplains = false
    private fun err(what: String) = if (refuses == what) "no" else null
    override fun ids(done: (List<String>?) -> Unit) = done(agents.toList())
    override fun create(id: String, name: String, model: String, done: (String?, String) -> Unit) { val e = err("create"); if (e == null) { agents += id; names[id] = name; done(id, "") } else done(null, e) }
    override fun rename(id: String, name: String, done: (String?) -> Unit) { val e = err("rename"); if (e == null) names[id] = name; done(e) }
    override fun delete(id: String, done: (String?) -> Unit) { if (deletesButComplains) { agents -= id; return done("quedan archivos") }; val e = err("delete"); if (e == null) agents -= id; done(e) }
    override fun read(id: String, file: String, done: (AgentFile?, String) -> Unit) = done(AgentFile(files["$id/$file"].orEmpty(), ""), "")
    override fun write(id: String, file: String, text: String, seen: AgentFile?, done: (String?) -> Unit) { val e = err("write"); if (e == null) files["$id/$file"] = text; done(e) }
    override fun allow(id: String, others: List<String>, done: (String?, Boolean) -> Unit) { allowed[id] = others; done(err("allow"), blocks) }
}
class Office(vararg ids: String) {
    val pets = Pets("perpet" to true, "petid" to "p1"); val notes = AgentNotes(pets.store); val book = AgentBook(pets.settings, notes); val host = FakeHost(*ids); val switched = ArrayList<String>()
    val consults = Consults(book)
    val office = AgentOffice(host, book, notes, pets.settings, consults, object : AgentSwitch { override fun follow() { switched += "follow" }; override fun reload(then: () -> Unit) { list(); then() } })
    fun list() = book.arrived(host.agents.map { Agent(it, host.names[it] ?: it.replaceFirstChar(Char::uppercase), "") }, "main", pets.settings.agent())
    init { list() }
}

class AgentOfficeTest {
    @Test fun `crear pone identificador libre, instrucciones, normas y permiso`() {
        val o = Office("main", "luna"); val steps = ArrayList<String>(); var got: Triple<String?, String?, Boolean>? = null
        o.office.create("Luna", "Eres alegre.", "", "main", { steps += it }) { a, b, c -> got = Triple(a, b, c) }
        assertEquals(Triple("luna-2", null, false), got); assertEquals(3, steps.size); assertEquals("# Luna\n\nEres alegre.\n", o.host.files["luna-2/SOUL.md"])
        assertTrue("`main`" in o.host.files["luna-2/AGENTS.md"]!!); assertEquals(listOf("main"), o.host.allowed["luna-2"]); assertEquals("main", o.notes.asks("luna-2"))
    }
    @Test fun `si falla a medias dice que está creado y qué ha fallado`() {
        val o = Office("main"); o.host.refuses = "write"; var got: Pair<String?, String?>? = null
        o.office.create("Sol", "x", "", Consults.ALL, {}) { a, b, _ -> got = a to b }; assertEquals("sol" to "no", got)
        o.host.refuses = "create"; o.office.create("Mar", "x", "", Consults.ALL, {}) { a, b, _ -> got = a to b }; assertEquals(null to "no", got)
    }
    @Test fun `avisa si un ajuste general impide consultar`() {
        val o = Office("main"); o.host.blocks = true; var blocked = false; o.office.allow("main", "sol") { _, b -> blocked = b }; assertTrue(blocked); assertEquals(Consults.NOBODY, o.notes.asks("main"))
        o.office.allow("main", Consults.NOBODY) { _, b -> blocked = b }; assertFalse(blocked)
    }
    @Test fun `cambiar el nombre llega a sus instrucciones y a las normas de los creados aquí`() {
        val o = Office("main", "luna", "sol"); o.notes.addMade("luna"); o.notes.addMade("sol"); val h = o.host
        h.files["luna/SOUL.md"] = "# Luna\n\nEres Luna. Te gusta la lunada."; h.files["sol/AGENTS.md"] = "Luna es un agente.\n" + o.consults.rules("luna"); h.files["main/AGENTS.md"] = o.consults.rules("luna"); val before = h.files["main/AGENTS.md"]
        var e: String? = "?"; o.office.rename("luna", "Luna", "Estrella") { e = it }
        assertEquals(null, e); assertEquals("# Estrella\n\nEres Estrella. Te gusta la lunada.", h.files["luna/SOUL.md"]); assertTrue("`luna` (Estrella)" in h.files["sol/AGENTS.md"]!!)
        assertTrue(h.files["sol/AGENTS.md"]!!.startsWith("Luna es un agente.")); assertEquals(before, h.files["main/AGENTS.md"])
    }
    @Test fun `eliminarlo devuelve a quien lo usara al principal`() {
        val o = Office("main", "luna"); o.notes.addMade("luna"); o.pets.settings.setAgent("luna", To.PET); var r: Pair<String?, String?>? = null
        o.office.delete("luna") { a, b -> r = a to b }; assertEquals(null to null, r); assertEquals("", o.pets.settings.agent()); assertTrue("luna" !in o.notes.made()); assertEquals(listOf("follow"), o.switched)
    }
    @Test fun `distingue no haberlo eliminado de haber dejado restos`() {
        val o = Office("main", "luna"); o.notes.addMade("luna"); var r: Pair<String?, String?>? = null
        o.host.refuses = "delete"; o.office.delete("luna") { a, b -> r = a to b }; assertEquals("no" to null, r); assertTrue("luna" in o.notes.made())
        o.host.deletesButComplains = true; o.office.delete("luna") { a, b -> r = a to b }; assertEquals(null to "quedan archivos", r); assertTrue("luna" !in o.notes.made())
    }
    @Test fun `el identificador es legible y está libre`() {
        assertEquals("luna-del-dia", AgentOffice.slug("Luna del día", emptyList())); assertEquals("luna-2", AgentOffice.slug("Luna", listOf("luna")))
        assertEquals("main-2", AgentOffice.slug("Main", emptyList())); assertEquals("agent", AgentOffice.slug("🙂", emptyList()))
    }
}
class ConsultsTest {
    private val c = Office("main", "luna", "sol").consults
    @Test fun `sus normas nombran solo a quien puede consultar`() {
        assertEquals("", c.rules(Consults.NOBODY)); assertTrue("any agent" in c.rules(Consults.ALL)); val r = c.rules("luna,sol"); assertTrue("`luna` (Luna)" in r && "`sol` (Sol)" in r); assertFalse("any agent" in r)
    }
    @Test fun `cambiar las normas deja lo demás como estaba`() {
        val one = c.merge("Lo mío.\n", "luna"); assertTrue(one.startsWith("Lo mío.")); val two = c.merge(one, "sol"); assertTrue("`sol`" in two && "`luna`" !in two); assertEquals("Lo mío.\n", c.merge(two, Consults.NOBODY))
    }
    @Test fun `se dice con sus nombres`() = assertEquals("Luna, Sol", c.name("luna,sol"))
}
class AgentBookTest {
    @Test fun `el principal va delante y los creados aquí se reconocen`() { val o = Office("luna", "main"); assertEquals(listOf("main", "luna"), o.book.all.map { it.id }); assertEquals("Main", o.book.mainName); o.notes.addMade("luna"); o.notes.addMade("borrado"); assertEquals(listOf("luna"), o.book.mine().map { it.id }) }
    @Test fun `si el elegido ya no existe se vuelve al principal`() { val o = Office("main", "luna"); o.pets.settings.setAgent("luna", To.PET); o.host.agents -= "luna"; assertFalse(o.list()); assertEquals("", o.pets.settings.agent()); assertTrue(o.list()) }
}
class ModelsTest {
    private fun m(k: String, on: Boolean = true) = ModelInfo(k.substringBefore('/'), k.substringAfter('/'), on)
    @Test fun `de cada familia ligera, el más nuevo, y delante los del proveedor de tu agente`() {
        val all = listOf("openai/gpt-5-mini", "openai/gpt-6.1-mini", "anthropic/claude-haiku-4-5", "anthropic/claude-opus-5", "openrouter/x-mini", "google/gemini-3-flash", "openai/gpt-5-mini-tts").map { m(it) } + m("mistral/small-3", false)
        assertEquals(listOf("anthropic/claude-haiku-4-5", "openai/gpt-6.1-mini", "google/gemini-3-flash"), Models.lightest(all, "anthropic"))
    }
    @Test fun `para tu agente no salen intermediarios ni versiones con fecha`() {
        val x = Models(); assertFalse(x.known); x.arrived(listOf("a/uno", "a/uno-20250101", "openrouter/dos", "a/embed-3").map { m(it) }, "a"); assertTrue(x.known); assertEquals(listOf("a/uno"), x.main); assertEquals(3, x.every.size)
    }
    @Test fun `los nombres se leen bien`() = assertEquals("Claude Haiku 4.5", Models.nice("anthropic/claude-haiku-4-5-latest"))
}
