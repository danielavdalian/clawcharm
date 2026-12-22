package app.langosta.maqueta

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Pantalla de llamada: sonando, pidiendo la huella o en curso. */
class CallActivity : Activity() {
    private lateinit var face: ImageView
    private lateinit var top: TextView
    private lateinit var state: TextView
    private lateinit var caption: TextView
    private lateinit var buttons: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var ringing = false
    private var asking = false
    private var shown = ""
    private var mouth = false
    private val tick = object : Runnable { override fun run() { mouth = !mouth; render(); h.postDelayed(this, 200) } }
    private val onRing: () -> Unit = { if (ringing) finish() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        top = text("", 17f, R.color.mist).apply { gravity = Gravity.CENTER }
        face = ImageView(this).size(dp(216), dp(192)); (face.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL
        state = text("", 19f, R.color.blush, true).apply { gravity = Gravity.CENTER }
        caption = text("", 18f, R.color.white).apply { gravity = Gravity.CENTER_HORIZONTAL; minLines = 3 }
        buttons = row(gap = 8)
        fun space() = View(this).also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }
        val col = column(text("Langosta", 30f, R.color.white, true).apply { gravity = Gravity.CENTER }, top, space(), face, state, caption, space(), buttons, gap = 10)
        col.setPadding(dp(20), dp(40), dp(20), dp(28)); col.setBackgroundColor(getColor(R.color.ink)); col.fitsSystemWindows = false
        setContentView(col)
        handle(intent)
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); handle(i) }

    private fun handle(i: Intent) {
        shown = ""
        val mode = i.getStringExtra("mode")
        if (Sim.call != null) { ringing = false; Notif.stopRing(this); return }
        when (mode) {
            "ring" -> { ringing = true; setShowWhenLocked(true); setTurnScreenOn(true); Notif.onRingEnd = onRing; render() }
            "answer" -> { ringing = true; setShowWhenLocked(true); render(); answer() }
            "start" -> { ringing = false; if (i.getBooleanExtra("unlocked", false)) begin() else ask("Llamar a la langosta") { finish() } }
            else -> finish()
        }
    }

    private fun answer() { Notif.stopRing(this, false); ask("Contestar") { finish() } }
    private fun ask(title: String, no: () -> Unit) {
        if (asking) return
        asking = true
        window.decorView.post { Gate.open(this, title, ok = { asking = false; begin() }, no = { asking = false; no() }) }
    }
    private fun begin() { ringing = false; shown = ""; Sim.startCall(); PetService.sync(this); render() }

    override fun onStart() { super.onStart(); Sim.callOpen = true; h.post(tick) }
    override fun onStop() { super.onStop(); Sim.callOpen = false; h.removeCallbacks(tick) }
    override fun onDestroy() { if (Notif.onRingEnd === onRing) Notif.onRingEnd = null; super.onDestroy() }
    @Deprecated("Atrás minimiza")
    override fun onBackPressed() = leave()
    private fun leave() { if (ringing) Notif.stopRing(this); finish() }

    private fun render() {
        val c = Sim.call
        if (c == null && !ringing) {
            if (!asking) { finish(); return }
            top.text = "Pon la huella para empezar"; face.setImageResource(R.drawable.pet_idle); return
        }
        val key = if (c == null) "ring" else "call${c.muted}"
        if (key != shown) {
            shown = key; buttons.removeAllViews()
            val v = if (c == null) listOf(
                button("Rechazar", R.color.deep) { leave() }, button("Contestar", R.color.mist, R.color.ink) { answer() })
            else listOf(
                button(if (c.muted) "Activar voz" else "Silenciar", R.color.mist, R.color.ink) { Sim.toggleMute() },
                button("Minimizar", R.color.mist, R.color.ink) { finish() },
                button("Colgar", R.color.hang) { Sim.endCall(); finish() })
            v.forEachIndexed { i, x -> x.setPadding(dp(4), 0, dp(4), 0)
                buttons.addView(x, LinearLayout.LayoutParams(0, dp(56), 1f).apply { if (i > 0) marginStart = dp(8) }) }
        }
        if (c == null) {
            top.text = "Te está llamando"; state.text = ""; caption.text = ""; face.setImageResource(R.drawable.pet_idle)
        } else {
            top.text = c.clock; state.text = c.label; caption.text = if (c.muted && c.phase == Mood.IDLE) "No te oye hasta que actives la voz." else c.caption
            face.setImageResource(if (c.phase == Mood.TALK && mouth) R.drawable.pet_idle else c.phase.face)
        }
    }

    companion object {
        private fun i(c: Context, mode: String) = Intent(c, CallActivity::class.java).putExtra("mode", mode).setAction(mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun start(c: Context, unlocked: Boolean = false) = i(c, "start").putExtra("unlocked", unlocked)
        fun resume(c: Context) = i(c, "resume")
        fun ring(c: Context) = i(c, "ring")
        fun answer(c: Context) = i(c, "answer")
    }
}
