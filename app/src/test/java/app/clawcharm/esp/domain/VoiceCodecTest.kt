package app.clawcharm.esp.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class VoiceCodecTest {
    private fun le(v: IntArray) = ByteArray(v.size * 2) { (v[it / 2] shr (8 * (it % 2))).toByte() }
    private fun sine(f: Double, rate: Int, n: Int, amp: Double = 12000.0) = IntArray(n) { (amp * sin(2 * PI * f * it / rate)).toInt() }
    private fun rms(ulaw: ByteArray, from: Int) = sqrt((from until ulaw.size).sumOf { val v = Ulaw.decode(ulaw[it]).toDouble(); v * v } / (ulaw.size - from))

    @Test fun `mu-law coincide con los vectores de esp host voice_test`() {
        // Los mismos valores están en esp/host/voice_test.cpp: si el códec de la placa y el de la app se separan, una de las dos pruebas falla.
        assertEquals(0xFF.toByte(), Ulaw.encode(0)); assertEquals(0, Ulaw.decode(0xFF.toByte()))
        assertEquals(0xCE.toByte(), Ulaw.encode(1000)); assertEquals(0x4E.toByte(), Ulaw.encode(-1000))
        assertEquals(0x80.toByte(), Ulaw.encode(32767)); assertEquals(0x00.toByte(), Ulaw.encode(-32768))
        assertEquals(988, Ulaw.decode(0xCE.toByte())); assertEquals(-988, Ulaw.decode(0x4E.toByte())); assertEquals(32124, Ulaw.decode(0x80.toByte()))
    }

    @Test fun `mu-law ida y vuelta pierde poco`() {
        for (v in -32768..32767 step 7) {
            val d = Ulaw.decode(Ulaw.encode(v)); val clipped = v.coerceIn(-32124, 32124)
            assertTrue("$v -> $d", abs(d - clipped) <= maxOf(40, abs(v) / 24))
        }
    }

    @Test fun `24 kHz a 8 kHz deja pasar 1 kHz, quita 6 kHz y da un tercio de muestras`() {
        val keep = Down8k(24000).run(le(sine(1000.0, 24000, 24000)))
        assertEquals(8000.0, keep.size.toDouble(), 10.0)
        assertEquals(8485.0, rms(keep, 200), 500.0)                   // 12000 / raíz de 2
        val cut = Down8k(24000).run(le(sine(6000.0, 24000, 24000)))
        assertTrue("${rms(cut, 200)}", rms(cut, 200) < 400)           // más de 20 dB menos
    }

    @Test fun `a trozos suena igual que de golpe y 16 kHz y 8 kHz tambien valen`() {
        val x = le(sine(700.0, 24000, 4800)); val whole = Down8k(24000).run(x)
        val d = Down8k(24000); val parts = d.run(x.copyOfRange(0, 1000)) + d.run(x.copyOfRange(1000, 3000)) + d.run(x.copyOfRange(3000, x.size))
        assertArrayEquals(whole, parts)
        assertEquals(1600.0, Down8k(8000).run(le(sine(500.0, 8000, 1600))).size.toDouble(), 10.0)
        assertEquals(800.0, Down8k(16000).run(le(sine(500.0, 16000, 1600))).size.toDouble(), 10.0)
        assertEquals(0, Down8k(24000).run(ByteArray(0)).size)
    }

    @Test fun `de 8 kHz a 16 kHz duplica las muestras`() {
        val u = ByteArray(160) { Ulaw.encode(1000) }
        val o = Up16k().run(u)
        assertEquals(320, o.size); assertEquals(988, o[319].toInt()); assertEquals(988, o[320 - 2].toInt())
    }

    private fun mic(seq: Long, fill: Byte = Ulaw.encode(2000)) = EchoFrame(EchoProtocol.MIC, seq, 0, 0, ByteArray(160) { fill }).encode()

    @Test fun `las tramas del micro salen de 320 muestras a 16 kHz`() {
        val got = ArrayList<ShortArray>(); val feed = MicFeed { got += it }
        for (i in 0L until 5L) feed.onFrame(mic(i))
        assertEquals(5, got.size); assertTrue(got.all { it.size == 320 })
        assertEquals(5, feed.frames); assertEquals(0L, feed.lost)
        feed.onFrame(EchoFrame(EchoProtocol.ECO, 9, 0, 0, ByteArray(160)).encode()); feed.onFrame(ByteArray(4))   // ni eco ni basura cuentan
        assertEquals(5, got.size)
    }

    @Test fun `si falta una trama del micro se rellena con silencio y se cuenta`() {
        val got = ArrayList<ShortArray>(); val feed = MicFeed { got += it }
        feed.onFrame(mic(0)); feed.onFrame(mic(3))                  // faltan 1 y 2
        assertEquals(4, got.size); assertEquals(2L, feed.lost)
        assertTrue(got[1].drop(1).all { it.toInt() == 0 } && got[2].all { it.toInt() == 0 })   // la primera muestra baja suave desde la voz anterior
        feed.onFrame(mic(2))                                        // atrasada: se ignora
        assertEquals(4, got.size)
    }

    @Test fun `las tramas de silencio del semiduplex se cuentan aparte y siguen dando tiempo`() {
        val got = ArrayList<ShortArray>(); val feed = MicFeed { got += it }
        feed.onFrame(mic(0)); feed.onFrame(mic(1, Ulaw.SILENCE)); feed.onFrame(mic(2, Ulaw.SILENCE))
        assertEquals(3, got.size); assertEquals(2, feed.silent)
    }

    // ---- Ritmo de la línea ----
    private var seq = 0L
    private fun ulaw(ms: Int) = ByteArray(160 * ms / 20) { Ulaw.encode(3000) }
    private fun pacer() = LinePacer { seq++ }
    /** Lo que hace el hilo: pide trabajo al ritmo de [step] ms durante [span] ms y apunta qué se mandó y cuándo. */
    private fun run(p: LinePacer, from: Long, span: Long, step: Long = 1, log: MutableList<Triple<Long, String, Boolean>> = ArrayList()): MutableList<Triple<Long, String, Boolean>> {
        var t = from
        while (t < from + span) {
            when (val s = p.poll(t)) {
                is LinePacer.Step.Send -> { if (s.frame.isNotEmpty()) log += Triple(t, s.started ?: "", s.written) else log += Triple(t, "vacía:" + (s.started ?: ""), s.written); continue }
                is LinePacer.Step.Sleep -> t += maxOf(step, 1)
                LinePacer.Step.Drained -> { log += Triple(t, "drenada", false); t += step }
                LinePacer.Step.Idle -> t += step
            }
        }
        return log
    }

    @Test fun `la voz sale con 100 ms de adelanto y luego una trama cada 20 ms`() {
        val p = pacer(); p.add("hola", ulaw(1000))      // 50 tramas
        val log = run(p, 10_000, 3_000)
        val sends = log.filter { it.second != "drenada" }
        assertEquals(50, sends.size)
        assertEquals(5, sends.count { it.first == 10_000L })             // el colchón de 5 tramas sale de golpe
        assertEquals("hola", sends[0].second); assertTrue(sends.last().third && !sends.first().third)
        assertEquals(10_000L + 45 * 20, sends.last().first)              // la trama 50 sale 100 ms antes de sonar
        val drained = log.single { it.second == "drenada" }.first
        assertTrue("$drained", drained in 10_000L + 1000 + 40..10_000L + 1000 + 120)   // tras sonar la última
    }

    @Test fun `aheadMs cuenta lo pendiente y lo que falta por sonar`() {
        val p = pacer(); p.add("a", ulaw(1000))
        assertEquals(1000L, p.aheadMs(0))
        run(p, 0, 400)
        val a = p.aheadMs(400); assertTrue("$a", a in 600L..800L)
        p.kill(); assertEquals(0L, p.aheadMs(400))
    }

    @Test fun `kill vacia y la siguiente frase empieza de nuevo con su colchon`() {
        val p = pacer(); p.add("a", ulaw(1000)); run(p, 0, 300)
        p.kill(); p.add("b", ulaw(200))
        val log = run(p, 5_000, 200)
        assertEquals(5, log.count { it.first == 5_000L }); assertEquals("b", log.first().second)
    }

    @Test fun `en pausa no manda nada y al seguir reempieza el colchon`() {
        val p = pacer(); p.add("a", ulaw(1000)); val l1 = run(p, 0, 100)
        p.hold(true); val l2 = run(p, 100, 2_000)
        assertTrue(l2.none { it.second != "drenada" })
        assertTrue(l2.none { it.second == "drenada" })                   // tampoco da por acabada la frase
        p.hold(false); val l3 = run(p, 2_100, 200)
        assertEquals(5, l3.count { it.first == 2_100L }); assertTrue(l1.isNotEmpty())
    }

    @Test fun `dos frases seguidas llevan su texto y el contador de tramas no se repite`() {
        val p = pacer(); p.add("uno", ulaw(100)); p.add("dos", ulaw(100))
        val seqs = ArrayList<Long>(); var t = 0L; val names = ArrayList<String?>()
        while (t < 1_000) when (val s = p.poll(t)) { is LinePacer.Step.Send -> { seqs += EchoFrame.decode(s.frame)!!.seq; names += s.started }; is LinePacer.Step.Sleep -> t += 5; else -> t += 5 }
        assertEquals((0L until 10L).toList(), seqs)
        assertEquals(listOf("uno", "dos"), names.filterNotNull()); assertNotNull(names[0]); assertNotNull(names[5])
    }

    @Test fun `un tono no manda las tramas en silencio pero sigue el tiempo`() {
        val p = pacer()
        val tone = ByteArray(160 * 10) { i -> if (i < 160 * 2) Ulaw.encode(3000) else Ulaw.SILENCE }   // 2 tramas de pitido y 8 de silencio
        p.add("", tone, skipSilence = true)
        val log = run(p, 0, 1_000)
        assertEquals(2, log.count { it.second == "" && it.first >= 0 && !it.second.startsWith("vacía") })
        assertTrue(log.any { it.third })                                  // se da por escrita la frase entera
    }

    @Test fun `la trama de voz es un SPK de 173 bytes con el contador de la app`() {
        seq = 41; val p = pacer(); p.add("x", ulaw(20))
        val s = p.poll(0) as LinePacer.Step.Send
        assertEquals(173, s.frame.size); assertEquals(EchoProtocol.SPK, s.frame[0].toInt()); assertEquals(41L, EchoFrame.decode(s.frame)!!.seq)
        assertFalse(s.frame.drop(13).all { it == Ulaw.SILENCE })
    }

    @Test fun `las ordenes de voz coinciden con frame_h`() {
        assertArrayEquals(byteArrayOf(0x18, 1, 21), EchoProtocol.session(true, 21)); assertArrayEquals(byteArrayOf(0x18, 0, 21), EchoProtocol.session(false, 21))
        assertArrayEquals(byteArrayOf(0x11, 3, 2), EchoProtocol.pet(3, EchoProtocol.PET_RINGING)); assertArrayEquals(byteArrayOf(0x11, 5, 0), EchoProtocol.pet(99, 0))
        assertArrayEquals(byteArrayOf(0x12), EchoProtocol.flush()); assertArrayEquals(byteArrayOf(0x13, 1), EchoProtocol.pause(true))
        assertArrayEquals(byteArrayOf(0x14, 0xFF.toByte()), EchoProtocol.volume(999))
        assertEquals(4, EchoProtocol.MIC); assertEquals(5, EchoProtocol.SPK)
        // Lo que la placa entiende como estado del Pet es el orden de los Mood de la app.
        assertEquals(listOf("IDLE", "THINK", "WORK", "TALK", "ERR", "OFF"), app.clawcharm.pets.domain.Mood.values().map { it.name })
    }
}
