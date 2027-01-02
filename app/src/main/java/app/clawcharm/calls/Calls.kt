package app.clawcharm.calls

import app.clawcharm.calls.domain.Call
import app.clawcharm.calls.domain.CallEngine
import app.clawcharm.calls.domain.FastVoice
import app.clawcharm.shared.time.Timer

/** La llamada que hay ahora, si la hay: empezarla, silenciarla y colgarla. */
class Calls(
    private val engine: CallEngine, private val fast: FastVoice, private val timer: Timer,
    /** Va a empezar. */
    private val before: () -> Unit,
    /** Abre las conexiones que ahora hacen falta. */
    private val link: () -> Unit,
    /** Ya ha empezado. */
    private val began: () -> Unit,
    /** Has colgado. [time]: lo que ha durado. [transcript]: solo lo hablado en esta llamada. */
    private val hung: (time: String, transcript: String) -> Unit,
    /** Ha acabado; [why]: el motivo, si no la has colgado tú. */
    private val ended: (why: String?) -> Unit,
    private val changed: () -> Unit,
) {
    var now: Call? = null; private set
    val on get() = now != null
    val clock get() = now?.clock(timer.now).orEmpty()

    fun start(reason: String? = null) {
        if (on) return
        before()
        val c = Call(reason, timer.now); now = c
        link()
        fast.start(reason); engine.start(c); began(); changed()
    }
    fun toggleMute() { now?.let { it.muted = !it.muted; engine.muteChanged(); changed() } }
    fun end(why: String? = null) { val c = now ?: return; engine.stop(); hung(c.clock(timer.now), fast.transcript()); fast.stop(); now = null; ended(why); changed() }

    /** Algo que contar mientras no haya nada más importante; vacío, quita lo que dijera la voz rápida. */
    fun tell(s: String) { now?.let { if (s.isNotEmpty() || it.noteBy == FAST) { it.note = s; it.noteBy = FAST; changed() } } }
    private companion object { const val FAST = "ligera" }
}
