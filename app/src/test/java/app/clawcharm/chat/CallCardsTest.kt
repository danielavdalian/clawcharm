package app.clawcharm.chat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CallCardsTest {
    private val call = CallCard("chat", "one", 200, "3:05", CallCard.State.PENDING)
    private val cards = CallCards()
    private val messages = listOf(Msg(true, "Antes", at = 100), Msg(true, "Después", seenAt = 300))

    @Test fun `la ficha se actualiza en su sitio y no vuelve a pendiente con una lectura retrasada`() {
        cards.put(call)
        val awaiting = cards.merge(messages, "chat", 0)[1]
        assertEquals("", awaiting.text)
        val ready = call.copy(at = 320, state = CallCard.State.READY, summary = "Listo")
        assertTrue(cards.put(ready))
        assertFalse(cards.put(call))
        val rows = cards.merge(messages, "chat", 0)
        assertEquals(listOf("Antes", "Listo", "Después"), rows.map { it.text })
        assertTrue(awaiting.like(rows[1]))
        assertEquals(call.at, rows[1].at)
        assertEquals(listOf("Antes", "Después"), messages.map { it.text })
    }

    @Test fun `no cruza chats y respeta el tramo de historial cargado`() {
        cards.put(call); cards.put(call.copy(key = "otro", state = CallCard.State.FAILED))
        assertEquals(messages, cards.merge(messages, "chat", 201))
        assertEquals(messages, cards.merge(messages, "otro-más", 0))
        assertEquals(CallCard.State.FAILED, cards.merge(messages, "otro", 0)[1].call!!.state)
    }

    @Test fun `solo un estado listo contiene texto`() {
        val p = JSONObject().put("sessionKey", "chat").put("id", "one").put("at", 200).put("duration", "3:05").put("text", "parcial")
        assertEquals("", CallCard.read(p.put("state", "pending"))!!.summary)
        assertEquals("parcial", CallCard.read(p.put("state", "ready"))!!.summary)
        assertNull(CallCard.read(p.put("text", "")))
    }
}
