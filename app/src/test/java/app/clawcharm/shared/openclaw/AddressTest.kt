package app.clawcharm.shared.openclaw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    @Test fun `entiende la dirección escrita de cualquier forma`() {
        assertEquals("ws://192.168.1.20:18789/", Address.parse("192.168.1.20").toString()); assertEquals("ws://equipo:9000/", Address.parse("equipo:9000/").toString())
        assertEquals("wss://casa.ejemplo.com:443/", Address.parse("https://casa.ejemplo.com").toString()); assertEquals(null, Address.parse("  "))
    }
    @Test fun `sin cifrar solo dentro de casa`() {
        for (s in listOf("192.168.1.20", "10.0.0.3", "equipo", "mac.local", "pc.red.ts.net", "100.80.1.1", "wss://ejemplo.com")) assertTrue(s, Address.safe(Address.parse(s)!!))
        for (s in listOf("8.8.8.8", "ejemplo.com", "172.40.0.1")) assertFalse(s, Address.safe(Address.parse(s)!!))
    }
}
