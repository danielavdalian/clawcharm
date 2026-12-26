package app.clawcharm.shared.openclaw

import app.clawcharm.FakeTimer
import app.clawcharm.FakeWires
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo que se enseña de un cambio en tu OpenClaw mientras se hace. Los identificadores son inventados. */
class WorkTest {
    private val timer = FakeTimer(); private val net = FakeWires(); private var told = 0
    private val w = Work(net, timer) { told++ }
    private fun line(from: String, text: String, host: String = "mi-equipo") = JSONObject().put("0", JSONObject().put("subsystem", from).toString()).put("1", text).put("message", text).put("hostname", host).put("_meta", JSONObject().put("logLevelName", "INFO")).toString()
    /** El registro de un OpenClaw: contesta con lo que haya desde donde se le dice. */
    private val log = ArrayList<String>()
    private fun open() { net.owner.answers["logs.tail"] = { p -> val from = if (p.has("cursor")) p.getInt("cursor") else (log.size - 1).coerceAtLeast(0)
        JSONObject().put("cursor", log.size).put("lines", JSONArray(log.drop(from))) } }
    private fun steps() = w.lines.filter { it.state != Work.State.LOG }.map { "${it.state} ${it.text}" }
    private fun said() = w.lines.filter { it.state == Work.State.LOG }.map { it.text }
    private fun tails() = net.owner.all("logs.tail").size

    @Test fun `se ven los pasos del cambio con lo que tarda cada uno, y no lo que se pide por otras cosas`() {
        open(); assertTrue(w.begin("Cambiar algo")); w.asked("config.get"); assertEquals(listOf("RUN Conectar con tu OpenClaw"), steps()); timer.run(2000); w.ready {}
        w.asked("config.get"); w.asked("chat.history"); w.asked("tts.status"); w.answered("tts.status", null); w.answered("chat.history", null); w.answered("config.get", null); w.asked("config.patch"); timer.run(12_000)
        assertEquals(listOf("OK Conectar con tu OpenClaw", "OK Leer la configuración", "RUN Cambiar la configuración"), steps()); assertEquals(14, w.seconds)
        w.answered("config.patch", null); assertEquals(12_000, w.lines.last { it.key == "config.patch" }.took); w.end("Listo."); assertEquals("Listo.", w.result); assertFalse(w.on); timer.run(9000); assertEquals(14, w.seconds)
    }
    @Test fun `preguntar varias veces lo mismo es un solo paso`() {
        open(); w.begin("x"); w.ready {}; repeat(4) { w.asked(Channel.WHO); timer.run(1000); w.answered(Channel.WHO, if (it < 3) GwError("X", "aún no", null, null) else null) }
        assertEquals(listOf("OK Conectar con tu OpenClaw", "OK Comprobar que el canal lo acepta"), steps()); assertEquals(4000, w.lines.last().took); assertEquals("", w.lines.last().why)
    }
    @Test fun `si falla, se dice qué paso y por qué`() {
        open(); w.begin("x"); w.ready {}; w.asked("config.patch"); w.answered("config.patch", GwError("UNAVAILABLE", "Config is read-only", null, null)); w.end("No", false)
        assertEquals("BAD Cambiar la configuración", steps().last()); assertEquals("Config is read-only", w.lines.last().why); assertFalse(w.good)
    }
    @Test fun `si se corta a medias, no se dice que no lo ha cambiado, porque no se sabe`() {
        fun last(e: GwError?): String { open(); w.begin("x"); w.ready {}; w.asked("config.patch"); w.answered("config.patch", GwError("CLOSED", "Connection reset", null, null)); w.asked("config.get"); w.answered("config.get", e); w.end("No lo ha cambiado", false); assertFalse(w.good); return w.result }
        assertTrue(last(GwError("CLOSED", "", null, null)).startsWith("Se ha cortado")); assertTrue(last(GwError("TIMEOUT", "", null, null)).startsWith("Se ha cortado")); assertEquals("No lo ha cambiado", last(null))
    }
    @Test fun `lo que apunta OpenClaw llega en directo, solo desde que empieza y hasta que acaba`() {
        log += line("gateway", "algo de antes"); open(); w.begin("x"); assertEquals(1, tails()); w.ready {}
        log += line("gateway/reload", "config change detected; evaluating reload (session)"); log += line("gateway/ws", "res ok"); timer.run(1000)
        assertEquals(listOf("config change detected; evaluating reload (session)"), said())
        log += line("gateway/reload", "config hot reload applied (session)"); w.end("Listo."); timer.run(1000); assertEquals(2, said().size)
        val n = tails(); timer.run(60_000); assertEquals(n, tails())
    }
    @Test fun `el cambio espera un momento a saber por dónde va el registro, pero no más`() {
        var gone = 0; open(); w.begin("x"); w.ready { gone++ }; assertEquals(1, gone); w.end()
        net.owner.answers.remove("logs.tail"); w.begin("x"); w.ready { gone++ }; assertEquals(1, gone); timer.run(500); w.asked("config.get"); assertEquals(1, steps().size); timer.run(300); assertEquals(2, gone)
        net.owner.last("logs.tail").cb(JSONObject().put("cursor", 5), null); timer.run(5000); assertEquals(2, gone); w.end()
        w.begin("x"); w.ready { gone++ }; net.owner.last("logs.tail").cb(null, GwError("FORBIDDEN", "no", null, null)); assertEquals(3, gone); w.asked("config.get"); assertEquals(2, steps().size)
    }
    @Test fun `si se corta mientras se reinicia, sigue por donde iba`() {
        open(); w.begin("x"); w.ready {}; net.owner.on = false; net.limited.on = false; log += line("gateway", "uno"); timer.run(5000); assertTrue(said().isEmpty())
        net.owner.on = true; timer.run(1000); assertEquals(listOf("uno"), said())
    }
    @Test fun `si OpenClaw no deja leer el registro, quedan los pasos y no se insiste`() {
        net.owner.answers["logs.tail"] = { GwError("FORBIDDEN", "missing scope", null, null) }; w.begin("x"); w.ready {}; w.asked("agents.create"); timer.run(30_000)
        assertEquals(1, tails()); assertEquals("RUN Crear el agente", steps().last())
    }
    @Test fun `solo hay uno a la vez, y el siguiente empieza limpio`() {
        open(); assertTrue(w.begin("uno")); assertFalse(w.begin("dos")); assertEquals("uno", w.title); w.end("Listo."); w.end("otra vez", false); assertEquals("Listo.", w.result)
        assertTrue(w.begin("dos")); assertEquals("", w.result); assertEquals(1, w.lines.size); val n = tails(); timer.run(1000); assertEquals(n + 1, tails())
    }
    @Test fun `del registro no sale quién eres ni dónde está tu OpenClaw`() {
        fun hid(t: String) = Work.said(line("gateway", t))
        assertEquals("config.patch write changedPaths=session.resetByChannel.clawcharm.idleMinutes restartReason=config.patch",
            hid("config.patch write actor=gateway-client device=00aa11bb22cc33dd44ee55ff ip=unknown-ip conn=00000000-1111-2222-3333-444444444444 changedPaths=session.resetByChannel.clawcharm.idleMinutes restartReason=config.patch"))
        assertEquals("paired … from … at … on …", hid("paired 00aa11bb22cc33dd44ee55ff from 10.1.2.3:18789 at 00000000-1111-2222-3333-444444444444 on MI-EQUIPO"))
        assertEquals("wrote … and … via … for … id …", hid("wrote C:\\Users\\yo\\x.json and /home/yo/.openclaw/openclaw.json via https://casa.example/x for yo@example.com id 123456789012"))
        assertEquals("at 16:05:22 listening on …", hid("at 16:05:22 listening on fe80:0:0:1:2:3:4:5"))
        assertEquals("config hot reload applied (agents.entries.luna)", hid("config hot reload applied (agents.entries.luna)"))
    }
    @Test fun `lo que no viene a cuento no se enseña`() {
        assertEquals(null, Work.said(line("gateway/ws", "client connected"))); assertEquals(null, Work.said(line("telegram", "mensaje de alguien"))); assertEquals(null, Work.said("no es JSON")); assertEquals(null, Work.said(JSONObject().put("0", "suelto").put("message", "x").toString()))
        assertEquals(null, Work.said(line("gateway/reload", "config reload last-known-good promotion failed: ConfigMutationConflictError")))
    }
}
