package app.clawcharm.esp.domain

import app.clawcharm.FakeTimer
import app.clawcharm.esp.domain.OtaSender.Phase
import app.clawcharm.esp.domain.OtaSender.Why
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.esp.ports.EspLinkListener
import app.clawcharm.esp.ports.LinkState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** El firmware por Bluetooth y la prueba de identidad, contra una placa simulada que hace lo de esp/src/ota.cpp, ota_core.h y bond.cpp. */
class OtaTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    /** La misma cabecera que hace esp/host/ota_test.cpp. */
    private fun image(n: Int = 200_000, project: String = Firmware.PROJECT, version: String = "9.9", id: Int = 0xA0): ByteArray {
        val b = ByteArray(n) { (it * 31 + (it shr 8)).toByte() }; b.fill(0, 0, 288); b[0] = 0xE9.toByte(); b[12] = 9
        EchoProtocol.put(b, 32, 0xABCD5432L); version.toByteArray().copyInto(b, 48); project.toByteArray().copyInto(b, 80); for (i in 0 until 32) b[176 + i] = (id + i).toByte()
        return b
    }

    // ---- Protocolo: los mismos bytes que esp/host/ota_test.cpp ----
    @Test fun `los mensajes tienen los bytes que espera la placa`() {
        assertArrayEquals(bytes(0x31, 4, 3, 2, 1, 0xAA, 0xBB), OtaProtocol.data(ByteArray(0x01020306).also { it[0x01020304] = 0xAA.toByte(); it[0x01020305] = 0xBB.toByte() }, 0x01020304, 2))
        val s = OtaProtocol.start(0x01020304, ByteArray(32) { it.toByte() }); assertEquals(37, s.size); assertArrayEquals(bytes(0x30, 4, 3, 2, 1, 0, 1), s.copyOf(7))
        assertArrayEquals(bytes(0x35, 1, 2, 3, 4, 5, 6, 7, 8), OtaProtocol.confirm("0102030405060708".unhex()!!))
        assertEquals(OtaNote.Ack(OtaProtocol.LOW_BATTERY, 0x01020304), OtaNote.decode("b00404030201".unhex()!!))
        assertEquals(OtaNote.Info(true, 180, 87, true, "0102030405060708", 0x330000, "3.15.1-1"), OtaNote.decode("b101b400570101020304050607080000330033".plus("2e31352e312d31").unhex()!!))
        assertNull((OtaNote.decode("b1000000ff00010203040506070800003300".unhex()!!) as OtaNote.Info).battery)
        for (b in listOf("", "b004", "b101b40057", "85000000")) assertNull(OtaNote.decode(b.unhex()!!))
    }
    @Test fun `solo vale un firmware de esta placa`() {
        val f = Firmware.of(image())!!; assertEquals("9.9", f.version); assertEquals("a0a1a2a3a4a5a6a7", f.id); assertEquals(64, f.shaHex.length)
        assertNull(Firmware.of(image(project = "arduino-lib-builder"))); assertNull(Firmware.of(image(1000))); assertNull(Firmware.of(ByteArray(0)))
        assertNull(Firmware.of(image().also { it[12] = 0 })); assertNull(Firmware.of(ByteArray(0x10000) { -1 } + image()))   // el «factory» empieza por el cargador
    }
    @Test fun `el enlace lleva la suma, y sin ella no vale`() {
        val sha = "ab".repeat(32); val l = FirmwareLink.of(" http://192.0.2.1:18080/tok_en-1/firmware.bin#sha256=${sha.uppercase()} ")!!
        assertEquals("http://192.0.2.1:18080", l.base.toString()); assertEquals("/tok_en-1/firmware.bin", l.path); assertEquals(sha, l.sha)
        for (s in listOf("http://h/f.bin", "http://h/f.bin#sha256=abcd", "https://h/f.bin#sha256=$sha", "http://h#sha256=$sha", "ftp://h/f#sha256=$sha", "http://a@h/f#sha256=$sha", "hola", "", "http://h/f.bin#sha256=${"zz".repeat(32)}")) assertNull(s, FirmwareLink.of(s))
    }

    // ---- ¿Es mi placa? ----
    private val key = ByteArray(32) { it.toByte() }
    private val nonce = ByteArray(16) { (16 + it).toByte() }
    @Test fun `la cuenta es la misma que hace la placa`() = assertEquals("a18ac87d942ba1c9c08029aa8b7b5b93e61700fd4aa8741689e9e3a1e2ca1bff", BoardProof.of(key, nonce).hex())
    private class Peer(var key: ByteArray?, val taken: Boolean = true) { val got = ArrayList<Int>()
        fun answer(m: ByteArray): ByteArray { got += m[0].toInt(); return if (m[0].toInt() == 0x16) byteArrayOf(0x94.toByte()) + (key?.let { BoardProof.of(it, m.copyOfRange(1, 17)) } ?: ByteArray(0))
            else { val ok = key == null && taken; if (ok) key = m.copyOfRange(1, 33); byteArrayOf(0x95.toByte(), if (ok) 1 else 0) } } }
    private fun greet(p: Peer, fresh: Boolean): BoardHello.Result {
        val box = ArrayDeque<ByteArray>(); var n = 0; val h = BoardHello(key, fresh, { ByteArray(16) { (n + it).toByte() }.also { n++ } }) { box += it }
        h.start(); while (true) { val r = h.heard(p.answer(box.removeFirst())); if (r != BoardHello.Result.WAIT) return r }
    }
    @Test fun `mi placa pasa y otra no`() {
        assertEquals(BoardHello.Result.OK, greet(Peer(key), false)); assertEquals(BoardHello.Result.IMPOSTOR, greet(Peer(ByteArray(32)), false)); assertEquals(BoardHello.Result.IMPOSTOR, greet(Peer(null), false))
    }
    @Test fun `recién vinculada se le da la clave una vez`() {
        val p = Peer(null); assertEquals(BoardHello.Result.OK, greet(p, true)); assertEquals(listOf(0x16, 0x17, 0x16), p.got)
        assertEquals(BoardHello.Result.OK, greet(Peer(key), true))      // se cortó justo después de dársela
        assertEquals(BoardHello.Result.IMPOSTOR, greet(Peer(null, taken = false), true)); assertEquals(BoardHello.Result.IMPOSTOR, greet(Peer(ByteArray(32)), true))
    }
    @Test fun `una respuesta antigua no sirve para otra pregunta`() {
        var n = 0; val h = BoardHello(key, false, { ByteArray(16) { n.toByte() }.also { n++ } }) {}
        assertEquals(BoardHello.Result.IMPOSTOR, h.heard(byteArrayOf(0x94.toByte()) + BoardProof.of(key, ByteArray(0)))); h.start()
        assertEquals(BoardHello.Result.IMPOSTOR, h.heard(byteArrayOf(0x94.toByte()) + BoardProof.of(key, ByteArray(16) { 9 }))); assertEquals(BoardHello.Result.WAIT, h.heard(byteArrayOf(0x93.toByte(), 1)))
    }

    // ---- Envío ----
    /** La placa: dos firmwares, el de ahora y el que llega; confirma cada cuatro y guarda lo recibido aunque se corte el enlace. */
    private class Board(val t: FakeTimer) : EspLink {
        override val state get() = LinkState.READY; override val maxFrame = 244; override val dropped = 0; override var listener: EspLinkListener? = null; override val peer: String? = null
        override fun connect(known: String?, patient: Boolean) {}; override fun disconnect() {}; override fun send(frame: ByteArray) = false; override fun control(command: ByteArray) = false
        lateinit var to: OtaSender
        var on = true; var id = "00".repeat(8); var trial = false; var refuse = -1; var restarts = 0; var chunks = 0; var deaf = false; var applied = 0
        val lose = HashSet<Int>(); val spoil = HashSet<Int>(); val resumed = ArrayList<Int>()
        var size = 0; var sha = ByteArray(0); var got = ByteArrayOutputStream(); var since = 0; var gap = false; var whole = false
        private fun say(n: OtaNote) { val live = on; t.after(30) { if (live && on) to.heard(n) } }
        private fun ack(s: Int) = say(OtaNote.Ack(s, got.size()))
        fun info() = say(OtaNote.Info(trial, if (trial) 180 else 0, 80, false, id, 0x330000, "v"))
        override fun ota(message: ByteArray): Boolean {
            if (!on) return false
            if (deaf) return true
            when (message[0].toInt()) {
                0x34 -> info()
                0x30 -> { if (trial) { ack(OtaProtocol.ON_TRIAL); return true }; if (refuse >= 0) { ack(refuse); return true }
                    val s = message.copyOfRange(5, 37); if (!s.contentEquals(sha)) { sha = s; size = EchoProtocol.get(message, 1).toInt(); got.reset(); whole = false }
                    since = 0; gap = false; resumed += got.size(); ack(if (whole) OtaProtocol.CHECKED else OtaProtocol.GO) }
                0x31 -> { val k = chunks++; if (k in lose) return true
                    if (sha.isEmpty()) { ack(OtaProtocol.UNKNOWN); return true }
                    if (EchoProtocol.get(message, 1).toInt() != got.size()) { if (!gap) { gap = true; ack(OtaProtocol.GO) }; return true }
                    gap = false; if (k in spoil) message[20] = (message[20].toInt() xor 1).toByte()
                    got.write(message, 5, message.size - 5)
                    if (got.size() == size) { if (Firmware.sha256(got.toByteArray()).contentEquals(sha)) { whole = true; ack(OtaProtocol.CHECKED) } else { sha = ByteArray(0); ack(OtaProtocol.BAD_SHA) } }
                    else if (++since >= 4) { since = 0; ack(OtaProtocol.GO) } }
                0x32 -> if (whole) { applied++; ack(OtaProtocol.RESTARTING) } else ack(OtaProtocol.UNKNOWN)
                0x33 -> { sha = ByteArray(0); got.reset() }
                0x35 -> { if (trial && message.copyOfRange(1, 9).hex() == id) trial = false; info() }
            }
            return true
        }
        /** Reinicia con [with]; a prueba o no. */
        fun reboot(with: String, trying: Boolean) { restarts++; on = false; to.linked(null); sha = ByteArray(0); got.reset(); whole = false; t.run(3000); id = with; trial = trying; on = true; to.linked(this) }
    }
    private inner class Bench(start: String? = null) { val t = FakeTimer(); val b = Board(t); var kept = start; val f = Firmware.of(image())!!
        val s = OtaSender(t, start, { kept = it }).also { b.to = it } }

    @Test fun `se envía, se comprueba, reinicia, se confirma y se queda`() = with(Bench()) {
        s.linked(b); s.send(f); assertTrue(s.busy); t.run(60_000)
        assertArrayEquals(f.bytes, b.got.toByteArray()); assertEquals(1, b.applied); assertEquals(Phase.RESTARTING, s.phase); assertEquals(f.id, kept); assertEquals((f.bytes.size + 238) / 239, b.chunks)
        b.reboot(f.id, true); t.run(100); assertEquals(Phase.TRIAL, s.phase); assertEquals(180, s.left); t.run(10_000); assertEquals(170, s.left)
        s.confirm(); t.run(100); assertEquals(Phase.DONE, s.phase); assertNull(kept); assertFalse(b.trial)
    }
    @Test fun `si el nuevo no arranca y vuelve el de antes, se dice`() {
        with(Bench()) { s.linked(b); s.send(f); t.run(60_000); b.reboot("00".repeat(8), false); t.run(100); assertEquals(Phase.FAILED, s.phase); assertEquals(Why.WENT_BACK, s.why); assertNull(kept) }
        // Arranca, pero no se confirma a tiempo
        with(Bench()) { s.linked(b); s.send(f); t.run(60_000); b.reboot(f.id, true); t.run(181_000); assertEquals(0, s.left); b.reboot("00".repeat(8), false); t.run(100); assertEquals(Why.WENT_BACK, s.why) }
    }
    @Test fun `si se corta a mitad, sigue por donde iba`() = with(Bench()) {
        s.linked(b); s.send(f); t.run(400); val had = b.got.size(); assertTrue("$had", had in 1 until f.bytes.size)
        b.on = false; s.linked(null); assertTrue(s.busy); t.run(60_000); b.on = true; s.linked(b); t.run(60_000)
        assertEquals(listOf(0, had), b.resumed); assertEquals(Phase.RESTARTING, s.phase); assertArrayEquals(f.bytes, b.got.toByteArray())
    }
    @Test fun `un trozo perdido se recupera y uno estropeado no se instala`() {
        with(Bench()) { b.lose += 20; b.lose += 77; b.lose += (f.bytes.size - 1) / 239 + 2; s.linked(b); s.send(f); t.run(120_000); assertEquals(Phase.RESTARTING, s.phase); assertArrayEquals(f.bytes, b.got.toByteArray()) }
        with(Bench()) { b.spoil += 9; s.linked(b); s.send(f); t.run(60_000); assertEquals(Why.BAD_SHA, s.why); assertEquals(0, b.applied); assertNull(kept) }
    }
    @Test fun `la placa puede negarse, y se sabe por qué`() {
        for ((a, w) in listOf(OtaProtocol.LOW_BATTERY to Why.LOW_BATTERY, OtaProtocol.IN_CALL to Why.IN_CALL, OtaProtocol.BAD_SIZE to Why.TOO_BIG, OtaProtocol.NOT_OURS to Why.NOT_OURS, OtaProtocol.FLASH_ERROR to Why.FLASH))
            with(Bench()) { b.refuse = a; s.linked(b); s.send(f); t.run(1000); assertEquals(Phase.FAILED, s.phase); assertEquals(w, s.why); assertEquals(0, b.chunks) }
        with(Bench()) { b.deaf = true; s.linked(b); s.send(f); t.run(60_000); assertEquals(Why.NO_ANSWER, s.why) }
    }
    @Test fun `cancelar deja de mandar y se puede volver a empezar`() = with(Bench()) {
        s.linked(b); s.send(f); t.run(300); s.cancel(); val n = b.chunks; t.run(60_000); assertEquals(n, b.chunks); assertEquals(Why.CANCELLED, s.why)
        s.send(f); t.run(60_000); assertEquals(Phase.RESTARTING, s.phase)
    }
    @Test fun `si la app se cierra mientras la placa reinicia, al volver sabe qué esperar`() {
        val id = "a0a1a2a3a4a5a6a7"
        with(Bench(id)) { b.id = id; b.trial = true; s.linked(b); t.run(100); assertEquals(Phase.TRIAL, s.phase) }
        with(Bench(id)) { s.linked(b); t.run(100); assertEquals(Why.WENT_BACK, s.why) }
        with(Bench()) { b.trial = true; s.linked(b); t.run(100); assertEquals(Phase.TRIAL, s.phase); assertNotNull(kept) }   // ni lo recordaba: se puede confirmar igual
        with(Bench()) { s.linked(b); t.run(100); assertEquals(Phase.IDLE, s.phase); assertEquals("v", s.info!!.version) }
    }
    @Test fun `si se pierde el aviso de que reinicia, no se manda otra vez`() = with(Bench()) {
        s.linked(b); s.send(f); while (b.applied == 0) t.run(10); val n = b.chunks   // se va justo al recibir la orden
        b.reboot(f.id, true); t.run(5000); assertEquals(Phase.TRIAL, s.phase); assertEquals(n, b.chunks)
    }
}
