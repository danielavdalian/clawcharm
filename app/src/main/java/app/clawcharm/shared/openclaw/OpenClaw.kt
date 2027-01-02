package app.clawcharm.shared.openclaw

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import app.clawcharm.lock.Ident
import app.clawcharm.lock.Lock
import app.clawcharm.lock.Vault
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.time.AndroidTimer
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/**
 * Las tres conexiones con tu OpenClaw:
 * - owner: con permiso de propietario, solo abierta mientras el chat o la llamada están abiertos tras la huella.
 * - limited: leer y escribir, sin huella. Estado, widget y botón de resumen.
 * - node: por aquí llegan los avisos y las llamadas que lanza el agente.
 */
object OpenClaw : Wires {
    private lateinit var app: Context
    private lateinit var settings: LinkSettings
    private val timer: Timer = AndroidTimer
    override lateinit var owner: Gw; private set
    override lateinit var limited: Gw; private set
    lateinit var node: Gw; private set
    override val best get() = if (owner.on) owner else limited
    /** No pertenece a Wires: ni best, ni owner, ni el chat comparten esta conexión. */
    internal var boardCall: Gw? = null; private set
    private val callMethods = setOf("sessions.create", "sessions.messages.subscribe", "clawcharm.call",
        "chat.send", "chat.history", "chat.abort", "talk.catalog", "tts.providers", "tts.status", "tts.speak", "talk.speak",
        "talk.session.create", "talk.session.appendAudio", "talk.session.close")

    internal fun openBoardCall(i: Ident, linked: () -> Unit, event: (String, JSONObject) -> Unit): Boolean {
        if (!::node.isInitialized || !paired || pairing() || boardCall != null) return false
        val g = Gw(app, settings, "owner", "operator", listOf("operator.admin", "operator.read", "operator.write"),
            listOf("model-run-output", "tool-events", "no-question-input"), hurry = { true },
            onState = { if (boardCall === it) linked() }, onEvent = event, permit = { it in callMethods })
        g.ident = i; boardCall = g; g.start()
        return true
    }

    internal var onBoardReset: () -> Unit = {}
    internal fun resetBoardCall() { if (boardCall != null) onBoardReset(); closeBoardCall() }

    internal fun closeBoardCall() {
        val g = boardCall ?: return
        boardCall = null; g.ident = null; g.stop()
    }

    val paired get() = settings.paired()

    /** [linked]: una conexión ha cambiado de estado. [event]: algo que ha llegado. */
    fun start(c: Context, s: LinkSettings, linked: (Gw) -> Unit, event: (String, JSONObject) -> Unit) {
        app = c; settings = s; val caps = listOf("model-run-output", "tool-events", "no-question-input")
        owner = Gw(c, s, "owner", "operator", listOf("operator.admin", "operator.read", "operator.write"), caps, hurry = { hurry() }, onCall = { m, over, e -> asked(m, over, e) }, onState = linked, onEvent = event)
        limited = Gw(c, s, "limited", "operator", listOf("operator.read", "operator.write"), caps, onState = linked, onEvent = event)
        node = Gw(c, s, "node", "node", emptyList(), listOf("device"), listOf("system.notify"), onState = linked, onEvent = event)
        c.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { timer.post { poke() } }
        })
        tidy()
    }

    // ---- Quién las necesita ----
    private val anyNeeds = ArrayList<() -> Boolean>(); private val ownerNeeds = ArrayList<() -> Boolean>()
    /** Mientras [f] sea cierto hace falta conexión; con [owner], además la de propietario. */
    fun neededWhile(owner: Boolean = false, f: () -> Boolean) { anyNeeds += f; if (owner) ownerNeeds += f }
    val wanted get() = anyNeeds.any { it() }
    private val ownerIdle get() = ownerNeeds.none { it() }
    /** Un cambio de ajustes necesita la conexión de propietario un momento más. Se cuentan: puede haber dos a la vez, y que acabe uno no se la quita al otro. */
    private var holds = 0
    init { neededWhile(owner = true) { holds > 0 } }
    /** La mantiene abierta hasta que se llama a lo que devuelve. */
    fun hold(): () -> Unit { var over = false; holds++; tidy(); return { if (!over) { over = true; holds--; tidy() } } }
    /** Lo que se le pide a la de propietario, para poder contarlo. */
    var asked: (method: String, over: Boolean, e: GwError?) -> Unit = { _, _, _ -> }

    /** Hay una llamada esperando a la conexión de propietario. */
    var hurry: () -> Boolean = { false }

    /** Mientras se empareja, las conexiones las lleva [Pairing]. */
    var pairing: () -> Boolean = { false }
    /** Vuelve a probar las que estén esperando. */
    fun poke() { if (pairing()) return; limited.poke(); node.poke(); owner.poke(); boardCall?.poke() }
    /** Abre o cierra conexiones según lo que haga falta en este momento. */
    override fun tidy() {
        if (!::node.isInitialized || pairing()) return
        if (!paired) return stop()
        if (wanted) { if (limited.ident == null) limited.ident = Vault.limited(app); limited.start() } else limited.stop()
        if (settings.alerts()) { if (node.ident == null) node.ident = Vault.limited(app); node.start() } else node.stop()
        timer.cancel(lock)
        if (ownerIdle) timer.after(4000, lock)
    }
    fun stop() { resetBoardCall(); owner.stop(); limited.stop(); node.stop() }
    /** La dirección ha cambiado: las que no piden huella vuelven a conectar. */
    fun moved() { resetBoardCall(); limited.stop(); node.stop(); tidy() }
    /** La llave de propietario no se queda en memoria: al cerrar chat y llamada, se olvida. */
    private val lock = Runnable { if (ownerIdle && !pairing()) { owner.stop(); owner.ident = null } }

    /** Llamar justo después de pasar por la puerta. Devuelve por qué no se puede, o null. */
    fun unlock(): String? {
        if (!paired) return tr("Primero conéctala con tu OpenClaw.")
        timer.cancel(lock)
        if (owner.ident == null) owner.ident = Lock.ident()
            ?: return tr("No puedo abrir la llave de propietario. Vuelve a conectar la app con tu OpenClaw.")
        owner.start(); timer.after(8000, lock)
        return null
    }
}
