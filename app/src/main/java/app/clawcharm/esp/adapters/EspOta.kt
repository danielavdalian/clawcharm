package app.clawcharm.esp.adapters

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import app.clawcharm.esp.domain.Firmware
import app.clawcharm.esp.domain.FirmwareLink
import app.clawcharm.esp.domain.OtaNote
import app.clawcharm.esp.domain.OtaSender
import app.clawcharm.esp.domain.hex
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.notices.Notif
import app.clawcharm.shared.Changes
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Download
import app.clawcharm.shared.time.AndroidTimer

/**
 * El firmware de la placa: lo trae de un archivo o de un enlace de casa, lo mira y se lo manda por Bluetooth ([OtaSender]). Sigue con la
 * pantalla apagada y con la app en segundo plano: corre con el servicio de la placa. SIN PROBAR EN UN MÓVIL.
 */
object EspOta {
    private val h = Handler(Looper.getMainLooper())
    private var fast = false
    private var awake: PowerManager.WakeLock? = null
    private var told = OtaSender.Phase.IDLE
    val sender: OtaSender by lazy { OtaSender(AndroidTimer, prefs()?.getString(WANT, null), keep = { prefs()?.edit()?.putString(WANT, it)?.apply() }, changed = ::moved) }
    val busy get() = EspSession.app != null && sender.busy
    /** Se espera que vuelva con el firmware nuevo, o está a prueba. */
    val returning get() = EspSession.app != null && (sender.phase == OtaSender.Phase.RESTARTING || sender.phase == OtaSender.Phase.TRIAL) && AndroidTimer.now - since < 5 * 60_000L
    private var since = -5 * 60_000L

    fun linked(l: EspLink?) { if (EspSession.app != null) sender.linked(l) }
    fun heard(n: OtaNote) = sender.heard(n)

    private fun moved() {
        if (busy != fast) { fast = busy; EspSession.pace(); hold(busy) }
        val p = sender.phase
        if (p != told) { told = p; if (p == OtaSender.Phase.RESTARTING) since = AndroidTimer.now; EspSession.app?.let { c -> if (p == OtaSender.Phase.TRIAL) Notif.info(c, tr("La placa ha arrancado con el firmware nuevo"), tr("Confírmalo en Ajustes → Placa de Clawcharm → Actualizar la placa. Si no, volverá sola al anterior en unos minutos."), NOTE) } }
        Changes.tell()
    }
    private fun hold(on: Boolean) {
        runCatching { awake?.release() }; awake = null
        if (on) awake = EspSession.app?.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clawcharm:firmware")?.apply { setReferenceCounted(false); acquire(20 * 60_000L) }
    }

    /** [done] en el hilo principal: el firmware, o por qué no sirve. */
    fun read(c: Context, file: Uri, done: (Firmware?, String) -> Unit) = fetch(done) {
        val b = c.applicationContext.contentResolver.openInputStream(file)?.use { i -> val o = java.io.ByteArrayOutputStream(); val p = ByteArray(64 * 1024)
            while (true) { val n = i.read(p); if (n < 0) break; o.write(p, 0, n); if (o.size() > MAX) throw java.io.IOException(tr("Ese archivo es demasiado grande para la placa.")) }; o.toByteArray() }
        b ?: throw java.io.IOException(tr("No he podido leer ese archivo."))
    }
    fun download(l: FirmwareLink, done: (Firmware?, String) -> Unit) = fetch(done) {
        Download.get(l.base, l.path, max = MAX).also { if (Firmware.sha256(it).hex() != l.sha) throw java.io.IOException(tr("Lo que ha llegado no es lo que dice el enlace. No lo uses.")) }
    }
    private fun fetch(done: (Firmware?, String) -> Unit, get: () -> ByteArray) {
        Thread({
            val r = runCatching { get() }; val f = r.getOrNull()?.let(Firmware::of)
            val why = if (f != null) "" else r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName } ?: tr("Eso no es un firmware de esta placa. Tiene que ser el archivo «firmware», no el «factory».")
            h.post { done(f, why) }
        }, "esp-firmware").start()
    }

    private fun prefs() = EspSession.app?.getSharedPreferences("esp", Context.MODE_PRIVATE)
    private const val WANT = "fw"; private const val NOTE = 21; private const val MAX = 4 * 1024 * 1024
}
