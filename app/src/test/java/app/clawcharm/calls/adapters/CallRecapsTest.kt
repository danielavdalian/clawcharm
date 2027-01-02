package app.clawcharm.calls.adapters

import app.clawcharm.FakeTimer
import app.clawcharm.FakeWires
import app.clawcharm.calls.adapters.openclaw.CallRecaps
import app.clawcharm.chat.CallCard
import app.clawcharm.shared.openclaw.GwError
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CallRecapsTest {
    private val wire = FakeWires().owner
    private val timer = FakeTimer()
    private val cards = ArrayList<CallCard>()
    private var completion: ((String?) -> Unit)? = null
    private var held = 0
    private val recaps = CallRecaps(wire, timer, { held++; { held-- } }, { cards += it }, { agent, prompt, done ->
        assertEquals("main", agent); assertTrue("Hola" in prompt); completion = done
    }, clock = { 100 })
    private val chat = "agent:main:clawcharm:direct:owner"
    private val method = "clawcharm.callSummary"

    @Test fun `el complemento recibe la clave del chat y el mismo id si se corta la red`() {
        wire.methods = setOf(method)
        recaps.hang(chat, "main", "03:05", "Hola")
        val pending = cards.single()
        assertEquals(CallCard.State.PENDING, pending.state); assertEquals("", pending.summary)
        val first = wire.last(method)
        assertEquals(chat, first.params.getString("sessionKey"))
        assertEquals(pending.id, first.params.getString("id"))
        assertEquals("3:05", first.params.getString("duration"))
        assertTrue(wire.all("sessions.create").isEmpty())
        first.cb(null, GwError("CLOSED", "closed", null, null))
        recaps.linked(); val second = wire.last(method)
        assertEquals(first.params.toString(), second.params.toString())
        second.cb(JSONObject(), null)
        assertEquals(0, held); assertNull(completion)
        timer.run(140_000); assertEquals(1, cards.size)
    }

    @Test fun `sin complemento se actualiza la misma ficha cuando acaba el modelo`() {
        recaps.hang(chat, "main", "00:20", "Hola")
        assertEquals(CallCard.State.PENDING, cards.single().state)
        completion!!(" Listo. ")
        assertEquals(cards.first().id, cards.last().id)
        assertEquals(CallCard.State.READY, cards.last().state)
        assertEquals("Listo.", cards.last().summary); assertEquals(0, held)
    }

    @Test fun `una llamada vacía no crea una ficha y una sin conexión deja de esperar`() {
        wire.on = false
        recaps.hang(chat, "main", "00:04", "")
        assertTrue(cards.isEmpty())
        recaps.hang(chat, "main", "00:04", "Hola")
        timer.run(140_000)
        assertEquals(listOf(CallCard.State.PENDING, CallCard.State.FAILED), cards.map { it.state })
        assertEquals(0, held)
    }
}
