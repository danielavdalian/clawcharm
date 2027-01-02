package app.clawcharm.esp.adapters

import android.content.Context
import android.provider.Settings
import app.clawcharm.agentRing
import app.clawcharm.calls
import app.clawcharm.esp.domain.BoardButton
import app.clawcharm.esp.domain.BoardCall
import app.clawcharm.esp.domain.BoardNote
import app.clawcharm.esp.ui.EspCallActivity
import app.clawcharm.lock.Ident
import app.clawcharm.lock.Lock
import app.clawcharm.lock.Sit
import app.clawcharm.notices.Notif
import app.clawcharm.notices.domain.AgentRing
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.time.AndroidTimer

/** El botón A toma o cuelga solo una llamada de placa. La pantalla del móvil no toma el control. */
object EspButton {
    private val button = BoardButton()
    val seen get() = button.seen
    private var failed = false
    private data class Pending(val id: Int, val reason: String?)
    private var pending: Pending? = null
    private var next = 0
    val asking get() = pending != null
    private val calm = Runnable { failed = false; EspPet.push(false) }
    private val expire = Runnable { over(); EspPet.push(true) }

    fun state(): BoardCall {
        val c = calls.now
        if (c != null && !calls.onBoard) return BoardCall.MOBILE
        return BoardCall.of(c != null, c != null && (c.ringing || !c.ready), asking, failed)
    }
    fun fresh() { button.fresh(); over() }

    fun pressed(b: BoardNote.Button) {
        val c = EspSession.app ?: return
        when (button.pressed(b.n, b.want, calls.onBoard, asking)) {
            BoardButton.Act.CALL -> if (!calls.on) request(c, fromBoard = true)
            BoardButton.Act.HANG -> calls.end()
            BoardButton.Act.CANCEL -> over()
            BoardButton.Act.NOTHING -> {}
        }
        EspPet.push(true)
    }

    fun situation(id: Int): Sit? = pending?.takeIf { it.id == id }?.let { if (it.reason == null) Sit.CALL else Sit.ANSWER }

    fun over() {
        val p = pending ?: return
        clear()
        if (p.reason != null) agentRing.over(AgentRing.FAILED)
    }

    private fun clear() { pending = null; AndroidTimer.cancel(expire); EspSession.app?.let(Notif::cancelBoard) }

    fun reject(id: Int) { if (pending?.id == id) { over(); EspPet.push(true) } }

    fun authorized(c: Context, id: Int) {
        val p = pending?.takeIf { it.id == id } ?: return
        clear()
        start(c, p.reason, Lock.ident(), locked = false)
    }

    fun request(c: Context, fromBoard: Boolean) {
        if (calls.on || asking) return
        failed = false
        val ring = fromBoard && Notif.ringing
        val sit = if (ring) Sit.ANSWER else Sit.CALL
        if (!OpenClaw.paired) return fail(c, tr("Primero conéctala con tu OpenClaw."))
        val lockedIdent = if (fromBoard) Lock.boardIdent(EspSession.boardProof(), sit) else null
        val needsAuth = lockedIdent == null && Lock.asks(c, sit)
        val reason = if (ring) Notif.takeReason().orEmpty().also {
            agentRing.picking(); Notif.stopRing(c)
        } else null
        if (!needsAuth) { start(c, reason, lockedIdent ?: Lock.ident(), locked = lockedIdent != null); return }

        val id = ++next
        pending = Pending(id, reason); AndroidTimer.after(ASK_MS, expire)
        if (fromBoard) Notif.board(c, ASK_MS, id)
        if (!fromBoard || Settings.canDrawOverlays(c)) runCatching { c.startActivity(EspCallActivity.auth(c, id)) }
    }

    private fun start(c: Context, reason: String?, ident: Ident?, locked: Boolean) {
        if (calls.on) return
        if (ident == null || !EspCall.begin(ident, locked)) {
            if (reason != null) agentRing.over(AgentRing.FAILED)
            return fail(c, if (ident == null) tr("No puedo abrir la llave de propietario. Vuelve a conectar la app con tu OpenClaw.") else tr("La placa no está disponible."))
        }
        if (reason != null) agentRing.answered()
        calls.start(reason, boardOnly = true); PetService.sync(c); EspPet.push(true)
    }

    private fun fail(c: Context, why: String) {
        failed = true; AndroidTimer.cancel(calm); AndroidTimer.after(6000, calm); EspPet.push(true)
        Notif.info(c, tr("La placa no ha podido llamar"), why)
    }

    private const val ASK_MS = 30_000L
}
