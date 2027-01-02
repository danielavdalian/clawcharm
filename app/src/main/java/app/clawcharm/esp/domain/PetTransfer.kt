package app.clawcharm.esp.domain

import app.clawcharm.esp.ports.EspLink
import app.clawcharm.shared.time.Timer

/**
 * Lleva la mascota puesta a la placa (docs/esp-voz.md §7). Primero le dice qué imagen usa cada estado, por su CRC; la placa contesta
 * cuáles le faltan y solo esas se mandan, en trozos, con confirmación cada pocos. Si el enlace se corta, la misma imagen sigue por donde
 * iba: siempre se empieza preguntando a la placa cuánto tiene. Mientras [free] sea falso (hay una llamada o una medida) no se manda nada.
 * Todo en el hilo del [timer].
 */
class PetTransfer(private val timer: Timer, private val free: () -> Boolean, private val changed: () -> Unit = {}) {
    private var link: EspLink? = null
    /** Una por estado, en el orden de `Mood`; null, esa no la hay. */
    private var faces: List<PetPicture?> = emptyList()
    private val queue = ArrayDeque<PetPicture>()
    private var now: PetPicture? = null
    private var id = 0
    private var acked = 0; private var sent = 0
    /** Se ha preguntado por dónde va y aún no ha contestado. */
    private var starting = false
    /** Se le ha dicho la mascota y aún no ha contestado qué le falta. */
    private var offering = false
    private var tries = 0; private var rounds = 0
    val busy get() = offering || now != null
    private val watch = Runnable { stuck() }
    private val again = Runnable { offer() }

    /** Enlace listo, o null si se ha perdido. */
    fun linked(l: EspLink?) { halt(); link = l; rounds = 0; if (l != null) offer() }

    /** La mascota ha cambiado (o se ha puesto por primera vez). Si es la misma, nada. */
    fun wear(f: List<PetPicture?>) {
        if (f.map { it?.crc } == faces.map { it?.crc }) return
        faces = f; halt(); rounds = 0; offer()
    }

    private fun halt() { timer.cancel(watch); timer.cancel(again); queue.clear(); now = null; starting = false; offering = false; tries = 0; changed() }

    private fun offer() {
        val l = link ?: return
        if (faces.isEmpty() || l.maxFrame < MIN_FRAME) return
        timer.cancel(again)
        if (!free()) { timer.after(WAIT, again); return }
        offering = true; l.control(EchoProtocol.pet(faces.map { it?.crc ?: 0 })); arm(); changed()
    }

    fun heard(n: BoardNote) { when (n) { is BoardNote.Missing -> missing(n.mask); is BoardNote.Image -> image(n); else -> {} } }

    private fun missing(mask: Int) {
        if (!offering) return
        offering = false; tries = 0; timer.cancel(watch); queue.clear()
        faces.filterIndexed { m, _ -> mask shr m and 1 == 1 }.filterNotNull().distinctBy { it.crc }.forEach(queue::addLast)
        // Ya lo tiene todo. Si tras varias vueltas le sigue faltando algo, es que no le cabe: no se insiste hasta el próximo cambio o enlace.
        if (queue.isEmpty() || rounds >= 3) { queue.clear(); changed(); return }
        rounds++; next()
    }

    private fun next() { now = queue.removeFirstOrNull(); tries = 0; acked = 0; sent = 0; if (now == null) offer() /* se confirma que no falta nada */ else start() }
    private fun start() {
        val l = link ?: return; val p = now ?: return
        if (!free()) { starting = false; arm(); return }
        id = id % 255 + 1; starting = true; l.control(EchoProtocol.imageStart(id, p.w, p.h, p.crc)); arm()
    }

    private fun image(a: BoardNote.Image) {
        val p = now ?: return
        if (a.id != id) return
        when (a.status) {
            BoardNote.GO -> {
                if (a.next > p.bytes.size) return
                if (a.next > acked) tries = 0
                acked = a.next; if (starting) { starting = false; sent = acked }
                if (sent < acked) sent = acked
                arm(); pump()
            }
            BoardNote.DONE, BoardNote.REFUSED -> next()
            BoardNote.BAD_CRC -> { acked = 0; if (++tries > TRIES) giveUp() else start() }
            BoardNote.UNKNOWN -> if (!starting) { acked = 0; if (++tries > TRIES) giveUp() else start() }
        }
    }

    private fun pump() {
        val l = link ?: return; val p = now ?: return
        if (starting || !free()) return
        val k = minOf(l.maxFrame, 244) - EchoProtocol.IMG_HEADER
        while (sent < p.bytes.size && sent - acked < WINDOW * k) {
            val n = minOf(k, p.bytes.size - sent)
            if (!l.send(EchoProtocol.image(id, p.bytes, sent, n))) break   // cola llena: lo recoge [stuck]
            sent += n
        }
    }

    private fun arm() { timer.cancel(watch); timer.after(QUIET, watch) }
    /** Un rato sin noticias: hay una llamada, se perdió algo o la placa no entiende esto (firmware anterior). */
    private fun stuck() {
        if (link == null) return
        if (!free()) { arm(); return }
        if (++tries > TRIES) { giveUp(); return }
        if (offering) offer() else if (now != null) start()
    }
    private fun giveUp() { halt(); timer.after(REST, again) }

    companion object {
        /** Trozos en vuelo. La placa confirma cada 6 y en su cola caben 24. */
        const val WINDOW = 12
        private const val TRIES = 5; private const val MIN_FRAME = 64
        private const val QUIET = 1500L; private const val WAIT = 2000L; private const val REST = 5 * 60_000L
    }
}
