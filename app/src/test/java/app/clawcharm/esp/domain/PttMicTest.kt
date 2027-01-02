package app.clawcharm.esp.domain

import org.junit.Assert.*
import org.junit.Test

class PttMicTest {
    @Test fun `sin tramas de B solo hay silencio local y al colgar ni eso`() {
        val audio = mutableListOf<ShortArray>()
        val mic = PttMic { audio += it }
        mic.tick(0)
        assertTrue(audio.single().all { it == 0.toShort() })
        val real = EchoFrame(EchoProtocol.MIC, 0, 0, 0, ByteArray(160) { 0x00 }).encode()
        mic.onFrame(real, 20)
        assertTrue(audio.last().any { it != 0.toShort() })
        mic.tick(40)
        assertEquals(2, audio.size)
        mic.onFrame(real, 70) // una trama repetida no puede prolongar PTT
        mic.tick(80)
        assertTrue(audio.last().all { it == 0.toShort() })
        mic.close()
        mic.onFrame(real, 100); mic.tick(200)
        assertEquals(3, audio.size)
    }

    @Test fun `la confirmación de PTT no es la del emparejamiento`() {
        assertEquals(BoardNote.PttReady(255), BoardNote.decode(byteArrayOf(0x96.toByte(), -1)))
        assertNull(BoardNote.decode(byteArrayOf(0x95.toByte(), 1)))
        assertNull(BoardNote.decode(byteArrayOf(0x96.toByte(), 0)))
        assertNull(BoardNote.decode(byteArrayOf(0x96.toByte(), 1, 2)))
    }
}
