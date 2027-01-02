package app.clawcharm.pairing

import android.content.Context
import app.clawcharm.lock.Ident
import app.clawcharm.lock.Lock
import app.clawcharm.lock.LockSettings
import app.clawcharm.lock.Vault
import app.clawcharm.shared.Changes
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Link
import app.clawcharm.shared.openclaw.LinkSettings
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.time.AndroidTimer
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/** Primera conexión. Pides una sola aprobación en tu equipo; con ella, la app da de alta lo demás. */
object Pairing {
    var active = false; private set
    var message = ""; private set
    val requestId get() = if (active && owner.link == Link.PENDING) owner.requestId else null
    private lateinit var app: Context
    private lateinit var settings: LinkSettings
    private lateinit var locks: LockSettings
    /** Ya está conectada. */
    private var paired: () -> Unit = {}
    /** Se ha olvidado este OpenClaw: hay que soltar lo que quede de él. */
    private var forgotten: () -> Unit = {}
    /** Antes de irse, con la conexión aún abierta: hay que quitar este móvil de donde esté apuntado. */
    private var leaving: (then: () -> Unit) -> Unit = { it() }
    private val timer: Timer = AndroidTimer
    private var approving = HashSet<String>()
    private var began = 0L
    /** Hace muy poco que has puesto la huella para conectarla: no hace falta otra para abrir el chat por primera vez. */
    val fresh get() = began > 0 && timer.now - began < 300_000
    private var surface = false
    private val owner get() = OpenClaw.owner
    private val limited get() = OpenClaw.limited
    private val node get() = OpenClaw.node
    private val all get() = listOf(owner, limited, node)

    fun init(c: Context, s: LinkSettings, locks: LockSettings, paired: () -> Unit, leaving: (then: () -> Unit) -> Unit, forgotten: () -> Unit) {
        app = c; settings = s; this.locks = locks; this.paired = paired; this.leaving = leaving; this.forgotten = forgotten; OpenClaw.pairing = { active }
    }

    /** Llamar justo después de la huella: la llave de propietario se guarda ya bajo ella. */
    fun start(token: String): String? {
        stopAll(); Vault.clear(app); Lock.forget()
        val a = Ident.new(); val b = Ident.new()
        try { Vault.saveOwner(app, a); Vault.saveLimited(app, b); if (locks.off().isNotEmpty()) Vault.saveFree(app, a) }
        catch (e: Exception) { return tr("Tu móvil no ha podido proteger la llave. Comprueba que tenga bloqueo de pantalla.") }
        approving.clear(); surface = false; active = true; began = timer.now; message = tr("Buscando tu OpenClaw")
        for (g in all) g.shared = token
        owner.ident = a; limited.ident = b; node.ident = b
        owner.start(); Changes.tell(); return null
    }
    private fun stopAll() { OpenClaw.resetBoardCall(); for (g in all) { g.stop(); g.shared = null; g.ident = null } }
    fun cancel(why: String = "") { active = false; message = why; stopAll(); Vault.clear(app); Changes.tell() }

    /** Una conexión ha cambiado: mira qué falta. */
    fun step() {
        val failed = all.firstOrNull { it.link == Link.FAILED }
        if (failed != null) { val why = failed.reason; timer.post { if (active) cancel(why) }; return }
        if (!owner.on) { message = when (owner.link) {
            Link.PENDING -> tr("Falta tu aprobación")
            else -> if (owner.reason.isEmpty()) tr("Buscando tu OpenClaw") else tr("%s. Sigo probando.", owner.reason) }; return }
        message = tr("Aprobada. Terminando")
        for (g in listOf(limited, node)) {
            if (g === node && !limited.on) return
            if (g.link == Link.OFF) { timer.post { if (active) g.start() }; return }
            val id = g.requestId
            if (g.link == Link.PENDING && id != null && approving.add(id))
                owner.request("device.pair.approve", JSONObject().put("requestId", id)) { _, e ->
                    if (!active) return@request
                    if (e != null) cancel(tr("Tu OpenClaw no ha dejado terminar: %s", e.message)) else g.poke() }
            if (!g.on) return
        }
        if (surface) return
        surface = true; approveSurface(6)
    }

    /** Autoriza que el agente pueda avisar a este móvil, y nada más. */
    private fun approveSurface(left: Int) {
        val me = node.ident?.id ?: return
        owner.request("node.pair.list") { r, _ ->
            if (!active) return@request
            val mine = r?.optJSONArray("pending").objects().firstOrNull { it.optString("nodeId") == me }
            val cmds = mine?.optJSONArray("commands")
            when {
                mine != null && cmds != null && (0 until cmds.length()).all { cmds.getString(it) == "system.notify" } ->
                    owner.request("node.pair.approve", JSONObject().put("requestId", mine.optString("requestId"))) { _, _ -> done() }
                left > 0 && mine == null -> timer.after(300) { if (active) approveSurface(left - 1) }
                else -> done()
            }
        }
    }
    private fun done() {
        if (!active) return
        for (g in all) g.shared = null
        active = false; message = ""
        settings.setPaired(true); settings.setAlerts(true)
        OpenClaw.tidy(); paired(); Changes.tell()
    }

    /** Olvida este OpenClaw. Si puede, también se da de baja allí. */
    fun forget(done: (Boolean) -> Unit) {
        val ids = listOfNotNull(limited.ident?.id, owner.ident?.id)
        var finished = false
        fun end(ok: Boolean) {
            if (finished) return
            finished = true; forgotten(); settings.setPaired(false); stopAll()
            Vault.clear(app); Lock.forget(); Changes.tell(); done(ok)
        }
        fun remove(i: Int) {
            if (i == ids.size) return end(true)
            owner.request("device.pair.remove", JSONObject().put("deviceId", ids[i]), 6000) { _, e -> if (e == null || i == ids.size - 1 && e.code == "CLOSED") remove(i + 1) else end(false) }
        }
        fun wait(n: Int) { if (owner.on) leaving { remove(0) } else if (n == 0) end(false) else timer.after(300) { wait(n - 1) } }
        wait(20)
    }
}
