package app.clawcharm.esp.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import app.clawcharm.BuildConfig
import app.clawcharm.R
import app.clawcharm.calls
import app.clawcharm.esp.adapters.BlePermissions
import app.clawcharm.esp.adapters.EspButton
import app.clawcharm.esp.adapters.EspService
import app.clawcharm.esp.adapters.EspSession
import app.clawcharm.esp.ports.LinkState
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.language.tr

/**
 * «Hablar con la placa»: pide Bluetooth, busca la placa, y en cuanto el enlace está listo empieza una llamada de placa
 * que usa su micro, su altavoz y su pantalla. Si la placa no aparece, no pasa nada: la pantalla se cierra y todo sigue como estaba.
 * SIN PROBAR EN UN MÓVIL.
 */
class EspTalkActivity : Activity() {
    private lateinit var status: TextView
    private val h = Handler(Looper.getMainLooper())
    private var waited = 0
    private var launched = false
    /** Solo vincular, sin llamar después. */
    private val pairing by lazy { intent.getBooleanExtra(PAIR, false) }
    private val poll = object : Runnable {
        override fun run() {
            if (launched || isFinishing) return
            val s = EspSession.state
            status.text = if (s == LinkState.READY && !pairing) tr("Lista. Empezando la llamada…") else EspSession.detail
            if (s == LinkState.READY) { if (pairing) { launched = true; toastLong(tr("Placa vinculada.")); finish() } else launch(); return }
            // No va a salir insistiendo: se dice por qué. Recién pedido, el enlace aún puede estar contando lo de antes.
            if (waited > 1500 && EspSession.link?.blocked == true) { fail(EspSession.detail); return }
            // Mientras escribes el código no corre el tiempo: lo lleva el propio enlace.
            if (s != LinkState.PAIRING) waited += 300
            // Una placa que no aparece en 30 s, o un enlace perdido sin reintento a la vista, no se espera más.
            if (waited > 30_000) { fail(tr("No se ve la placa: ¿está encendida y cerca?")); return }
            h.postDelayed(this, 300)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        status = text(tr("Buscando la placa…"), 18f, R.color.on)
        val body = column(text(if (pairing) tr("Vincular la placa") else tr("Hablar con la placa"), 24f, R.color.on, true), status, tonal(tr("Cancelar")) { cancel() }, gap = 16).apply { setPadding(dp(20), dp(32), dp(20), dp(20)) }
        val root = LinearLayout(this).apply { setBackgroundColor(getColor(R.color.surface)); fitsSystemWindows = true; addView(body, MATCH, WRAP) }
        setContentView(root)
        if (calls.on) { finish(); return }   // ya hay una llamada: no se toca
        begin()
    }

    private fun begin() {
        val missing = BlePermissions.missing(this)
        if (missing.isNotEmpty()) { requestPermissions(missing.toTypedArray(), 43); return }
        if (pairing) EspService.pair(this) else EspService.start(this)
        h.post(poll)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        if (code != 43) return
        if (r.isNotEmpty() && r.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) begin() else fail(tr("Sin permiso de Bluetooth no se puede buscar la placa."))
    }

    private fun launch() {
        launched = true
        EspButton.request(this, fromBoard = false)
        if (calls.onBoard) startActivity(EspCallActivity.intent(this))
        finish()
    }

    private fun fail(why: String) { launched = true; toastLong(why); EspService.release(this); finish() }
    private fun cancel() { launched = true; EspService.release(this); finish() }
    private fun toastLong(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()
    override fun onDestroy() { h.removeCallbacks(poll); super.onDestroy() }

    companion object {
        private const val PAIR = "pair"
        fun intent(c: Context) = Intent(c, EspTalkActivity::class.java)
        fun pair(c: Context): Intent = intent(c).putExtra(PAIR, true)
        /** Solo se ofrece si ya se ha hablado con una placa alguna vez, con `-Pesp=true` o en compilaciones de prueba (`-Psecure=false`). */
        fun visible(c: Context) = BuildConfig.ESP || BuildConfig.PRUEBA || EspSession.known(c)
    }
}
