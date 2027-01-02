package app.clawcharm.esp.domain

import app.clawcharm.shared.time.Timer

/**
 * El volumen del altavoz de la placa. Manda la placa, que lo guarda: al conectar se le pregunta y, si alguien toca su botón lateral,
 * lo cuenta. Lo que elijas sin la placa delante se queda en espera y se aplica al conectar.
 * [send]: una orden de control; falso si no hay enlace. [keep]: recordarlo en el móvil, con si falta por aplicar.
 */
class BoardVolume(private val timer: Timer, start: Int, waiting: Boolean, private val send: (ByteArray) -> Boolean, private val keep: (v: Int, waiting: Boolean) -> Unit, private val changed: () -> Unit) {
    var now = start.coerceIn(0, MAX); private set
    /** Elegido en la app y aún sin llegar a la placa. */
    var waiting = waiting; private set
    private var sentAt = -GAP
    private var due = false
    /** Órdenes que la placa aún no ha contestado: mientras falte alguna, lo que diga es de antes. */
    private var open = 0
    private val later = Runnable { due = false; push() }

    /** Al arrastrar llegan muchos: se manda uno cada [GAP] ms y siempre el último. */
    fun set(v: Int) { now = v.coerceIn(0, MAX); waiting = true; keep(now, true); if (!due) push() }
    private fun push() {
        val left = sentAt + GAP - timer.now
        if (left > 0) { due = true; timer.after(left, later); return }
        if (send(EchoProtocol.volume(now))) { sentAt = timer.now; open++ }
    }
    fun linked() { open = 0; if (waiting) push() else if (send(EchoProtocol.askVolume())) open++ }
    fun lost() { open = 0; due = false; timer.cancel(later) }
    /** Lo que dice la placa: la respuesta a una orden o el botón lateral. */
    fun heard(v: Int) {
        if (open > 0) open--
        if (open > 0 || due) return
        now = v; waiting = false; keep(v, false); changed()
    }

    companion object {
        /** Con la ganancia de la placa (SPK_MAGNIFICATION 8) el máximo no recorta: esp/src/voice_core.h, MAX_VOLUME. */
        const val MAX = 255; const val USUAL = 220
        private const val GAP = 80L
    }
}
