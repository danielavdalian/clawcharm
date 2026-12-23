package app.clawcharm.chat

import app.clawcharm.FakeTimer
import app.clawcharm.Pets
import app.clawcharm.agents.domain.Agent
import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.AgentNotes
import app.clawcharm.pets.domain.Mood
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Qué entra en el chat y qué solo avisa, con los eventos tal como llegan de OpenClaw. */
class ConversationTest {
    private val pets = Pets()
    private val book = AgentBook(pets.settings, AgentNotes(pets.store)).also { it.arrived(listOf(Agent("main", "Marina", "")), "main", "") }
    private val told = ArrayList<Triple<String, String, Boolean>>()
    private val talk = Conversation(pets.settings, book, ChatSettings(pets.store) { false }, FakeTimer(), { false }, { it() }, {}, { from, text, mine -> told += Triple(from, text, mine) }).also {
        it.watcher = object : AgentWatcher {
            override fun mood(m: Mood) {}
            override fun heard(run: String, text: String, done: Boolean) {}
            override fun failed(why: String, mine: Boolean) {}
        }
    }
    private fun chat(from: String, run: String, seq: Int, state: String, text: String) = talk.event("chat", JSONObject().put("sessionKey", from).put("runId", run).put("seq", seq).put("state", state)
        .put("message", JSONObject().put("role", "assistant").put("content", text)))

    @Test fun `lo de este chat entra en él y avisa una vez, aunque llegue por dos conexiones`() {
        repeat(2) { chat("main", "r1", 1, "delta", "Ho") }
        assertTrue(told.isEmpty())
        repeat(2) { chat("main", "r1", 2, "final", "Hola") }
        assertEquals(listOf(Triple("main", "Hola", false)), told); assertEquals(listOf("Hola"), talk.messages.map { it.text }); assertTrue(talk.unread)
    }
    @Test fun `lo de otra conversación avisa una vez, dice de cuál es y no entra en este chat`() {
        val other = "agent:main:telegram:direct:123"
        repeat(2) { chat(other, "r2", 1, "delta", "Ho") }; repeat(2) { chat(other, "r2", 2, "final", "Hola") }
        assertEquals(listOf(Triple(other, "Hola", false)), told)
        assertTrue(talk.messages.isEmpty()); assertFalse(talk.unread); assertFalse(talk.busy)
    }
    @Test fun `callan los grupos, las tareas internas, otros agentes y las respuestas vacías`() {
        for ((i, k) in listOf("agent:main:telegram:group:-1", "agent:main:cron:diario", "agent:otro:telegram:direct:1").withIndex()) chat(k, "g$i", 1, "final", "Hola")
        chat("agent:main:telegram:direct:123", "s1", 1, "final", "NO_REPLY"); chat("main", "s2", 1, "final", "HEARTBEAT_OK")
        assertTrue(told.isEmpty()); assertTrue(talk.messages.isEmpty())
    }
}
