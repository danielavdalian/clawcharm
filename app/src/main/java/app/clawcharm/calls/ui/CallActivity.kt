package app.clawcharm.calls.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.clawcharm.BuildConfig
import app.clawcharm.R
import app.clawcharm.Screens
import app.clawcharm.appSettings
import app.clawcharm.callEngine
import app.clawcharm.callSettings
import app.clawcharm.agentRing
import app.clawcharm.calls
import app.clawcharm.esp.adapters.EspButton
import app.clawcharm.esp.ui.EspCallActivity
import app.clawcharm.lock.Gate
import app.clawcharm.lock.Sit
import app.clawcharm.notices.Notif
import app.clawcharm.notices.domain.AgentRing
import app.clawcharm.petRoster
import app.clawcharm.pets.adapters.Art
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.badge
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.joined
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.size
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.testbench.TestBench
import kotlin.math.sqrt

/** Pantalla de llamada: sonando, pidiendo la huella o en curso. */
class CallActivity : Activity() {
    private lateinit var face: ImageView
    private lateinit var top: TextView
    private lateinit var title: TextView
    private lateinit var state: TextView
    private lateinit var caption: TextView
    private lateinit var buttons: LinearLayout
    private lateinit var exits: LinearLayout
    private lateinit var quiet: LinearLayout
    private var hush: Boolean? = null
    private val h = Handler(Looper.getMainLooper())
    private var ringing = false
    private var reason: String? = null
    private lateinit var note: TextView
    private lateinit var meter: Wave
    private lateinit var stage: View
    private lateinit var down: View
    private var asking = false
    private var shown = ""
    private var outs = "-"
    private var mouth = false
    private val tick = object : Runnable { override fun run() { mouth = !mouth; render(); h.postDelayed(this, 200) } }
    private val pulse = object : Runnable { override fun run() { meter.level(kotlin.math.sqrt(callEngine.level.coerceIn(0f, 1f))); h.postDelayed(this, 50) } }
    private val onRing: () -> Unit = { if (ringing) finish() }

    /** La llamada se ve siempre en oscuro, tenga el móvil el tema que tenga. */
    override fun attachBaseContext(c: Context) { super.attachBaseContext(c); applyOverrideConfiguration(android.content.res.Configuration().apply { uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }) }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        top = text("", 15f).apply { gravity = Gravity.CENTER }
        face = ImageView(this)
        state = text("", 16f, R.color.primary, true).apply { gravity = Gravity.CENTER }
        caption = text("", 21f, R.color.on).apply { gravity = Gravity.CENTER_HORIZONTAL; minLines = 3; maxLines = 7; ellipsize = android.text.TextUtils.TruncateAt.END }
        // Se mueve con tu voz: enseña que te oye en todo momento, también mientras habla ella.
        meter = Wave(this)
        down = iconButton(R.drawable.i_down, tr("Minimizar")) { leave() }
        volumeControlStream = android.media.AudioManager.STREAM_VOICE_CALL
        note = text("", 14f).apply { gravity = Gravity.CENTER }
        face.setOnClickListener { if (!calls.onBoard) callEngine.interrupt() }; face.defaultFocusHighlightEnabled = false; face.contentDescription = tr("Tócala para interrumpirla")
        buttons = row(gap = 8); exits = row(gap = 8); quiet = row(gap = 8)
        title = text(petRoster.name(), 20f, R.color.on, true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        arrange()
        handle(intent)
    }
    /** En vertical, todo seguido; con el móvil tumbado, dos columnas para que los botones se vean siempre. */
    private fun arrange() {
        val wide = resources.configuration.screenHeightDp < 560 && resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        for (v in listOf(title, top, state, meter, caption, note, quiet, exits, buttons, down)) (v.parent as? android.view.ViewGroup)?.removeView(v)
        for (v in listOf(title, top, state, caption, note, quiet, exits, buttons)) v.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        // En pantallas bajas la mascota encoge para dejar sitio al texto y a los botones.
        val side = if (wide) 150 else (resources.configuration.screenHeightDp * .33f).toInt().coerceIn(150, 280)
        stage = badge(face, side, side * 62 / 100, R.color.sc, 12); (stage.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL
        meter.layoutParams = LinearLayout.LayoutParams(dp(120), dp(36)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        fun space() = View(this).also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }
        val head = row(down.size(dp(48), dp(48)), column(title, top).weight(), View(this).size(dp(48), dp(48)), gap = 4)
        val all = if (!wide) column(head, space(), stage, meter, state, caption, space(), note, quiet, exits, buttons, gap = 10)
            else row(column(head, space(), stage, meter, state, space(), gap = 6).weight(1f, MATCH), column(space(), caption, space(), note, quiet, exits, buttons, gap = 8).weight(1.2f, MATCH), gap = 20)
        if (wide) all.setPadding(dp(48), dp(16), dp(48), dp(16)) else all.setPadding(dp(16), dp(8), dp(16), dp(16))
        all.fitsSystemWindows = true; all.setBackgroundColor(getColor(R.color.surface))
        val out = FrameLayout(this).apply { setBackgroundColor(getColor(R.color.surface)); addView(all, FrameLayout.LayoutParams(MATCH, MATCH)) }; setContentView(out)
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); arrange() }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); handle(i) }

    private fun handle(i: Intent) {
        shown = ""
        val mode = i.getStringExtra("mode")
        if (calls.onBoard) { if (mode == "resume") startActivity(EspCallActivity.intent(this)); finish(); return }
        val wake = mode == "ring"
        setShowWhenLocked(wake || mode == "answer")
        setTurnScreenOn(wake)
        if (calls.on) { ringing = false; agentRing.over(AgentRing.IN_CALL); Notif.stopRing(this); render(); return }
        if (EspButton.asking) { finish(); return }
        when (mode) {
            "ring" -> { ringing = true; Notif.onRingEnd = onRing; render() }
            "answer" -> { ringing = true; render(); answer() }
            "start" -> { ringing = false; if (i.getBooleanExtra("unlocked", false)) begin() else ask(tr("Llamar a %s", petRoster.name()), Sit.CALL) { finish() } }
            else -> finish()
        }
    }

    private fun answer() { if (calls.onBoard || EspButton.asking) { finish(); return }; reason = Notif.takeReason() ?: reason ?: ""; Notif.stopRing(this, false); agentRing.picking(); ask(tr("Contestar"), Sit.ANSWER) { unanswered(); finish() } }
    /** Has querido contestar, pero la llamada no ha empezado: el motivo se queda en un aviso. */
    private fun unanswered() { if (!ringing) return; agentRing.over(AgentRing.FAILED); Notif.missed(this, reason.orEmpty()) }
    private fun ask(title: String, sit: Sit, no: () -> Unit) {
        if (asking) return
        asking = true
        window.decorView.post { if (!isFinishing) Gate.open(this, title, sit, ok = { asking = false; begin() }, no = { asking = false; no() }) else asking = false }
    }
    private fun begin() {
        if (calls.onBoard || EspButton.asking) { finish(); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED && !Notif.locked(this) && !asking) {
            asking = true; appSettings.setAskedMic(); requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1); return }
        go()
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { asking = false; go() }
    private fun go() {
        if (calls.onBoard || EspButton.asking) { finish(); return }
        val e = OpenClaw.unlock(); if (e != null) unanswered()
        ringing = false; shown = ""
        if (e != null) { android.widget.Toast.makeText(this, e, android.widget.Toast.LENGTH_LONG).show(); finish(); return }
        agentRing.answered(); calls.start(reason); reason = null; PetService.sync(this); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); render()
        // Si la huella se quedó a medias en otra pantalla, la llamada tiene que verse igualmente.
        h.postDelayed({ if (!front && !isFinishing && calls.on && !calls.onBoard) startActivity(resume(this)) }, 500)
    }

    private var front = false
    override fun onResume() { super.onResume(); front = true }
    override fun onPause() { super.onPause(); front = false }
    override fun onStart() { super.onStart(); Screens.call = true; h.post(tick); h.post(pulse) }
    override fun onStop() { super.onStop(); Screens.call = false; h.removeCallbacks(tick); h.removeCallbacks(pulse) }
    override fun onDestroy() { if (Notif.onRingEnd === onRing) Notif.onRingEnd = null; super.onDestroy() }
    @Deprecated("Atrás minimiza")
    override fun onBackPressed() = leave()
    private fun leave() { if (ringing && !calls.onBoard && !EspButton.asking) { agentRing.over(AgentRing.DECLINED); Notif.stopRing(this) }; finish() }

    private fun render() {
        if (calls.onBoard || EspButton.asking) { finish(); return }
        val c = calls.now
        if (c == null && !ringing) {
            if (!asking) { finish(); return }
            top.text = tr("Pon la huella para empezar"); Art.show(face, Mood.IDLE); note.text = ""; return
        }
        val key = if (c == null) "ring" else "call${c.muted}"
        if (key != shown) {
            shown = key; buttons.removeAllViews()
            val v = if (c == null) listOf(
                button(tr("Rechazar"), R.color.hang, R.color.onhang, h = 80, r = 40) { leave() } to 1f, button(tr("Contestar"), R.color.secondary, R.color.onsecondary, R.drawable.i_call, 80, 28) { answer() } to 1f)
            else listOf(
                button(if (c.muted) tr("Activar micro") else tr("Silenciar"), if (c.muted) R.color.secondary else R.color.high, if (c.muted) R.color.onsecondary else R.color.on, if (c.muted) R.drawable.i_micoff else R.drawable.i_mic, 80, 28) { if (!calls.onBoard) calls.toggleMute() } to 1f,
                button(tr("Colgar"), R.color.hang, R.color.onhang, h = 80, r = 40) { calls.endPhone(); finish() }.apply { textSize = 20f } to 1.5f)
            v.forEachIndexed { i, (x, w) -> x.setPadding(dp(6), dp(4), dp(6), dp(4)); if (i == 0 && c != null) x.textSize = 15f
                buttons.addView(x, LinearLayout.LayoutParams(0, dp(80), w).apply { if (i > 0) marginStart = dp(8) }) }
            down.visibility = if (c == null) View.INVISIBLE else View.VISIBLE; meter.visibility = down.visibility
        }
        val out = if (c == null) emptyList() else (if (BuildConfig.PRUEBA) TestBench.exits() else null) ?: callEngine.exits.takeIf { it.size > 1 }.orEmpty()
        val k = "$out${callEngine.exit}"
        if (k != outs) {
            outs = k; exits.removeAllViews(); exits.visibility = if (out.isEmpty()) View.GONE else View.VISIBLE
            if (out.isNotEmpty()) exits.addView(joined(out.map { e -> val on = e == callEngine.exit
                button(e.label, if (on) R.color.sc else R.color.high, if (on) R.color.onsc else R.color.on, h = 56) { if (!calls.onBoard) callEngine.exit(e) }.apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    isSelected = on; contentDescription = if (on) tr("%s, en uso", e.label) else tr("Escuchar por: %s", e.label) } }), LinearLayout.LayoutParams(MATCH, dp(56)))
        }
        val q = if (c == null) null else callSettings.hush()
        if (q != hush || quiet.childCount == 0) {
            hush = q; quiet.removeAllViews(); quiet.visibility = if (q == null) View.GONE else View.VISIBLE
            if (q != null) quiet.addView(button(tr("Cancelación de ruido (software)"), if (q) R.color.secondary else R.color.high, if (q) R.color.onsecondary else R.color.on, if (q) R.drawable.i_check else R.drawable.i_noise, 56, 20) { if (!calls.onBoard) callEngine.hush(!callSettings.hush()); render() }.apply { isSelected = q }, LinearLayout.LayoutParams(MATCH, dp(56)))
        }
        if (c == null) {
            top.text = tr("Te está llamando"); state.text = ""; note.text = ""; caption.text = ""; Art.show(face, Mood.IDLE)
        } else {
            top.text = calls.clock; state.text = c.label; note.text = c.note; caption.text = if (c.muted && c.phase == Mood.IDLE) tr("No te oye hasta que actives el micro.") else c.caption
            Art.show(face, if (c.phase == Mood.TALK && mouth) Mood.IDLE else c.phase)
        }
    }

    companion object {
        private fun i(c: Context, mode: String) = Intent(c, CallActivity::class.java).putExtra("mode", mode).setAction(mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun start(c: Context, unlocked: Boolean = false) = if (calls.onBoard) EspCallActivity.intent(c) else i(c, "start").putExtra("unlocked", unlocked)
        fun resume(c: Context) = if (calls.onBoard) EspCallActivity.intent(c) else i(c, "resume")
        fun ring(c: Context) = i(c, "ring")
        fun answer(c: Context) = i(c, "answer")
    }
}
