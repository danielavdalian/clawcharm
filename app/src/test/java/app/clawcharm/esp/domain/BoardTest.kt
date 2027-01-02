package app.clawcharm.esp.domain

import app.clawcharm.FakeTimer
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.esp.ports.EspLinkListener
import app.clawcharm.esp.ports.LinkState
import app.clawcharm.pets.domain.Mood
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** El botón, el volumen y la mascota en la placa, contra una placa simulada que hace lo de esp/src/pics.cpp y pic_core.h. */
class BoardTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    // ---- Protocolo: los mismos bytes que esp/host/pic_test.cpp ----
    @Test fun `las órdenes y los avisos tienen los bytes que espera la placa`() {
        assertArrayEquals(bytes(0x06, 7, 4, 3, 2, 1, 0xAA, 0xBB), EchoProtocol.image(7, ByteArray(0x01020306).also { it[0x01020304] = 0xAA.toByte(); it[0x01020305] = 0xBB.toByte() }, 0x01020304, 2))
        assertArrayEquals(bytes(0x15, 2, 9), EchoProtocol.call(BoardCall.ON, 9))
        assertArrayEquals(bytes(0x15, 5, 9), EchoProtocol.call(BoardCall.MOBILE, 9))
        assertArrayEquals(bytes(0x14), EchoProtocol.askVolume()); assertArrayEquals(bytes(0x14, 220), EchoProtocol.volume(220))
        assertArrayEquals(bytes(0x21, 5, 135, 120, 0xBE, 0xBA, 0xFE, 0xCA), EchoProtocol.imageStart(5, 135, 120, 0xCAFEBABE))
        val pet = EchoProtocol.pet(listOf(0x01020304L, 0, 0, 0, 0, 0xFFFFFFFFL)); assertEquals(25, pet.size); assertArrayEquals(bytes(0x20, 4, 3, 2, 1, 0), pet.copyOf(6)); assertEquals(-1, pet[24].toInt())
        assertEquals(BoardNote.Button(200, true), BoardNote.decode(bytes(0x90, 200, 1)))
        assertEquals(BoardNote.Image(3, 2, 0x01020304), BoardNote.decode(bytes(0x91, 3, 2, 4, 3, 2, 1)))
        assertEquals(BoardNote.Missing(0x12), BoardNote.decode(bytes(0x92, 0x12))); assertEquals(BoardNote.Volume(170), BoardNote.decode(bytes(0x93, 170)))
        for (b in listOf(bytes(), bytes(0x90, 1), bytes(0x91, 3, 2, 4), bytes(0x85, 0, 0))) assertNull(BoardNote.decode(b))
        assertEquals(listOf("NONE", "CALLING", "ON", "PHONE", "FAILED", "MOBILE"), BoardCall.entries.map { it.name })   // CallState en frame.h
        assertEquals(6, Mood.entries.size)
    }

    // ---- Botón ----
    @Test fun `el botón llama y cuelga, y las repeticiones no cuentan`() {
        val b = BoardButton()
        assertEquals(BoardButton.Act.CALL, b.pressed(7, true, on = false, asking = false)); assertEquals(7, b.seen)
        assertEquals(BoardButton.Act.NOTHING, b.pressed(7, true, on = true, asking = false))   // repetida: no cuelga ni llama otra vez
        assertEquals(BoardButton.Act.NOTHING, b.pressed(8, true, on = true, asking = false))   // quería llamar y ya hay llamada
        assertEquals(BoardButton.Act.HANG, b.pressed(9, false, on = true, asking = false))
        assertEquals(BoardButton.Act.NOTHING, b.pressed(10, false, on = false, asking = false)); assertEquals(10, b.seen)
        assertEquals(BoardButton.Act.NOTHING, b.pressed(11, true, on = false, asking = true)); assertEquals(BoardButton.Act.CANCEL, b.pressed(12, false, on = false, asking = true))
        b.fresh(); assertEquals(BoardButton.Act.CALL, b.pressed(12, true, on = false, asking = false))   // placa reiniciada: puede repetir número
    }
    @Test fun `la placa sabe cómo va la llamada`() {
        assertEquals(BoardCall.CALLING, BoardCall.of(on = true, ringing = true, asking = false, failed = true)); assertEquals(BoardCall.ON, BoardCall.of(true, false, true, false))
        assertEquals(BoardCall.PHONE, BoardCall.of(false, false, true, true)); assertEquals(BoardCall.FAILED, BoardCall.of(false, false, false, true)); assertEquals(BoardCall.NONE, BoardCall.of(false, true, false, false))
    }

    // ---- Volumen ----
    private inner class Loud(start: Int = 220, waiting: Boolean = false) {
        val t = FakeTimer(); var link = true; val sent = ArrayList<List<Int>>(); var kept = start to waiting; var told = 0
        val v = BoardVolume(t, start, waiting, { c -> if (link) sent += c.map { it.toInt() and 255 }; link }, { a, b -> kept = a to b }, { told++ })
    }
    @Test fun `al conectar se pregunta a la placa y vale lo que diga`() { val l = Loud(); l.v.linked(); assertEquals(listOf(listOf(0x14)), l.sent); l.v.heard(70); assertEquals(70, l.v.now); assertEquals(70 to false, l.kept); assertEquals(1, l.told) }
    @Test fun `al arrastrar se mandan pocos y siempre el último`() {
        val l = Loud(); for (x in 100..200) { l.v.set(x); l.t.run(3) }; l.t.run(200)
        assertTrue("${l.sent.size}", l.sent.size in 3..6); assertEquals(listOf(0x14, 200), l.sent.last())
        // Las respuestas atrasadas no mueven el deslizador hacia atrás
        l.sent.dropLast(1).forEach { l.v.heard(it[1]); assertEquals(200, l.v.now) }; l.v.heard(200); assertFalse(l.v.waiting); assertEquals(200 to false, l.kept)
    }
    @Test fun `el botón lateral de la placa se refleja en la app`() { val l = Loud(); l.v.linked(); l.v.heard(220); l.v.heard(255); assertEquals(255, l.v.now); l.v.heard(70); assertEquals(70, l.v.now) }
    @Test fun `lo elegido sin placa se aplica al conectar, y no lo pisa lo que ella tenía`() {
        val l = Loud(); l.link = false; l.v.set(120); assertEquals(120 to true, l.kept); assertTrue(l.sent.isEmpty())
        val again = Loud(120, true); again.v.linked(); assertEquals(listOf(listOf(0x14, 120)), again.sent); again.v.heard(120); assertFalse(again.v.waiting)
    }
    @Test fun `el volumen no se sale del margen`() { val l = Loud(); l.v.set(999); assertEquals(255, l.v.now); l.v.set(-5); assertEquals(0, l.v.now); assertEquals(255, Loud(400).v.now); assertEquals(220, BoardVolume.USUAL) }

    // ---- Imagen ----
    @Test fun `el fondo es justo el de la placa y los colores van en RGB565 little-endian`() {
        val p = PetPixels.shrink(intArrayOf(0, 0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt()), 2, 2, 2, 2)
        assertEquals(2, p.w); assertEquals(2, p.h); assertArrayEquals(bytes(0xA3, 0x18, 0x00, 0xF8, 0xE0, 0x07, 0x1F, 0x00), p.bytes)   // 0x18A3 = color565(24, 20, 30)
        assertEquals(0xD79F6583L, PetPicture(1, 1, bytes(0xA3, 0x18)).crc)
    }
    @Test fun `se reduce sin deformar y cabe en la pantalla`() {
        fun size(w: Int, h: Int) = PetPixels.shrink(IntArray(w * h) { 0xFF808080.toInt() }, w, h).let { Triple(it.w, it.h, it.bytes.size) }
        assertEquals(Triple(135, 120, 32400), size(432, 384)); assertEquals(Triple(135, 135, 36450), size(512, 512)); assertEquals(Triple(75, 150, 22500), size(256, 512)); assertEquals(Triple(135, 1, 270), size(1000, 3)); assertEquals(Triple(135, 67, 18090), size(20, 10))
        // Media de los puntos que tapa: un tablero blanco y negro sale gris liso
        val g = PetPixels.shrink(IntArray(270 * 270) { if ((it % 270 + it / 270) % 2 == 0) -1 else 0xFF000000.toInt() }, 270, 270)
        assertEquals(1, (0 until g.bytes.size step 2).map { g.bytes[it].toInt() and 255 or (g.bytes[it + 1].toInt() and 255 shl 8) }.distinct().size)
    }
    @Test fun `la misma imagen da siempre la misma suma, y otra no`() {
        fun p(c: Int) = PetPixels.shrink(IntArray(400) { c }, 20, 20).crc
        assertEquals(p(0xFFAABBCC.toInt()), p(0xFFAABBCC.toInt())); assertFalse(p(0xFFAABBCC.toInt()) == p(0xFF0000CC.toInt()))
    }

    // ---- Transferencia ----
    /** La placa: guarda por CRC, confirma cada seis, avisa una vez por hueco y no pierde lo recibido si se corta el enlace. */
    private class Board(val t: FakeTimer, override var maxFrame: Int = 244) : EspLink {
        val has = HashMap<Long, ByteArray>(); var map = emptyList<Long>(); var on = true; var deaf = false
        var starts = 0; var chunks = 0; var bytes = 0; val resumed = ArrayList<Int>(); lateinit var to: PetTransfer
        /** Trozos que se pierden o se estropean, por número de orden. */
        val lose = HashSet<Int>(); val spoil = HashSet<Int>()
        var open = 0L; var id = 0; var size = 0; var got = java.io.ByteArrayOutputStream(); var since = 0; var gap = false
        override val state get() = LinkState.READY; override val dropped = 0; override var listener: EspLinkListener? = null; override val peer: String? = null
        override fun connect(known: String?, patient: Boolean) {}; override fun disconnect() {}
        private fun say(n: BoardNote) { val live = on; t.after(30) { if (live && on) to.heard(n) } }
        override fun control(command: ByteArray): Boolean {
            if (!on) return false
            if (deaf) return true
            when (command[0].toInt()) {
                0x20 -> { map = (0..5).map { EchoProtocol.get(command, 1 + 4 * it) }; say(BoardNote.Missing(map.foldIndexed(0) { i, m, c -> if (c != 0L && c !in has) m or (1 shl i) else m })) }
                0x21 -> { starts++; val crc = EchoProtocol.get(command, 4); val n = command[1].toInt() and 255; val w = command[2].toInt() and 255; val hh = command[3].toInt() and 255
                    if (crc in has) { say(BoardNote.Image(n, BoardNote.DONE, w * hh * 2)); return true }
                    if (crc !in map) { say(BoardNote.Image(n, BoardNote.REFUSED, 0)); return true }
                    if (open != crc) { open = crc; size = w * hh * 2; got.reset() }
                    id = n; since = 0; gap = false; resumed += got.size(); say(BoardNote.Image(n, BoardNote.GO, got.size())) }
            }
            return true
        }
        override fun send(frame: ByteArray): Boolean {
            if (!on) return false
            val k = chunks++; bytes += frame.size; if (k in lose || deaf) return true
            val n = frame[1].toInt() and 255; if (open == 0L) { say(BoardNote.Image(n, BoardNote.UNKNOWN, 0)); return true }
            if (n != id) return true
            if (EchoProtocol.get(frame, 2).toInt() != got.size()) { if (!gap) { gap = true; say(BoardNote.Image(id, BoardNote.GO, got.size())) }; return true }
            gap = false; if (k in spoil) frame[10] = (frame[10].toInt() xor 1).toByte()
            got.write(frame, 6, frame.size - 6)
            if (got.size() == size) {
                val b = got.toByteArray(); got.reset()
                if (java.util.zip.CRC32().run { update(b); value } == open) { has[open] = b; open = 0; say(BoardNote.Image(id, BoardNote.DONE, size)) } else say(BoardNote.Image(id, BoardNote.BAD_CRC, 0))
            } else if (++since >= 6) { since = 0; say(BoardNote.Image(id, BoardNote.GO, got.size())) }
            return true
        }
    }
    private fun face(n: Int) = PetPixels.shrink(IntArray(432 * 384) { 0xFF000000.toInt() or (it * 31 * n and 0xFFFFFF) }, 432, 384)
    private val lobster by lazy { List(6) { face(it + 1) } }
    private inner class Bench { val t = FakeTimer(); var free = true; val b = Board(t); val x = PetTransfer(t, { free }).also { b.to = it }
        fun all(f: List<PetPicture?>) = f.filterNotNull().all { b.has[it.crc]?.contentEquals(it.bytes) == true } }

    @Test fun `la mascota llega entera y no se vuelve a mandar`() = with(Bench()) {
        x.linked(b); x.wear(lobster); t.run(60_000); assertTrue(all(lobster)); assertFalse(x.busy); assertEquals(6, b.starts)
        val n = b.chunks; x.wear(lobster.toList()); x.linked(null); x.linked(b); t.run(60_000); assertEquals(n, b.chunks); assertEquals(6, b.starts)
    }
    @Test fun `una mascota de una sola imagen se manda una vez, y cambiar una cara manda solo esa`() = with(Bench()) {
        val one = face(9); x.linked(b); x.wear(List(6) { one }); t.run(20_000); assertEquals(1, b.starts); assertTrue(all(listOf(one)))
        val talk = face(10); x.wear(List(6) { if (it == Mood.TALK.ordinal) talk else one }); t.run(20_000); assertEquals(2, b.starts); assertEquals(talk.crc, b.map[3]); assertTrue(all(listOf(talk)))
    }
    @Test fun `si se corta a mitad, sigue por donde iba`() = with(Bench()) {
        val one = face(3); x.linked(b); x.wear(List(6) { one }); t.run(200); val had = b.got.size(); assertTrue("$had", had in 1 until one.bytes.size)
        b.on = false; x.linked(null); t.run(5000); b.on = true; x.linked(b); t.run(20_000)
        assertTrue(all(listOf(one))); assertEquals(listOf(0, had), b.resumed)
    }
    @Test fun `un trozo perdido se recupera y uno estropeado se nota`() {
        with(Bench()) { val one = face(4); b.lose += 20; b.lose += 77; x.linked(b); x.wear(List(6) { one }); t.run(30_000); assertTrue(all(listOf(one))); assertTrue(b.resumed.size > 1) }
        with(Bench()) { val one = face(5); b.spoil += 9; x.linked(b); x.wear(List(6) { one }); t.run(30_000); assertTrue(all(listOf(one))); assertEquals(2, b.starts) }
    }
    @Test fun `durante una llamada no se manda nada y luego sigue`() = with(Bench()) {
        x.linked(b); x.wear(lobster); t.run(300); free = false; t.run(200); val n = b.chunks; t.run(60_000); assertEquals(n, b.chunks); free = true; t.run(60_000); assertTrue(all(lobster))
    }
    @Test fun `cambiar de mascota a mitad deja de mandar la anterior`() = with(Bench()) {
        val other = List(6) { face(20) }; x.linked(b); x.wear(lobster); t.run(150); x.wear(other); t.run(20_000); assertTrue(all(other)); assertTrue(b.has.size <= 2)
    }
    @Test fun `una placa con el firmware anterior no contesta y no se insiste sin parar`() = with(Bench()) {
        b.deaf = true; x.linked(b); x.wear(lobster); t.run(60_000); assertFalse(x.busy); assertEquals(0, b.chunks)
    }
    @Test fun `con un enlace estrecho no se intenta, y sin una cara se manda el resto`() {
        with(Bench()) { b.maxFrame = 20; x.linked(b); x.wear(lobster); t.run(5000); assertTrue(b.map.isEmpty()) }
        with(Bench()) { x.linked(b); x.wear(listOf(face(1)) + List(5) { null }); t.run(20_000); assertEquals(listOf(0L, 0L), b.map.drop(4)); assertEquals(1, b.has.size) }
    }
}
