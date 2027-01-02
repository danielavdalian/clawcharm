package app.clawcharm.calls

import app.clawcharm.calls.domain.Call
import app.clawcharm.calls.domain.CallEngine
import app.clawcharm.calls.domain.FastVoice
import app.clawcharm.calls.domain.Line
import app.clawcharm.shared.time.Timer

/** La llamada que hay ahora, si la hay: empezarla, silenciarla y colgarla. */
class Calls(
    private val engine: CallEngine, private val fast: FastVoice, private val timer: Timer,
    /** Lo último que hablaste con tu agente. */
    private val recent: () -> List<Line>,
    /** Va a empezar. */
    private val before: () -> Unit,
    /** Abre las conexiones que ahora hacen falta. */
    private val link: () -> Unit,
    /** Ya ha empezado. */
    private val began: () -> Unit,
    /** Has colgado. [time]: lo que ha durado. [untold]: lo hablado que tu agente no ha oído. */
    private val hung: (time: String, untold: String) -> Unit,
    /** Ha acabado; [why]: el motivo, si no la has colgado tú. */
    private val ended: (why: String?) -> Unit,
    private val changed: () -> Unit,
) {
    var now: Call? = null; private set
    val on get() = now != null
    val onBoard get() = now?.allowPhoneEars == false
    fun endPhone() { if (!onBoard) end() }
    val clock get() = now?.clock(timer.now).orEmpty()

    fun start(reason: String? = null, boardOnly: Boolean = false) {
        if (on) return
        before()
        val c = Call(reason, timer.now, allowPhoneEars = !boardOnly); now = c
        link()
        // Una llamada tuya empieza de cero: lo que se habló en el chat lo sabe tu agente, y la voz rápida se lo pregunta. Si te llama él, es por algo de lo que estabais hablando.
        fast.start(reason, if (boardOnly || reason.isNullOrBlank()) emptyList() else recent(), direct = boardOnly); engine.start(c); began(); changed()
    }
    fun toggleMute() { now?.let { it.muted = !it.muted; engine.muteChanged(); changed() } }
    fun end(why: String? = null) { val c = now ?: return; engine.stop(); hung(c.clock(timer.now), fast.untold()); fast.stop(); now = null; ended(why); changed() }

    /** Algo que contar mientras no haya nada más importante; vacío, quita lo que dijera la voz rápida. */
    fun tell(s: String) { now?.let { if (s.isNotEmpty() || it.noteBy == FAST) { it.note = s; it.noteBy = FAST; changed() } } }
    private companion object { const val FAST = "ligera" }
}
