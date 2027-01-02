package app.clawcharm.calls.adapters

import app.clawcharm.FakeTimer
import app.clawcharm.FakeWire
import app.clawcharm.FakeWires
import app.clawcharm.Pets
import app.clawcharm.agents.domain.Agent
import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.AgentNotes
import app.clawcharm.calls.adapters.openclaw.CallBranch
import app.clawcharm.calls.ports.AgentLine
import app.clawcharm.chat.AgentWatcher
import app.clawcharm.chat.ChatSettings
import app.clawcharm.chat.Conversation
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.LinkSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La llamada en su propia rama: qué se abre, qué se oye y qué queda en el chat al colgar. */
class CallBranchTest {
    private val pets = Pets(); private val timer = FakeTimer(); private val net = FakeWires(); private val owner get() = net.owner
    private val book = AgentBook(pets.settings, AgentNotes(pets.store)).also { it.arrived(listOf(Agent("main", "Marina", "")), "main", "") }
    private val channel = Channel(LinkSettings(pets.store), net, timer, { "Resumen" }, { "b" }, { talk.moved() }, {})
    private val talk: Conversation = Conversation(pets.settings, book, ChatSettings(pets.store) { false }, net, channel, timer, { false }, { it() }, {})
    private val same = object : AgentLine { override val connected get() = owner.on; override val why = ""; override val busy = false; override val ours = false; override val working = false; override val answering = false; override val run: String? = null
        val said = ArrayList<String>(); override fun isMine(run: String) = false; override fun ready(then: () -> Unit) = then(); override fun say(text: String, hint: String, mode: String?) { said += text }; override fun abort() {} }
    private var holds = 0; private var ready = 0
    private val heard = ArrayList<Triple<String, String, Boolean>>(); private val failed = ArrayList<String>()
    private val board = FakeWire()
    private val line = CallBranch(net, talk, same, pets.settings, timer, hold = { holds++; var free = false; { if (!free) { free = true; holds-- } } }, changed = {}, callWire = { board }).also {
        it.watcher = object : AgentWatcher { override fun mood(m: Mood) {}; override fun heard(run: String, text: String, done: Boolean) { heard += Triple(run, text, done) }; override fun failed(why: String, mine: Boolean) { failed += why } } }
    private val chat = "agent:main:clawcharm:direct:owner"
    private val key get() = owner.last("sessions.create").params.getString("key")

    /** Un OpenClaw con el complemento que sabe de llamadas. */
    private fun plugin(notes: String = "") {
        LinkSettings(pets.store).setChannel("agent:{agent}:clawcharm:direct:owner", "main"); owner.methods = setOf("clawcharm.send", "clawcharm.who", "clawcharm.call")
        for (m in listOf("sessions.create", "sessions.messages.subscribe", "clawcharm.hang", "sessions.delete")) owner.answers[m] = { JSONObject().put("ok", true) }
        owner.answers["clawcharm.call"] = { JSONObject().put("ok", true).put("notes", notes) }
        talk.linked(owner); assertEquals(chat, talk.key)
    }
    private fun call() { line.begin(); line.ready { ready++ } }
    private fun event(run: String, state: String, text: String?, seq: Int, from: String = key) = line.event("chat", JSONObject().put("sessionKey", from).put("runId", run).put("seq", seq).put("state", state)
        .apply { if (text != null) put("message", JSONObject().put("role", "assistant").put("content", text)) })
    private fun wrote(run: String, text: String) = line.event("session.message", JSONObject().put("sessionKey", key).put("runId", run).put("message", JSONObject().put("role", "assistant").put("content", text)))
    private fun started(run: String) = owner.last("chat.send").cb(JSONObject().put("runId", run).put("status", "started"), null)

    @Test fun `si contestas a tu agente, la rama pide lo que apuntó para esa llamada`() {
        plugin("<call_notes note=\"x\">La copia ocupa 12 GB.</call_notes>\n\n"); line.begin("c-1"); line.ready {}; assertEquals("c-1", owner.last("clawcharm.call").params.getString("answers"))
        line.say("¿cuánto ocupa?", "", null); assertTrue(owner.last("chat.send").params.getString("message").startsWith("<call_notes note=\"x\">La copia ocupa 12 GB."))
        line.begin(); line.ready {}; assertFalse(owner.last("clawcharm.call").params.has("answers"))
    }
    @Test fun `la llamada se abre como una rama del chat y habla en ella`() {
        plugin(); call(); assertEquals(1, ready); assertFalse(line.shared)
        val p = owner.last("sessions.create").params; assertEquals(chat, p.getString("parentSessionKey")); assertTrue(p.getBoolean("fork")); assertTrue(Channel.isCall(key)); assertFalse(Channel.owns(key))
        assertEquals(key, owner.last("clawcharm.call").params.getString("sessionKey")); assertEquals(key, owner.last("sessions.messages.subscribe").params.getString("key"))
        line.say("Hola", "[Llamada de voz: x] ", null); assertTrue(line.busy); assertTrue(line.ours); assertEquals(key, owner.last("chat.send").params.getString("sessionKey")); assertEquals("[Llamada de voz: x] Hola", owner.last("chat.send").params.getString("message"))
        started("r1"); assertEquals("r1", line.run); event("r1", "delta", "Hola, ", 1); assertTrue(line.answering); event("r1", "final", "Hola, dime.", 2); event("r1", "final", "Hola, dime.", 2)
        assertEquals(listOf(Triple("r1", "Hola,", false), Triple("r1", "Hola, dime.", true)), heard); assertFalse(line.busy); assertTrue(talk.messages.isEmpty()); assertTrue(same.said.isEmpty())
    }
    @Test fun `con un complemento antiguo se habla en el chat, como antes`() { plugin(); owner.methods = owner.methods - "clawcharm.call"; call(); assertEquals(1, ready); assertTrue(line.shared); assertTrue(owner.all("sessions.create").isEmpty())
        line.say("Hola", "", null); assertEquals(listOf("Hola"), same.said); line.hang("0:10", ""); assertTrue(owner.all("clawcharm.hang").isEmpty()); assertEquals(0, holds) }
    @Test fun `si OpenClaw no abre la rama, o no contesta, se habla en el chat`() {
        plugin(); owner.answers["sessions.create"] = { GwError("INVALID_REQUEST", "no", null, null) }; call(); assertEquals(1, ready); assertTrue(line.shared)
        owner.answers.remove("sessions.create"); call(); assertEquals(1, ready); timer.run(12_100); assertEquals(2, ready); assertTrue(line.shared)
        // Si al final sí la abre, sobra.
        val k = key; owner.last("sessions.create").cb(JSONObject(), null); assertEquals(k, owner.last("sessions.delete").params.getString("key")); assertTrue(line.shared)
    }
    @Test fun `si se corta mientras se abre, se abre al volver`() { plugin(); owner.answers.remove("sessions.create"); call(); owner.last("sessions.create").cb(null, GwError("CLOSED", "x", null, null)); assertEquals(0, ready)
        plugin(); line.ready { ready++ }; assertEquals(1, ready); assertFalse(line.shared); timer.run(13_000); assertFalse(line.shared) }
    @Test fun `la respuesta a un mensaje en cola acaba sin texto y se dice entera`() {
        plugin(); call(); line.say("Uno", "", null); started("r1"); line.say("Dos", "", "steer"); started("r2"); assertEquals("steer", owner.last("chat.send").params.getString("queueMode"))
        event("r1", "delta", "Voy", 1); event("r2", "final", null, 1); assertEquals("r1", line.run); assertEquals(1, heard.size); event("r1", "final", "Voy con el uno.", 2)
        event("r3", "delta", "Primero.\n\nY lue", 1); wrote("r3", "Y luego acabo."); event("r3", "final", null, 2); assertEquals(Triple("r3", "Primero.\n\nY luego acabo.", true), heard.last()); assertFalse(line.busy)
    }
    @Test fun `lo que tu agente escribe solo para que se oiga se dice, sin sus marcas`() {
        plugin(); call(); line.say("Hola", "", null); started("r1"); event("r1", "delta", "[[tts:te", 1); event("r1", "delta", "[[tts:text]]Hola, A", 2); event("r1", "delta", "[[tts:text]]Hola, Ana.[[/tts:te", 3); event("r1", "final", "[[tts:text]]Hola, Ana.[[/tts:text]]", 4)
        assertEquals(listOf("", "Hola, A", "Hola, Ana.", "Hola, Ana."), heard.map { it.second })
        // En cola, el final llega sin texto, y OpenClaw solo guarda el audio.
        event("r2", "delta", "[[tts:text]]Y adiós.[[/tts:text]]", 1); wrote("r2", ""); event("r2", "final", null, 2); assertEquals(Triple("r2", "Y adiós.", true), heard.last())
        event("r3", "delta", "Escrito.\n[[tts:text]]Hablado", 1); assertEquals("Escrito.", heard.last().second)
    }
    @Test fun `lo que pasa en otras llamadas no entra ni en esta ni en el chat`() { plugin(); call(); assertTrue(event("x", "final", "Hola", 1, "agent:main:clawcharm:call:00000000-otra")); assertFalse(event("y", "final", "Hola", 1, chat)); assertTrue(heard.isEmpty()) }
    @Test fun `una frase que se queda a medias se repite con la misma clave`() {
        plugin(); call(); line.say("Hola", "", null); val a = owner.last("chat.send"); a.cb(null, GwError("CLOSED", "x", null, null)); timer.run(2000); val b = owner.last("chat.send"); assertEquals(2, owner.all("chat.send").size)
        assertEquals(a.params.getString("idempotencyKey"), b.params.getString("idempotencyKey")); started("r1"); assertEquals("r1", line.run); assertTrue(failed.isEmpty())
    }
    @Test fun `si la respuesta acaba sin conexión, al volver se lee`() {
        plugin(); call(); line.say("Hola", "", null); started("r1"); event("r1", "delta", "Va", 1)
        owner.answers["chat.history"] = { JSONObject().put("messages", org.json.JSONArray().put(JSONObject().put("role", "user").put("content", "Hola")).put(JSONObject().put("role", "assistant").put("content", "Vale, hecho."))) }
        line.ready { ready++ }; assertEquals(2, ready); assertEquals(Triple("r1", "Vale, hecho.", true), heard.last()); assertFalse(line.busy); assertEquals(1, owner.all("sessions.create").size)
    }
    @Test fun `al colgar se pide el resumen, aunque la conexión tarde en volver`() {
        plugin(); call(); line.say("Apunta pan", "", null); started("r1"); val k = key; owner.answers.remove("clawcharm.hang"); line.hang("03:05", "Yo: hola Tú: buenas"); assertEquals(1, holds); assertFalse(line.busy)
        val h = owner.last("clawcharm.hang"); assertEquals(k, h.params.getString("sessionKey")); assertTrue(h.params.getString("head").endsWith(" 3:05")); assertTrue("Yo: hola Tú: buenas" in h.params.getString("ask")); assertTrue(h.params.getString("ask").length < 8000)
        h.cb(null, GwError("CLOSED", "x", null, null)); timer.run(130_000); assertEquals(0, holds); assertEquals(1, owner.all("clawcharm.hang").size)
        line.linked(); val again = owner.last("clawcharm.hang"); assertEquals(h.params.getString("idempotencyKey"), again.params.getString("idempotencyKey")); again.cb(JSONObject().put("ok", true), null); line.linked(); assertEquals(2, owner.all("clawcharm.hang").size)
    }
    @Test fun `un resumen con mucha charla cabe`() { plugin(); call(); line.hang("59:00", "Yo: ${"bla ".repeat(5000)}"); assertTrue(owner.last("clawcharm.hang").params.getString("ask").length in 5000..8000) }
    @Test fun `una llamada en la que no se ha hablado no deja rastro`() { plugin(); call(); val k = key; line.hang("0:04", ""); assertTrue(owner.all("clawcharm.hang").isEmpty()); assertEquals(k, owner.last("sessions.delete").params.getString("key")); assertEquals(0, holds) }
    @Test fun `lo último que no le llegó va en el resumen`() { plugin(); call(); line.say("Hola", "", null); started("r1"); owner.on = false; line.say("Compra leche", "", null); line.hang("1:00", ""); owner.on = true; line.linked(); assertTrue("Compra leche" in owner.last("clawcharm.hang").params.getString("ask")) }
    @Test fun `las notas de otras llamadas van con tu primera frase, una vez`() { plugin(notes = "<call_notes note=\"x\">\nLlamada de 2:00\n</call_notes>\n\n"); call(); line.say("Hola", "", null); assertTrue(owner.last("chat.send").params.getString("message").startsWith("<call_notes")); line.say("Otra", "", null); assertEquals("Otra", owner.last("chat.send").params.getString("message")) }
    @Test fun `sin huella la llamada usa su propio enlace y no cae al chat aunque falte el complemento`() {
        line.begin(isolated = true); line.ready { ready++ }
        assertEquals(1, ready); assertFalse(line.shared)
        line.say("Hola", "", null)
        val out = board.last("chat.send")
        assertTrue(Channel.isCall(out.params.getString("sessionKey")))
        assertTrue(owner.all("chat.send").isEmpty()); assertTrue(same.said.isEmpty())
        out.cb(null, GwError("CLOSED", "Bluetooth cortado", null, null))
        line.hang("0:10", ""); timer.run(130_000)
        assertEquals(1, board.all("chat.send").size); assertEquals(0, holds)
        assertTrue(owner.all("clawcharm.hang").isEmpty()); assertTrue(board.all("clawcharm.hang").isEmpty())
    }

    @Test fun `al contestar con la placa la preparación y respuesta van por el enlace exclusivo`() {
        plugin()
        board.methods = setOf("clawcharm.call")
        board.answers["sessions.create"] = { JSONObject() }
        board.answers["clawcharm.call"] = { JSONObject().put("notes", "Nota de la llamada") }
        line.begin("timbre-123", isolated = true); line.ready { ready++ }
        line.say("Hola", "", null)
        assertEquals(1, ready)
        assertEquals("timbre-123", board.last("clawcharm.call").params.getString("answers"))
        val params = board.last("sessions.create").params
        assertFalse(params.has("parentSessionKey")); assertFalse(params.has("fork")); assertFalse(params.has("forkFrom"))
        assertEquals("Hola", board.last("chat.send").params.getString("message"))
        assertTrue(owner.all("clawcharm.call").isEmpty()); assertTrue(same.said.isEmpty())
    }

    @Test fun `la apertura tardía de una llamada sin huella no reutiliza la conexión normal`() {
        plugin(); board.methods = setOf("clawcharm.call")
        line.begin(isolated = true); line.ready { ready++ }
        val open = board.last("sessions.create")
        line.hang("0:01", "")
        call()
        open.cb(JSONObject(), null); timer.run(130_000)
        assertEquals(1, ready); assertTrue(board.all("clawcharm.call").isEmpty())
        assertTrue(owner.all("sessions.delete").isEmpty()); assertEquals(0, holds)
    }

}
