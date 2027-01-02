package app.clawcharm.esp.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import app.clawcharm.R
import app.clawcharm.esp.adapters.BlePermissions
import app.clawcharm.esp.adapters.EspService
import app.clawcharm.esp.adapters.EspSession
import app.clawcharm.esp.ports.LinkState
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight

/**
 * Pantalla de prueba del hito 2: conecta con la placa y lanza el eco o el flujo para medir caudal y latencia.
 * Solo se llega desde Ajustes en las compilaciones de prueba (BuildConfig.PRUEBA). Los textos van en español
 * a secas, sin `tr()`: es una herramienta de medida, no parte de la app. SIN PROBAR EN UN MÓVIL.
 */
class EspActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var out: TextView
    private val h = Handler(Looper.getMainLooper())
    private val sizes = listOf(160, 80, 240)
    private val periods = listOf(20, 10, 40, 60)
    private var size = 0
    private var period = 0
    private val refresh = object : Runnable { override fun run() { draw(); h.postDelayed(this, 500) } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        status = text("", 16f, R.color.primary, true)
        out = text("", 13f, R.color.on).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        lateinit var sizeBtn: com.google.android.material.button.MaterialButton
        lateinit var periodBtn: com.google.android.material.button.MaterialButton
        lateinit var modeBtn: com.google.android.material.button.MaterialButton
        fun labels() { sizeBtn.text = "Audio: ${sizes[size]} B"; periodBtn.text = "Cada ${periods[period]} ms"; modeBtn.text = if (EspSession.measureMode) "Modo: medida" else "Modo: eco puro" }
        sizeBtn = tonal("") { size = (size + 1) % sizes.size; labels() }
        periodBtn = tonal("") { period = (period + 1) % periods.size; labels() }
        modeBtn = tonal("") { EspSession.measureMode = !EspSession.measureMode; labels() }
        labels()
        val seconds = 10
        val body = column(
            text("Eco BLE con la placa", 22f, R.color.on, true), status,
            row(main("Conectar") { connect() }.weight(), tonal("Desconectar") { EspService.stop(this) }.weight(), gap = 8),
            row(sizeBtn.weight(), periodBtn.weight(), gap = 8), modeBtn,
            row(main("Eco ${seconds} s") { EspSession.runEco(seconds * 1000 / periods[period], sizes[size], periods[period]) }.weight(),
                main("Flujo ${seconds} s") { EspSession.runFlow(sizes[size], periods[period], seconds) }.weight(),
                tonal("Parar") { EspSession.cancel() }.weight(), gap = 8),
            out, gap = 12).apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(getColor(R.color.surface)); fitsSystemWindows = true; addView(body, MATCH, WRAP) }
        setContentView(scroll)
    }

    override fun onResume() { super.onResume(); h.post(refresh) }
    override fun onPause() { super.onPause(); h.removeCallbacks(refresh) }

    private fun connect() {
        val missing = BlePermissions.missing(this)
        if (missing.isNotEmpty()) { requestPermissions(missing.toTypedArray(), 42); return }
        EspSession.pinned = true   // lo has abierto tú: no se cierra solo al acabar una llamada
        EspService.start(this)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        if (code != 42) return
        if (r.isNotEmpty() && r.all { it == PackageManager.PERMISSION_GRANTED }) { EspSession.pinned = true; EspService.start(this) } else toast("Sin permiso de Bluetooth no se puede buscar la placa.")
    }

    private fun draw() {
        val s = EspSession.state
        status.text = "${when (s) { LinkState.OFF -> "Apagado"; LinkState.SCANNING -> "Buscando"; LinkState.CONNECTING -> "Conectando"; LinkState.PAIRING -> "Vinculando"; LinkState.READY -> "Listo"; LinkState.LOST -> "Perdido" }}: ${EspSession.detail}" +
            if (EspSession.running.isNotEmpty()) "  ·  prueba: ${EspSession.running}" else ""
        out.text = EspSession.report().text(EspSession.stats)
    }

    companion object { fun intent(c: Context) = Intent(c, EspActivity::class.java) }
}
