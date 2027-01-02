package app.clawcharm.esp.domain

import app.clawcharm.esp.ports.EspLink
import app.clawcharm.shared.time.Timer

/**
 * Lleva un firmware nuevo a la placa (docs/esp-voz.md §8): lo manda a trozos con confirmación cada pocos, sigue por donde iba si se corta el
 * enlace, pide el cambio cuando la placa dice que está entero y comprobado, y al volver mira si de verdad arrancó el nuevo. Ese queda a prueba
 * hasta [confirm]. Lo que haga falta recordar si la app se cierra a mitad lo guarda [keep] y vuelve en [expected]. Todo en el hilo del [timer].
 */
class OtaSender(private val timer: Timer, private var expected: String?, private val keep: (String?) -> Unit, private val changed: () -> Unit = {}) {
    enum class Phase { IDLE, SENDING, CHECKING, RESTARTING, TRIAL, DONE, FAILED }
    enum class Why { NONE, NO_ANSWER, BAD_SHA, TOO_BIG, LOW_BATTERY, IN_CALL, NOT_OURS, FLASH, ON_TRIAL, WENT_BACK, CANCELLED }

    var phase = if (expected != null) Phase.RESTARTING else Phase.IDLE; private set
    var why = Why.NONE; private set
    /** Lo último que la placa contó de sí misma; null si aún no se sabe. */
    var info: OtaNote.Info? = null; private set
    private var link: EspLink? = null
    private var image: Firmware? = null
    private var acked = 0; private var sent = 0
    /** Se ha preguntado por dónde va y aún no ha contestado. */
    private var starting = false
    private var tries = 0
    private var trialEnds = 0L
    val busy get() = phase == Phase.SENDING || phase == Phase.CHECKING
    val percent get() = image?.let { (acked * 100L / it.bytes.size).toInt() } ?: 0
    /** Lo que queda para confirmar, en segundos. */
    val left get() = if (phase == Phase.TRIAL) ((trialEnds - timer.now + 999) / 1000).coerceAtLeast(0).toInt() else 0
    private val watch = Runnable { stuck() }

    /** Enlace listo, o null si se ha perdido. */
    fun linked(l: EspLink?) {
        timer.cancel(watch); link = l; starting = false; tries = 0
        if (l == null) { info = null; changed(); return }
        l.ota(OtaProtocol.ask())
        if (busy) start()
        changed()
    }

    /** Empieza (o sigue, si es el mismo y se quedó a medias). */
    fun send(f: Firmware) {
        if (busy || phase == Phase.TRIAL || phase == Phase.RESTARTING) return
        image = f; acked = 0; sent = 0; tries = 0; why = Why.NONE; remember(null); phase = Phase.SENDING; start(); changed()
    }
    fun cancel() { if (!busy) return; link?.ota(OtaProtocol.cancel()); fail(Why.CANCELLED) }
    /** El firmware nuevo va bien: se queda. */
    fun confirm() { val i = info ?: return; if (phase == Phase.TRIAL) i.id.unhex()?.let { link?.ota(OtaProtocol.confirm(it)) } }
    /** No va bien: la placa reinicia con el anterior. */
    fun goBack() { if (phase == Phase.TRIAL) link?.ota(OtaProtocol.goBack()) }

    fun heard(n: OtaNote) { when (n) { is OtaNote.Info -> told(n); is OtaNote.Ack -> ack(n) } }

    private fun told(i: OtaNote.Info) {
        info = i
        val want = expected
        when {
            // A prueba, aunque esta app no lo recuerde: si nadie lo confirma, vuelve al anterior.
            i.trial -> { trialEnds = timer.now + i.left * 1000L; if (want != i.id) remember(i.id); why = Why.NONE; phase = Phase.TRIAL }
            want == null -> if (phase == Phase.TRIAL || phase == Phase.RESTARTING) phase = Phase.IDLE
            want == i.id -> { remember(null); phase = Phase.DONE }
            // Ha vuelto con otro que no es el que mandamos: no arrancó bien o no se confirmó a tiempo.
            phase == Phase.RESTARTING || phase == Phase.TRIAL -> fail(Why.WENT_BACK)
        }
        changed()
    }

    private fun start() { val l = link ?: return; val f = image ?: return; starting = true; l.ota(OtaProtocol.start(f.bytes.size, f.sha)); arm() }

    private fun ack(a: OtaNote.Ack) {
        val f = image ?: return
        if (!busy) return
        when (a.status) {
            OtaProtocol.GO -> {
                if (a.next > f.bytes.size || a.next < 0) return
                if (starting) { starting = false; acked = a.next; sent = a.next; phase = Phase.SENDING }
                // Una confirmación que no avanza avisa de un hueco: la placa descarta lo que siga, hay que volver ahí.
                else if (a.next > acked) { tries = 0; acked = a.next; if (sent < acked) sent = acked }
                else if (a.next == acked) sent = acked
                arm(); pump(); changed()
            }
            // Entera y releída de la flash. Se apunta antes de pedir el cambio: si la app se cierra ahora, al volver sabe qué esperar.
            OtaProtocol.CHECKED -> { acked = f.bytes.size; phase = Phase.CHECKING; starting = false; remember(f.id); link?.ota(OtaProtocol.apply()); arm(); changed() }
            OtaProtocol.RESTARTING -> { timer.cancel(watch); image = null; phase = Phase.RESTARTING; changed() }
            OtaProtocol.UNKNOWN -> if (!starting) again()
            OtaProtocol.BAD_SHA -> fail(Why.BAD_SHA)
            OtaProtocol.BAD_SIZE -> fail(Why.TOO_BIG)
            OtaProtocol.LOW_BATTERY -> fail(Why.LOW_BATTERY)
            OtaProtocol.IN_CALL -> fail(Why.IN_CALL)
            OtaProtocol.NOT_OURS -> fail(Why.NOT_OURS)
            OtaProtocol.ON_TRIAL -> { fail(Why.ON_TRIAL); link?.ota(OtaProtocol.ask()) }
            else -> fail(Why.FLASH)
        }
    }

    private fun pump() {
        val l = link ?: return; val f = image ?: return
        if (starting) return
        val k = minOf(l.maxFrame, 244) - OtaProtocol.DATA_HEADER
        if (k <= 0) return
        while (sent < f.bytes.size && sent - acked < WINDOW * k) {
            val n = minOf(k, f.bytes.size - sent)
            if (!l.ota(OtaProtocol.data(f.bytes, sent, n))) break   // cola llena: lo recoge [stuck]
            sent += n
        }
        if (sent == f.bytes.size) phase = Phase.CHECKING
    }

    private fun arm() { timer.cancel(watch); timer.after(QUIET, watch) }
    private fun stuck() { if (link != null && busy) again() }
    private fun again() { if (++tries > TRIES) fail(Why.NO_ANSWER) else start() }
    private fun fail(w: Why) { timer.cancel(watch); image = null; starting = false; remember(null); why = w; phase = Phase.FAILED; changed() }
    private fun remember(id: String?) { if (id != expected) { expected = id; keep(id) } }

    companion object {
        /** Trozos en vuelo. La placa confirma cada 4 y en su cola caben 24. */
        const val WINDOW = 16
        private const val TRIES = 5
        /** Comprobar la imagen entera le lleva un rato a la placa. */
        private const val QUIET = 5000L
    }
}
