package app.clawcharm.lock

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import app.clawcharm.shared.language.tr

/**
 * Cuándo se pide la huella. La llave de propietario sigue guardada bajo ella; lo que cambia es cuánto tiempo la recuerda la app.
 * Con un plazo, la llave se queda solo en memoria. Si quitas la huella de alguna situación, se guarda además una copia
 * que Android no deja leer con el móvil bloqueado. Con el móvil bloqueado se pide siempre en esta puerta; la placa tiene su propia excepción, no usa esta puerta ni esta caché.
 */
object Lock {
    val TIMES = listOf(0, 60, 300, 900, 3600, 4 * 3600, -1)
    fun timeName(s: Int) = when { s == 0 -> tr("Cada vez"); s < 0 -> tr("Una vez, hasta que se apague la pantalla"); s == 60 -> tr("Tras 1 minuto sin usar la app"); s < 3600 -> tr("Tras %s minutos sin usar la app", s / 60); s == 3600 -> tr("Tras 1 hora sin usar la app"); else -> tr("Tras %s horas sin usar la app", s / 3600) }

    private lateinit var app: Context
    private lateinit var settings: LockSettings
    /** La app está en uso: hay un chat o una llamada abiertos. */
    private var busy: () -> Boolean = { false }
    private var inCall: () -> Boolean = { false }
    private val h = Handler(Looper.getMainLooper())
    private var held: Ident? = null
    private var until = 0L
    private var passedAt = -60_000L
    private val now get() = SystemClock.elapsedRealtime()
    private val fresh get() = held != null && (now < until || busy())
    private val expire = Runnable { if (!fresh) held = null }
    /** Cuándo se apagó la pantalla por última vez. */
    private var darkAt = 0L
    /** Se ha apagado la pantalla desde entonces, según el reloj del móvil. */
    fun darkSince(t: Long) = darkAt >= t

    fun init(c: Context, s: LockSettings, busy: () -> Boolean, inCall: () -> Boolean) {
        app = c; settings = s; this.busy = busy; this.inCall = inCall
        c.registerReceiver(object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) { darkAt = now; if (settings.after() < 0 && !inCall()) held = null } }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    /** Decide por lo que de verdad hay disponible, no solo por el ajuste. Sin situación, se pide siempre. */
    fun asks(c: Context, s: Sit?): Boolean = when {
        s == null || c.getSystemService(KeyguardManager::class.java).isDeviceLocked -> true
        fresh -> false
        s.key in settings.off() -> Vault.free(c) == null
        else -> true
    }
    /** Acabas de poner la huella. */
    fun passed() { passedAt = now }
    /** La llave de propietario, tras pasar por la puerta. */
    fun ident(): Ident? {
        if (now - passedAt < Vault.AUTH_SECONDS * 1000L) runCatching { Vault.owner(app) }.getOrNull()?.let { i ->
            if (settings.after() != 0) { held = i; touch() }; return i }
        return (if (fresh) held else null) ?: Vault.free(app)
    }
    /** El plazo cuenta desde la última vez que la usaste. */
    fun touch() {
        if (held == null) return
        val s = settings.after(); h.removeCallbacks(expire)
        if (s == 0 || s < 0 && !app.getSystemService(PowerManager::class.java).isInteractive) { held = null; return }
        until = if (s < 0) Long.MAX_VALUE else now + s * 1000L
        if (s > 0) h.postDelayed(expire, s * 1000L + 500)
    }
    fun forget() { held = null; passedAt = -60_000L }
    fun boardEnabled() = Vault.hasBoard(app)

    /** Alta siempre tras la huella. La copia no entra en held, passedAt ni ident(). */
    internal fun enableBoard(binding: ByteArray): String? {
        val i = runCatching { Vault.owner(app) }.getOrNull() ?: return tr("No puedo abrir la llave de propietario. Vuelve a conectar la app con tu OpenClaw.")
        return runCatching { Vault.saveBoard(app, i, binding); null }
            .getOrElse { tr("No se ha podido guardar el permiso de llamada de la placa.") }
    }

    internal fun disableBoard() = Vault.dropBoard(app)
    internal fun boardIdent(binding: ByteArray?, sit: Sit): Ident? {
        val guard = app.getSystemService(KeyguardManager::class.java)
        if (!BoardCallAccess.allows(boardEnabled(), guard.isDeviceSecure && guard.isDeviceLocked, sit, authenticated = binding != null)) return null
        return Vault.board(app, binding ?: return null)
    }

    /** Llamar justo después de la huella. */
    fun set(off: Set<String>, after: Int): String? {
        val i = runCatching { Vault.owner(app) }.getOrNull() ?: return tr("No puedo abrir la llave de propietario. Vuelve a conectar la app con tu OpenClaw.")
        if (off.isEmpty()) Vault.dropFree(app) else try { Vault.saveFree(app, i) } catch (e: Exception) { return tr("Tu móvil no ha podido proteger la llave. Comprueba que tenga bloqueo de pantalla.") }
        settings.set(off, after); held = null
        return null
    }
}
