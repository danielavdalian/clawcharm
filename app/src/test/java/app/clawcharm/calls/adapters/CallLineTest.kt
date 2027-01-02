package app.clawcharm.calls.adapters

import app.clawcharm.FakeTimer
import app.clawcharm.FakeWires
import app.clawcharm.Pets
import app.clawcharm.agents.domain.Agent
import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.AgentNotes
import app.clawcharm.calls.adapters.openclaw.CallLine
import app.clawcharm.chat.AgentWatcher
import app.clawcharm.chat.ChatSettings
import app.clawcharm.chat.Conversation
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.LinkSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CallLineTest {
    private val pets = Pets()
    private val timer = FakeTimer()
    private val net = FakeWires()
    private val wire = net.owner
    private val book = AgentBook(pets.settings, AgentNotes(pets.store)).also { it.arrived(listOf(Agent("main", "Marina", "")), "main", "") }
    private val channel = Channel(LinkSettings(pets.store), net, timer, { "Resumen" }, { "b" }, {}, {})
    private val chat = Conversation(pets.settings, book, ChatSettings(pets.store) { false }, net, channel, timer, { false }, { it() }, {})
    private val heard = ArrayList<String>()
    private val call = CallLine(net, chat, { true }, { it() }, pets.settings, timer, {}).also {
        it.watcher = object : AgentWatcher {
            override fun mood(m: Mood) {}
            override fun heard(run: String, text: String, done: Boolean) { if (done) heard += text }
            override fun failed(why: String, mine: Boolean) {}
        }
    }

    @Test fun `solo la llamada recibe el texto y su sesión se cierra al colgar`() {
        var ready = false
        call.begin(); call.ready { ready = true }
        val req = wire.last("sessions.create")
        val key = req.params.getString("key")
        assertTrue(key.startsWith("agent:main:dashboard:incognito-clawcharm-"))
        assertTrue(req.params.getBoolean("incognito"))
        assertFalse(req.params.has("parentSessionKey")); assertFalse(req.params.has("fork"))
        assertFalse(ready)
        req.cb(JSONObject().put("key", key), null)
        assertTrue(ready)
        call.say("Frase privada", "", null)
        val sent = wire.last("chat.send")
        assertEquals(key, sent.params.getString("sessionKey"))
        assertEquals("Frase privada", sent.params.getString("message"))
        val reply = JSONObject().put("sessionKey", key).put("runId", sent.params.getString("idempotencyKey"))
            .put("state", "final").put("message", JSONObject().put("role", "assistant").put("content", "En voz"))
        assertTrue(call.event("chat", reply)); assertEquals(listOf("En voz"), heard); assertTrue(chat.messages.isEmpty())
        call.end()
        assertEquals(key, wire.last("sessions.delete").params.getString("key"))
        assertTrue(call.event("chat", reply)); assertEquals(listOf("En voz"), heard)
    }

    @Test fun `si no hay sesión privada nunca se reenvía al chat`() {
        call.begin(); call.ready { fail("Una llamada sin sesión privada no está lista") }
        wire.last("sessions.create").cb(null, GwError("INVALID_REQUEST", "incognito unsupported", null, null))
        call.say("Frase privada", "", null)
        assertTrue(wire.all("chat.send").isEmpty()); assertTrue(wire.all("clawcharm.send").isEmpty())
    }

    @Test fun `al volver la conexión se limpia la llamada colgada`() {
        call.begin(); call.ready {}
        val req = wire.last("sessions.create"); val key = req.params.getString("key")
        req.cb(JSONObject().put("key", key), null)
        wire.on = false
        call.end()
        assertTrue(wire.all("sessions.delete").isEmpty())
        wire.on = true
        call.linked()
        assertEquals(key, wire.last("sessions.delete").params.getString("key"))
    }
}
