package app.clawcharm.notices.domain

import app.clawcharm.FakeTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRingTest {
    private val timer = FakeTimer(); private val said = ArrayList<String>(); private val awake = ArrayList<Long>()
    private val ring = AgentRing(timer) { awake += it }
    private fun begin(call: String = "c1") = ring.began(call) { said += "$call $it" }

    @Test fun `cuenta una sola vez lo que haces`() {
        begin(); assertTrue(ring.open); assertEquals(emptyList<String>(), said); ring.over(AgentRing.DECLINED); ring.over(AgentRing.NO_ANSWER); ring.answered(); timer.run(200_000)
        assertEquals(listOf("c1 declined"), said); assertFalse(ring.open); assertEquals("", ring.taken())
    }
    @Test fun `al contestar, la llamada sabe de cuál se trata, y la siguiente no`() {
        begin(); timer.run(30_000); ring.picking(); timer.run(20_000); assertEquals(emptyList<String>(), said)
        ring.answered(); assertEquals(listOf("c1 answered"), said); assertEquals("c1", ring.taken()); assertEquals("", ring.taken())
    }
    @Test fun `si nadie dice nada, no has contestado`() { begin(); timer.run(44_000); assertEquals(0, said.size); timer.run(2000); assertEquals(listOf("c1 no-answer"), said) }
    @Test fun `si la huella se queda a medias, tampoco espera para siempre`() { begin(); timer.run(34_000); ring.picking(); timer.run(39_000); assertEquals(0, said.size); timer.run(2000); assertEquals(listOf("c1 no-answer"), said) }
    @Test fun `el móvil sigue despierto mientras espera`() { begin(); ring.picking(); assertEquals(2, awake.size); assertTrue(awake.all { it >= 35_000 }) }
    @Test fun `tu agente deja de esperar`() {
        begin(); assertFalse(ring.dropped("otra")); assertTrue(ring.open); assertTrue(ring.dropped("c1")); assertFalse(ring.open); timer.run(200_000); assertEquals(0, said.size); assertFalse(ring.dropped("c1"))
    }
    @Test fun `una llamada que empieza cierra la anterior`() { begin(); begin("c2"); ring.answered(); assertEquals(listOf("c1 no-answer", "c2 answered"), said) }
    @Test fun `si llamas tú, no hay ninguna que contestar`() { ring.picking(); ring.answered(); assertEquals("", ring.taken()); assertEquals(0, said.size); assertEquals(0, awake.size) }
}
