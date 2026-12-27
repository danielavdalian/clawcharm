package app.clawcharm.notices.domain

import app.clawcharm.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CallRulesTest {
    private val zone = ZoneId.of("Europe/Madrid"); private var clock = 0L; private val store = MemoryStore()
    private fun at(h: Int, m: Int = 0, day: Int = 10) { clock = LocalDateTime.of(2026, 6, day, h, m).atZone(zone).toInstant().toEpochMilli() }
    private val rules = CallRules(store, { clock }, { zone })
    private fun no(urgent: Boolean = false) = rules.refuses(urgent)?.code

    @Test fun `de noche solo suena lo urgente`() {
        for ((h, m) in listOf(23 to 0, 0 to 0, 3 to 0, 7 to 59)) { at(h, m); assertEquals("$h:$m", "QUIET_HOURS", no()); assertNull(no(urgent = true)) }
        for ((h, m) in listOf(8 to 0, 15 to 30, 22 to 59)) { at(h, m); assertNull("$h:$m", no()) }
        at(3, 7); assertTrue(rules.refuses(false)!!.why.startsWith("it is 03:07 for the user, who does not want calls from 23:00 to 08:00"))
    }
    @Test fun `la noche se puede cambiar o quitar`() {
        rules.setNight(CallRules.Night(0, 7)); at(23, 30); assertNull(no()); at(0, 0); assertEquals("QUIET_HOURS", no()); at(7); assertNull(no())
        rules.setNight(null); assertNull(rules.night()); at(3); assertNull(no())
        assertEquals(CallRules.Night(22, 9), CallRules.read("22-9")); for (bad in listOf("", "any", "9", "24-8", "8-8", "-1-8", "22:00-8:00")) assertNull(bad, CallRules.read(bad))
        assertEquals("una por defecto", true, CallRules.USUAL in CallRules.NIGHTS)
    }
    @Test fun `cuenta la hora del móvil, no la de tu servidor`() {
        clock = LocalDateTime.of(2026, 6, 10, 21, 30).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli(); assertEquals("QUIET_HOURS", no())
    }
    @Test fun `tres por hora, también las urgentes`() {
        at(10); repeat(3) { assertNull(no()); rules.rang(); clock += 10 * 60_000 }
        assertEquals("CALL_LIMIT", no()); assertEquals("CALL_LIMIT", no(urgent = true)); assertTrue(rules.refuses(false)!!.why, "again in 30 minutes" in rules.refuses(false)!!.why)
        clock += 30 * 60_000; assertNull(no()); rules.rang(); assertEquals("CALL_LIMIT", no())
    }
    @Test fun `lo que no suena no cuenta, y el límite se recuerda al cerrar la app`() {
        at(3); repeat(5) { no() }; at(10); assertNull(no()); repeat(3) { rules.rang() }; assertEquals("CALL_LIMIT", CallRules(store, { clock }, { zone }).refuses(false)?.code)
        rules.setHourly(5); assertNull(no()); rules.setHourly(0); repeat(40) { rules.rang() }; assertNull(no())
    }
    @Test fun `si atrasas el reloj no te quedas sin llamadas`() { at(12); repeat(3) { rules.rang() }; at(10); assertNull(no()) }
}
