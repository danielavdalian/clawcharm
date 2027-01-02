package app.clawcharm.esp.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoMeterTest {
    private var now = 0L
    private val meter = EchoMeter { now }

    private fun hex(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** La placa, como en esp/src/echo.cpp: en modo medida devuelve ECO_RESP con su sello de recepción. */
    private fun esp(frame: ByteArray, tRx: Long, measure: Boolean = true): ByteArray {
        if (!measure) return frame
        val f = EchoFrame.decode(frame)!!
        return EchoFrame(EchoProtocol.ECO_RESP, f.seq, f.tApp, tRx and EchoProtocol.MASK, f.payload).encode()
    }

    @Test fun `la cabecera son 13 bytes en little-endian y coincide con la de frame_test`() {
        // El mismo vector está en esp/host/frame_test.cpp: si uno cambia y el otro no, una de las dos pruebas falla.
        val f = EchoFrame(EchoProtocol.ECO, 0x01020304, 0x0A0B0C0D, 0x11121314, byteArrayOf(0x55))
        assertArrayEquals(hex(0x01, 0x04, 0x03, 0x02, 0x01, 0x0D, 0x0C, 0x0B, 0x0A, 0x14, 0x13, 0x12, 0x11, 0x55), f.encode())
        val b = EchoFrame.decode(f.encode())!!
        assertEquals(0x01020304L, b.seq); assertEquals(0x0A0B0C0DL, b.tApp); assertEquals(0x11121314L, b.tEsp); assertArrayEquals(byteArrayOf(0x55), b.payload)
        assertNull(EchoFrame.decode(ByteArray(12)))
    }

    @Test fun `el informe de la placa se lee igual que lo empaqueta frame_h`() {
        val b = ByteArray(29); b[0] = 0x85.toByte(); b[1] = 5; b[5] = 0x10; b[6] = 0x01; b[9] = 2; b[13] = 7; b[17] = 1; b[21] = 3; b[25] = 247.toByte(); b[27] = 12
        val s = EspStats.decode(b)!!
        assertEquals(5L, s.rxFrames); assertEquals(0x110L, s.rxBytes); assertEquals(2L, s.seqLost); assertEquals(7L, s.txFrames)
        assertEquals(1L, s.txFail); assertEquals(3L, s.qDrops); assertEquals(247, s.mtu); assertEquals(15.0, s.intervalMs, 1e-9)
        assertNull(EspStats.decode(b.copyOf(28))); b[0] = 0; assertNull(EspStats.decode(b))
    }

    @Test fun `las órdenes de control`() {
        assertArrayEquals(hex(1, 1), EchoProtocol.mode(true)); assertArrayEquals(hex(1, 0), EchoProtocol.mode(false))
        assertArrayEquals(hex(2), EchoProtocol.reset()); assertArrayEquals(hex(4), EchoProtocol.flowOff()); assertArrayEquals(hex(5), EchoProtocol.stats())
        assertArrayEquals(hex(3, 160, 20, 0), EchoProtocol.flowOn(160, 20)); assertArrayEquals(hex(3, 231, 0x2C, 0x01), EchoProtocol.flowOn(999, 300))
    }

    @Test fun `sin pérdidas mide el viaje de ida y vuelta y el caudal`() {
        repeat(100) { i ->
            now = 1_000_000L + i * 20_000L
            val out = meter.nextEco(160)
            assertEquals(173, out.size)
            now += 30_000 + (if (i % 2 == 0) 0 else 4_000)   // 30 ms y 34 ms
            meter.onFrame(esp(out, now - 15_000))
        }
        val r = meter.report()
        assertEquals(100, r.sent); assertEquals(100, r.received); assertEquals(0, r.lost); assertEquals(0.0, r.lossPercent, 1e-9)
        assertEquals(30_000L, r.rttMin); assertEquals(34_000L, r.rttMax); assertEquals(32_000L, r.rttAvg); assertEquals(30_000L, r.rttP50); assertEquals(34_000L, r.rttP95)
        // Las tramas se enviaron cada 20 ms y la placa las vio con 20 ms ± 4 ms: variación de subida de 4 ms.
        assertEquals(4_000.0, r.upJitter, 1.0)
        assertEquals(100 * 173L, r.sentBytes); assertEquals(100 * 173L, r.recvBytes)
        assertTrue("${r.upKbps}", r.upKbps in 60.0..80.0)   // 173 B cada 20 ms = 69 kb/s
        assertTrue(r.text().contains("perdidas 0"))
    }

    @Test fun `cuenta las tramas que no vuelven y las repetidas`() {
        for (i in 0 until 50) {
            now += 20_000; val out = meter.nextEco()
            if (i % 10 == 9) continue                        // la placa o el móvil la pierden
            now += 25_000; meter.onFrame(esp(out, now))
            if (i == 3) meter.onFrame(esp(out, now))          // repetida
        }
        meter.onFrame(ByteArray(5))                          // basura
        val r = meter.report(link = 2)
        assertEquals(50, r.sent); assertEquals(45, r.received); assertEquals(5, r.lost); assertEquals(10.0, r.lossPercent, 1e-9)
        assertEquals(1, r.duplicates); assertEquals(1, r.malformed); assertEquals(2, r.appDrops)
    }

    @Test fun `aguanta que el reloj de 32 bits dé la vuelta`() {
        now = EchoProtocol.MASK - 10_000          // 10 ms antes de dar la vuelta
        val out = meter.nextEco(); now += 25_000  // al volver el reloj ya pasó el cero
        val tApp = EchoFrame.decode(out)!!.tApp; assertTrue(tApp > EchoProtocol.MASK - 20_000)
        meter.onFrame(esp(out, now))
        assertEquals(25_000L, meter.report().rttMax)
    }

    @Test fun `en eco puro la placa devuelve los mismos bytes y aun así sale el tiempo de ida y vuelta`() {
        repeat(10) { i -> now = i * 20_000L; val out = meter.nextEco(); now += 40_000; meter.onFrame(esp(out, now, measure = false)) }
        val r = meter.report()
        assertEquals(10, r.received); assertEquals(40_000L, r.rttAvg); assertEquals(0.0, r.upJitter, 0.0); assertEquals(0, r.malformed)
    }

    @Test fun `el flujo de la placa cuenta huecos y variación de llegada`() {
        // La placa envía cada 20 ms; faltan las tramas 5 y 6; la 8 llega 6 ms tarde.
        for (seq in 0L..10L) {
            if (seq == 5L || seq == 6L) continue
            val arrive = seq * 20_000 + if (seq == 8L) 6_000 else 0
            meter.onFrame(EchoFrame(EchoProtocol.FLUJO, seq, 0, 500_000 + seq * 20_000, ByteArray(160)).encode(), at = arrive)
        }
        val r = meter.report()
        assertEquals(9, r.flowReceived); assertEquals(2L, r.flowLost); assertTrue(r.flowJitter > 0)
        assertEquals(0, r.received)   // el flujo no cuenta como eco
    }

    @Test fun `el flujo solo, sin un solo eco, da el caudal y no 0,0 kb por s`() {
        // Antes el tiempo solo contaba desde el primer eco enviado: con solo flujo salía 0,0 kb/s.
        for (seq in 0L until 100L) meter.onFrame(EchoFrame(EchoProtocol.FLUJO, seq, 0, seq * 20_000, ByteArray(160)).encode(), at = 5_000_000 + seq * 20_000)
        val r = meter.report()
        assertEquals(0, r.sent)
        assertEquals(99 * 20_000L, r.flowSpanUs)
        assertEquals(69.2, r.flowKbps, 0.1)            // 173 B cada 20 ms
        val t = r.text()
        assertTrue(t, "69.2 kb/s".replace('.', Regex("[.,]").find("%.1f".format(1.5))!!.value[0]) in t)
        assertFalse(t, "0,0 kb/s" in t || "0.0 kb/s" in t)
        assertFalse(t, "Caudal (con cabecera)" in t)   // la línea de eco no sale si no hubo eco
        meter.reset(); assertEquals(0.0, meter.report().flowKbps, 0.0)
        meter.onFrame(EchoFrame(EchoProtocol.FLUJO, 0, 0, 0, ByteArray(160)).encode(), at = 1); assertEquals(0.0, meter.report().flowKbps, 0.0)   // uno solo: sin intervalo
    }

    @Test fun `reset deja todo a cero`() {
        meter.nextEco(); meter.reset(); val r = meter.report()
        assertEquals(0, r.sent); assertEquals(0L, r.spanUs)
        assertEquals(0L, EchoFrame.decode(meter.nextEco())!!.seq)
    }
}
