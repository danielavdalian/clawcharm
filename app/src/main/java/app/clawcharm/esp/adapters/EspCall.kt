package app.clawcharm.esp.adapters

import android.os.PowerManager
import app.clawcharm.boardCallEvent
import app.clawcharm.boardCallLinked
import app.clawcharm.calls
import app.clawcharm.esp.domain.EchoProtocol
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.lock.Ident
import app.clawcharm.notices.Notif
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.time.AndroidTimer
import java.util.concurrent.atomic.AtomicLong

/** Llamada exclusiva de la placa, ligada al enlace que la abrió. Nunca vuelve por el móvil. */
object EspCall {
    @Volatile var soundLink: EspLink? = null; private set
    val active get() = soundLink != null
    @Volatile var confirmed = false; private set
    val seq = AtomicLong()
    private var token = 0
    private var awake: PowerManager.WakeLock? = null
    private val limit = Runnable { if (active) calls.end(tr("Se alcanzó el límite de la llamada desde la placa.")) }
    private val timeout = Runnable { if (active && !confirmed) calls.end(tr("La placa no confirmó PTT. Comprueba el enlace o actualiza su firmware.")) }

    fun begin(i: Ident, locked: Boolean): Boolean {
        val l = EspSession.ready() ?: return false
        if (active || EspOta.busy || EspSession.running.isNotEmpty()) return false
        if (!OpenClaw.openBoardCall(i, ::boardCallLinked, ::boardCallEvent)) return false
        token = token % 255 + 1
        if (!l.control(EchoProtocol.session(true, token))) { OpenClaw.closeBoardCall(); return false }
        confirmed = false; soundLink = l; seq.set(0)
        awake = EspSession.app?.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clawcharm:placa")
            ?.apply { setReferenceCounted(false); acquire(4 * 3_600_000L) }
        AndroidTimer.after(5000, timeout)
        if (locked) AndroidTimer.after(30 * 60_000L, limit)
        EspSession.pace()
        return true
    }

    fun acknowledge(n: Int) {
        if (active && n == token) { confirmed = true; AndroidTimer.cancel(timeout) }
    }

    fun linkLost() { if (active) calls.end(tr("Se perdió la conexión con la placa.")) }
    fun revoke() { if (active) calls.end() }

    fun finish() {
        val l = soundLink ?: return
        confirmed = false; soundLink = null
        AndroidTimer.cancel(limit); AndroidTimer.cancel(timeout)
        awake?.let { runCatching { it.release() } }; awake = null
        l.control(EchoProtocol.session(false, token))
        OpenClaw.closeBoardCall()
        EspSession.app?.let(Notif::cancelBoard)
        EspSession.pace()
        EspSession.afterCall()
    }
}
