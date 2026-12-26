package app.clawcharm.shared.openclaw

import app.clawcharm.FakeTimer
import app.clawcharm.FakeWires
import app.clawcharm.MemoryStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cuándo se habla por el canal, cómo se apunta el móvil y qué pasa cuando tu OpenClaw tarda o ya no lo tiene. */
class ChannelTest {
    private val timer = FakeTimer(); private val net = FakeWires(); private val link = LinkSettings(MemoryStore())
    private var text = "Hazme un resumen"; private var moves = 0
    private val c = Channel(link, net, timer, { text }, { "sin-huella" }, { moves++ }, {})
    private val unknown = GwError("INVALID_REQUEST", "unknown method: clawcharm.who", null, null)
    private fun who(role: String?, owner: Boolean = true, summary: String = text) = JSONObject().put("role", role ?: JSONObject.NULL).put("owner", owner).put("session", "agent:{agent}:clawcharm:direct:owner").put("agent", "main").put("summary", summary)
    private fun ready() { net.owner.answers[Channel.WHO] = { who("owner") }; net.limited.answers[Channel.WHO] = { who("summary") }; net.owner.answers["clawcharm.enrol"] = { JSONObject() } }

    @Test fun `sin el complemento se dice, pero no antes de que OpenClaw haya podido arrancar`() {
        net.owner.answers[Channel.WHO] = { unknown }; c.linked(net.owner, true); timer.run(30_000); assertEquals(Channel.State.UNKNOWN, c.state)
        timer.run(60_000); assertEquals(Channel.State.MISSING, c.state); assertFalse(c.on); assertEquals(0, moves)
        val n = net.owner.asks.size; timer.run(600_000); assertEquals(n, net.owner.asks.size)
    }
    @Test fun `la conexión sin huella también lo sabe, aunque se lo digan de otra forma`() {
        net.limited.answers[Channel.WHO] = { GwError("FORBIDDEN", "missing scope: operator.admin", null, null) }; c.linked(net.limited, false); timer.run(90_000); assertEquals(Channel.State.MISSING, c.state)
    }
    private fun cfg(session: String?, hash: String = "h1") = JSONObject().put("hash", hash).put("config", JSONObject().apply { session?.let { put("session", JSONObject(it)) } })
    private fun rule(session: String?) = Renewal.read(cfg(session).getJSONObject("config"))
    @Test fun `cuándo empieza una conversación nueva se lee como lo hace OpenClaw`() {
        assertEquals(Renewal(), rule(null)); assertEquals(Renewal(), rule("{}")); assertEquals(Renewal(240), rule("{resetByChannel:{clawcharm:{mode:'idle',idleMinutes:240}}}"))
        assertEquals(Renewal(480), rule("{reset:{mode:'idle',idleMinutes:480}}")); assertEquals(Renewal(0, 4), rule("{reset:{mode:'daily'}}")); assertEquals(Renewal(0, 6), rule("{reset:{atHour:6}}"))
        assertEquals(Renewal(90), rule("{reset:{mode:'daily'},resetByType:{direct:{mode:'idle',idleMinutes:90}}}")); assertEquals(Renewal(0, 4), rule("{reset:{mode:'none'},resetByType:{direct:{}}}"))
        assertEquals(Renewal(), rule("{reset:{mode:'daily'},resetByType:{direct:{mode:'idle',idleMinutes:90}},resetByChannel:{clawcharm:{mode:'none'}}}")); assertEquals(Renewal(), rule("{resetByChannel:{telegram:{mode:'idle',idleMinutes:5}}}"))
    }
    /** Un OpenClaw que guarda lo que se le cambia. */
    private inner class Box(var session: String? = null, var hash: Int = 1) { var lost = false; var other = false
        init { net.owner.answers["config.get"] = { cfg(session, "h$hash") }; net.owner.answers["config.patch"] = { p ->
            if (other) { other = false; hash++ }
            if (p.getString("baseHash") != "h$hash") GwError("INVALID_REQUEST", "config changed since last load", null, null)
            else { hash++; session = JSONObject(p.getString("raw")).getJSONObject("session").toString(); if (lost) GwError("TIMEOUT", "sin respuesta", null, null) else JSONObject() } } }
        val patches get() = net.owner.all("config.patch").size }
    private fun renew(to: Renewal): List<String?> { val said = ArrayList<String?>(); c.renew(to) { said += it }; timer.run(20_000); assertFalse(c.renewing); return said }
    @Test fun `al elegir cuándo, se cambia solo lo de este canal y se comprueba`() {
        val b = Box(); assertEquals(null, c.renewal); assertEquals(listOf(null), renew(Renewal(240))); assertEquals(Renewal(240), c.renewal)
        assertEquals(listOf("clawcharm"), JSONObject(b.session!!).getJSONObject("resetByChannel").keys().asSequence().toList()); assertEquals(listOf(null), renew(Renewal(240))); assertEquals(1, b.patches)
        renew(Renewal()); assertEquals("none", JSONObject(b.session!!).getJSONObject("resetByChannel").getJSONObject("clawcharm").getString("mode")); assertEquals(Renewal(), c.renewal)
    }
    @Test fun `si alguien cambia la configuración a la vez se repite, y si se pierde la respuesta se mira`() {
        val b = Box(); b.other = true; assertEquals(listOf(null), renew(Renewal(480))); assertEquals(2, b.patches)
        b.lost = true; assertEquals(listOf(null), renew(Renewal(240))); assertEquals(3, b.patches)
    }
    @Test fun `sin la huella no se sabe cuándo empieza una nueva, y no se inventa`() {
        ready(); net.limited.answers["config.get"] = { cfg("{}") }; c.linked(net.limited, false); c.linked(net.owner, true); timer.run(5000)
        assertEquals(Channel.State.READY, c.state); assertEquals(null, c.renewal); assertTrue(net.limited.all("config.get").isEmpty())
        Box("{resetByChannel:{clawcharm:{mode:'idle',idleMinutes:240}}}"); c.readRenewal {}; assertEquals(Renewal(240), c.renewal); c.reset(); assertEquals(null, c.renewal)
    }
    @Test fun `si OpenClaw no lo cambia, se dice y se queda como estaba`() {
        Box("{reset:{mode:'daily'}}"); net.owner.answers["config.patch"] = { GwError("UNAVAILABLE", "rate limit", null, null) }
        assertEquals(listOf("rate limit"), renew(Renewal(240))); assertEquals(Renewal(0, 4), c.renewal); net.owner.on = false; assertEquals(listOf("sin conexión"), renew(Renewal(240)))
    }
    @Test fun `si se corta justo al cambiarlo, no se da por bueno lo que había`() {
        Box("{reset:{mode:'daily'}}"); net.owner.answers["config.patch"] = { net.owner.on = false; GwError("CLOSED", "cortado", null, null) }
        assertEquals(listOf("cortado"), renew(Renewal(240))); assertEquals(null, c.renewal)
    }
    @Test fun `instalado con la app conectada, se ve al volver a ella`() {
        net.limited.answers[Channel.WHO] = { unknown }; c.look(); assertTrue(net.limited.asks.isEmpty()); c.linked(net.limited, false); timer.run(90_000); assertEquals(Channel.State.MISSING, c.state)
        c.look(); assertEquals(Channel.State.MISSING, c.state); net.limited.answers[Channel.WHO] = { who(null) }; c.look(); assertEquals(Channel.State.OFFERED, c.state)
        val n = net.limited.asks.size; c.look(); assertEquals(n, net.limited.asks.size)
    }
    @Test fun `mientras OpenClaw diga que está arrancando, se le sigue preguntando`() {
        val soon = GwError("UNAVAILABLE", "clawcharm.who unavailable during gateway startup", JSONObject().put("reason", "startup-sidecars"), 500)
        net.limited.answers[Channel.WHO] = { soon }; c.linked(net.limited, false); timer.run(150_000); assertEquals(Channel.State.UNKNOWN, c.state); assertTrue(net.limited.asks.size < 30)
        net.limited.answers[Channel.WHO] = { who(null) }; timer.run(10_000); assertEquals(Channel.State.OFFERED, c.state)
    }
    @Test fun `si aparece mientras arranca, se ofrece`() {
        net.limited.answers[Channel.WHO] = { unknown }; c.linked(net.limited, false); timer.run(12_000)
        net.limited.answers[Channel.WHO] = { who(null) }; timer.run(20_000); assertEquals(Channel.State.OFFERED, c.state); assertFalse(c.on)
    }
    @Test fun `el alta manda el nombre de la otra conexión y el resumen, y espera a que valga para las dos`() {
        net.owner.answers["clawcharm.enrol"] = { JSONObject() }; net.owner.answers[Channel.WHO] = { who(null) }; net.limited.answers[Channel.WHO] = { who(null) }
        var end: String? = "nada"; text = "/Hazme un resumen"; c.enrol { end = it }; assertTrue(c.busy)
        net.owner.last("clawcharm.enrol").params.let { assertEquals("sin-huella", it.getString("companion")); assertEquals("Hazme un resumen", it.getString("summary")); assertEquals(2, it.length()) }
        timer.run(3000); net.owner.answers[Channel.WHO] = { who("owner") }; timer.run(3000); assertEquals("nada", end); assertFalse(c.on)
        net.limited.answers[Channel.WHO] = { who("summary") }; timer.run(2000); assertEquals(null, end); assertFalse(c.busy)
        assertEquals(Channel.State.READY, c.state); assertEquals("agent:luna:clawcharm:direct:owner", c.key("luna")); assertEquals("agent:main:clawcharm:direct:owner", c.key("")); assertEquals(1, moves); assertTrue(Channel.owns(c.key("")))
    }
    @Test fun `si el alta no llega a aplicarse, lo dice y no se queda a medias`() {
        net.owner.answers["clawcharm.enrol"] = { JSONObject() }; net.owner.answers[Channel.WHO] = { who("owner", owner = false) }
        var end: String? = null; c.enrol { end = it }; timer.run(120_000); assertTrue(!end.isNullOrEmpty()); assertFalse(c.busy); assertFalse(c.on)
        net.owner.answers["clawcharm.enrol"] = { GwError("FORBIDDEN", "missing scope", null, null) }; c.enrol { end = it }; assertEquals("missing scope", end); assertFalse(c.busy)
        // Si acaba valiendo más tarde, se usa.
        ready(); c.linked(net.owner, true); assertTrue(c.on)
    }
    @Test fun `se recuerda de una vez para otra, y un arranque lento no cambia de conversación`() {
        ready(); c.enrol {}; val again = Channel(link, net, timer, { text }, { "sin-huella" }, { moves++ }, {}); assertTrue(again.on); moves = 0
        net.owner.answers[Channel.WHO] = { unknown }; again.linked(net.owner, true); timer.run(40_000); assertTrue(again.on); ready(); timer.run(20_000); assertEquals(Channel.State.READY, again.state); assertEquals(0, moves)
        // Si de verdad ya no está, se vuelve a la de siempre.
        net.owner.answers[Channel.WHO] = { unknown }; again.linked(net.owner, true); timer.run(90_000); assertFalse(again.on); assertEquals(Channel.State.MISSING, again.state); assertEquals(1, moves)
    }
    @Test fun `una pregunta de antes de reconectar ya no decide nada`() {
        ready(); c.enrol {}; net.owner.answers[Channel.WHO] = { unknown }; c.linked(net.owner, true); timer.run(50_000)
        c.linked(net.owner, true); timer.run(30_000); assertTrue(c.on); timer.run(60_000); assertFalse(c.on)
    }
    @Test fun `fuera de la lista deja de usarse, pero la conexión sin huella no lo decide`() {
        ready(); c.enrol {}; net.limited.answers[Channel.WHO] = { who(null) }; c.linked(net.limited, false); assertTrue(c.on); assertEquals(Channel.State.OFFERED, c.state)
        // La de propietario la vuelve a apuntar en cuanto se abre.
        val n = net.owner.all("clawcharm.enrol").size; c.linked(net.owner, true); assertEquals(n + 1, net.owner.all("clawcharm.enrol").size); assertEquals(Channel.State.READY, c.state)
        net.owner.answers[Channel.WHO] = { who(null) }; c.linked(net.owner, true); assertFalse(c.on); assertEquals(Channel.State.OFFERED, c.state)
    }
    @Test fun `el texto del resumen se vuelve a guardar si ha cambiado o tu OpenClaw lo ha perdido`() {
        ready(); c.enrol {}; val n = net.owner.all("clawcharm.enrol").size; c.linked(net.owner, true); assertEquals(n, net.owner.all("clawcharm.enrol").size)
        net.owner.answers[Channel.WHO] = { who("owner", summary = "otro") }; c.linked(net.owner, true); net.owner.answers[Channel.WHO] = { who("owner", summary = "") }; c.linked(net.owner, true); assertEquals(n + 2, net.owner.all("clawcharm.enrol").size)
    }
    @Test fun `al olvidar este OpenClaw se quita de la lista, y sin complemento sigue sin esperar`() {
        var done = 0; c.forget { done++ }; assertEquals(1, done); assertTrue(net.owner.asks.isEmpty())
        net.owner.methods = setOf("clawcharm.forget"); c.forget { done++ }; assertEquals("sin-huella", net.owner.last("clawcharm.forget").params.getString("companion")); net.owner.last("clawcharm.forget").cb(null, GwError("TIMEOUT", "", null, null)); assertEquals(2, done)
        ready(); c.enrol {}; c.reset(); assertFalse(c.on); assertEquals(Channel.State.UNKNOWN, c.state)
    }
}
