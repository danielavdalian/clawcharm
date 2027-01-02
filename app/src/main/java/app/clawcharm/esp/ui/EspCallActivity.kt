package app.clawcharm.esp.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.TextView
import app.clawcharm.R
import app.clawcharm.calls
import app.clawcharm.esp.adapters.EspButton
import app.clawcharm.lock.Gate
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.text
import app.clawcharm.shared.language.tr

/** Estado de una llamada de placa. La única entrada en el móvil es la autenticación del sistema, si hace falta. */
class EspCallActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private var authId = 0
    private lateinit var status: TextView
    private val tick = object : Runnable {
        override fun run() {
            if (calls.onBoard) status.text = calls.clock
            else if (EspButton.situation(authId) == null) { finish(); return }
            h.postDelayed(this, 250)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        status = text("", 18f, R.color.on)
        setContentView(column(
            text(tr("Llamada desde la placa"), 24f, R.color.on, true),
            status,
            text(tr("A: llamar o colgar · Mantén B para hablar"), 16f, R.color.on),
            gap = 16,
        ).apply {
            fitsSystemWindows = true
            setPadding(dp(24), dp(32), dp(24), dp(24))
            setBackgroundColor(getColor(R.color.surface))
        })
        handle(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); handle(i) }

    private fun handle(i: Intent) {
        val id = i.getIntExtra(AUTH, 0)
        if (id != 0 && id == authId) return
        setShowWhenLocked(id != 0)
        setTurnScreenOn(id != 0)
        authId = id
        if (calls.onBoard) { status.text = calls.clock; return }
        val sit = EspButton.situation(id) ?: run { finish(); return }
        status.text = tr("Pon la huella para empezar")
        window.decorView.post {
            if (isFinishing || EspButton.situation(id) != sit) return@post
            Gate.open(this, tr("Llamada desde la placa"), sit, ok = {
                if (!isFinishing && !isDestroyed) EspButton.authorized(applicationContext, id)
                setTurnScreenOn(false)
            }, no = { if (!isChangingConfigurations && !isDestroyed) EspButton.reject(id) })
        }
    }

    override fun onStart() { super.onStart(); h.post(tick) }
    override fun onStop() { h.removeCallbacks(tick); super.onStop() }

    companion object {
        private const val AUTH = "auth"
        fun intent(c: Context) = Intent(c, EspCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun auth(c: Context, id: Int) = intent(c).setAction("esp-auth").putExtra(AUTH, id)
    }
}
