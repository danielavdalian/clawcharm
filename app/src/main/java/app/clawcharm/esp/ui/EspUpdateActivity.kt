package app.clawcharm.esp.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.ScrollView
import app.clawcharm.R
import app.clawcharm.esp.adapters.BlePermissions
import app.clawcharm.esp.adapters.EspCall
import app.clawcharm.esp.adapters.EspOta
import app.clawcharm.esp.adapters.EspService
import app.clawcharm.esp.adapters.EspSession
import app.clawcharm.esp.domain.Firmware
import app.clawcharm.esp.domain.FirmwareLink
import app.clawcharm.esp.domain.OtaSender
import app.clawcharm.esp.domain.OtaSender.Phase
import app.clawcharm.esp.domain.OtaSender.Why
import app.clawcharm.esp.ports.LinkState
import app.clawcharm.lock.Gate
import app.clawcharm.lock.Sit
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.field
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import com.google.android.material.progressindicator.LinearProgressIndicator

/**
 * Cambiar el firmware de la placa por Bluetooth: se elige el archivo o se pega el enlace, se ve qué es antes de mandarlo y, cuando la placa
 * vuelve con él, se confirma. Se puede salir de la pantalla: el envío sigue. SIN PROBAR EN UN MÓVIL.
 */
class EspUpdateActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private val ota get() = EspOta.sender
    private var chosen: Firmware? = null
    private var loading = false
    private val board by lazy { text("", 16f, R.color.on, true) }
    private val file by lazy { text("", 14f) }
    private val status by lazy { text("", 16f, R.color.on) }
    private val bar by lazy { LinearProgressIndicator(this).apply { max = 100 } }
    private val pick by lazy { row(tonal(tr("Elegir archivo")) { choose() }.weight(), tonal(tr("Pegar enlace")) { paste() }.weight(), gap = 8) }
    private val go by lazy { main(tr("Actualizar")) { ask() } }
    private val stop by lazy { tonal(tr("Cancelar")) { ota.cancel() } }
    private val trial by lazy { column(main(tr("Va bien: quedarse con él")) { ota.confirm() }, tonal(tr("Volver al anterior")) { ota.goBack() }, gap = 8) }
    private val tick = object : Runnable { override fun run() { draw(); h.postDelayed(this, 500) } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        EspSession.attach(this)
        val body = column(text(tr("Actualizar la placa"), 24f, R.color.on, true), board, status, bar, trial, pick, file, go, stop, gap = 16).apply { setPadding(dp(20), dp(32), dp(20), dp(24)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(getColor(R.color.surface)); fitsSystemWindows = true; addView(body, MATCH, WRAP) })
        if (EspSession.peer(this) != null && EspSession.state != LinkState.READY && BlePermissions.missing(this).isEmpty()) EspService.start(this)
    }
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    override fun onDestroy() { super.onDestroy(); if (isFinishing && !ota.busy && !EspOta.returning) EspService.release(this) }

    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun draw() {
        val i = ota.info; val ready = EspSession.state == LinkState.READY; val p = ota.phase
        board.text = when {
            EspSession.peer(this) == null -> tr("Primero vincula la placa.")
            i != null -> tr("Lleva la versión %s", i.version) + "\n" + (if (i.usb) tr("Enchufada") else if (i.battery != null) tr("Batería: %s %%", i.battery) else tr("Batería: no se sabe"))
            else -> EspSession.detail
        }
        val still = p == Phase.IDLE || p == Phase.DONE || p == Phase.FAILED
        show(status, p != Phase.IDLE); show(bar, ota.busy); show(trial, p == Phase.TRIAL && ready); show(pick, still); show(file, still); show(go, still && chosen != null); show(stop, ota.busy)
        bar.setProgressCompat(ota.percent, true); go.isEnabled = ready && !loading
        status.text = when (p) {
            Phase.IDLE -> ""
            Phase.SENDING -> if (ready) tr("Enviando: %s %%", ota.percent) else tr("Se ha cortado. Sigue sola cuando la placa vuelva.")
            Phase.CHECKING -> tr("La placa está comprobando lo que ha recibido…")
            Phase.RESTARTING -> tr("La placa se está reiniciando. Si no arranca bien, en 3 minutos vuelve sola al firmware anterior.")
            Phase.TRIAL -> tr("Ha arrancado con el firmware nuevo. Comprueba que se ve y se oye bien. Quedan %s segundos para confirmarlo; si no, vuelve sola al anterior.", ota.left)
            Phase.DONE -> tr("Actualizada.")
            Phase.FAILED -> why(ota.why)
        }
        file.text = if (loading) tr("Leyendo…") else chosen?.let { tr("Versión %s", it.version) + " · ${it.bytes.size / 1024} KB\nSHA-256 ${it.shaHex.chunked(8).joinToString(" ")}" }
            ?: tr("Con un enlace, la app comprueba que llega lo que tiene que llegar. Con un archivo, compara tú la suma que salga aquí con la que te han dado.")
    }
    private fun why(w: Why) = when (w) {
        Why.NO_ANSWER -> tr("La placa ha dejado de contestar. Sigue con el firmware de siempre; vuelve a intentarlo.")
        Why.BAD_SHA -> tr("Lo que ha llegado a la placa no estaba bien y no lo ha usado. Vuelve a intentarlo.")
        Why.TOO_BIG -> tr("Ese archivo es demasiado grande para la placa.")
        Why.LOW_BATTERY -> tr("La placa tiene poca batería. Enchúfala y vuelve a intentarlo.")
        Why.IN_CALL -> tr("La placa está en una llamada. Cuelga y vuelve a intentarlo.")
        Why.NOT_OURS -> tr("Eso no es un firmware de esta placa. Tiene que ser el archivo «firmware», no el «factory».")
        Why.FLASH -> tr("La placa no ha podido guardarlo. Sigue con el firmware de siempre.")
        Why.ON_TRIAL -> tr("El firmware que lleva ahora está sin confirmar. Confírmalo antes de poner otro.")
        Why.WENT_BACK -> tr("La placa ha vuelto al firmware anterior: el nuevo no arrancó bien o no se confirmó a tiempo.")
        Why.CANCELLED, Why.NONE -> tr("Cancelado. La placa sigue con el firmware de siempre.")
    }

    private fun ask() {
        val f = chosen ?: return
        if (EspCall.active) { toast(why(Why.IN_CALL)); return }
        dialog(tr("¿Poner la versión %s en la placa?", f.version)).setMessage(tr("No la apagues ni te alejes hasta que termine. Mientras dura, las llamadas van por el móvil."))
            .setPositiveButton(tr("Actualizar")) { _, _ -> Gate.open(this, tr("Actualizar la placa"), Sit.SET, ok = { ota.send(f); draw() }, no = {}) }.setNegativeButton(tr("Cancelar"), null).show()
    }

    private fun took(f: Firmware?, why: String) { loading = false; if (isDestroyed) return; chosen = f; if (f == null) toast(why); draw() }
    private fun choose() {
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) }
        catch (e: android.content.ActivityNotFoundException) { toast(tr("Este móvil no tiene con qué elegir archivos.")) }
    }
    @Deprecated("Así lo hace el resto de la app")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(q, r, d)
        val u = d?.data ?: return
        if (q == 1 && r == RESULT_OK) { loading = true; EspOta.read(this, u, ::took) }
    }
    private fun paste() {
        val f = field("http://…#sha256=…", InputType.TYPE_TEXT_VARIATION_URI, R.color.highest)
        val box = column(text(tr("El enlace completo, con la suma del final."), 14f), f, gap = 10).apply { setPadding(dp(20), dp(12), dp(20), 0) }
        dialog(tr("Pegar enlace")).setView(box).setPositiveButton(tr("Descargar")) { _, _ ->
            val l = FirmwareLink.of(f.text.toString())
            if (l == null) toast(tr("Ese enlace no vale: tiene que empezar por http:// y acabar en #sha256= y 64 cifras.")) else { loading = true; EspOta.download(l, ::took) }
        }.setNegativeButton(tr("Cancelar"), null).show()
    }

    companion object { fun intent(c: Context) = Intent(c, EspUpdateActivity::class.java) }
}
