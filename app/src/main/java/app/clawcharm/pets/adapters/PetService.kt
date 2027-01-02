package app.clawcharm.pets.adapters

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.Screens
import app.clawcharm.calls
import app.clawcharm.calls.ui.CallActivity
import app.clawcharm.chat.ChatActivity
import app.clawcharm.chat.NoteRecorder
import app.clawcharm.conversation
import app.clawcharm.linkSettings
import app.clawcharm.notices.Alarm
import app.clawcharm.notices.Notif
import app.clawcharm.petLook
import app.clawcharm.petRoster
import app.clawcharm.pets.Presence
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.Changes
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.text
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import kotlin.math.abs
import kotlin.math.sin

/** Mantiene la mascota encima de las demás apps, y la llamada viva al minimizarla. */
class PetService : Service() {
    private lateinit var wm: WindowManager
    private val h = Handler(Looper.getMainLooper())
    private var pet: LinearLayout? = null
    private lateinit var face: ImageView
    private lateinit var bubble: TextView
    private lateinit var lp: LayoutParams
    private var breath: ValueAnimator? = null
    private var snap: ValueAnimator? = null
    private var mouth = false
    private val onClaw: () -> Unit = { render() }
    private val tick = object : Runnable { override fun run() {
        mouth = !mouth; if (pet != null) render()
        h.postDelayed(this, if (Presence.mood == Mood.TALK) 180 else 1000)
    } }

    override fun onBind(i: Intent?) = null
    override fun onCreate() {
        super.onCreate(); wm = getSystemService(WindowManager::class.java)
        foreground(); Changes.listen(onClaw); h.post(tick)
    }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        foreground()
        if (i?.action == "summary") { jobs++; conversation.summary { jobs--; h.postDelayed({ update() }, 60_000) } }
        if (i?.action == "hide") petLook.setShown(false)
        OpenClaw.tidy(); OpenClaw.poke(); Alarm.set(this); update(); return START_STICKY
    }

    private var notified = ""
    private fun kind() = "${calls.on}${calls.onBoard}${petLook.shown()}${Presence.mood == Mood.OFF}"
    private var jobs = 0
    private val wanted get() = petLook.shown() || linkSettings.alerts() || calls.on || jobs > 0
    private fun foreground() {
        notified = kind()
        val n = Notif.ongoing(this)
        // El micrófono solo se declara durante una llamada; Android lo muestra en la barra de estado.
        val mic = calls.now?.allowPhoneEars == true && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            if (calls.onBoard) startForeground(Notif.PET, n, base)
            else if (Build.VERSION.SDK_INT >= 30 && (mic || base != 0)) startForeground(Notif.PET, n, base or if (mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            else startForeground(Notif.PET, n)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 34) startForeground(Notif.PET, n, base) else startForeground(Notif.PET, n)
        }
    }

    private fun update() {
        if (!wanted) { stopSelf(); return }
        if (Settings.canDrawOverlays(this) && (petLook.shown() || calls.on)) { if (pet == null) addPet() } else removePet()
        render()
    }

    private fun render() {
        if (!wanted) { stopSelf(); return }
        if (notified != kind()) foreground()
        if (pet != null && !calls.on && !petLook.shown()) removePet()
        else if (pet == null && calls.on && Settings.canDrawOverlays(this)) addPet()
        val p = pet ?: return
        val m = Presence.mood; val c = calls.now
        // Dentro de la propia app taparía los botones; en una llamada sigue, porque es la forma de volver a ella.
        val hide = Screens.chat || Screens.call || Screens.main && c == null && !NoteRecorder.on
        p.visibility = if (hide) View.GONE else View.VISIBLE
        Art.show(face, if (m == Mood.TALK && mouth) Mood.IDLE else m)
        if (size != petLook.size()) resize(p)
        val t = when {
            NoteRecorder.on -> NoteRecorder.label
            c != null -> "${calls.clock} · ${c.label}"
            // Un fallo de ahora importa más que una respuesta de antes.
            m == Mood.ERR -> Presence.status.takeIf { it.length in 1..26 }?.removeSuffix(".") ?: m.label
            conversation.unread -> tr("Tengo respuesta")
            m == Mood.IDLE -> ""
            m == Mood.OFF && !OpenClaw.paired -> tr("Falta conectarla")
            else -> m.label
        }
        if (bubble.text.toString() != t) { bubble.text = t; bubble.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }
        p.contentDescription = "${petRoster.name()}. ${m.label}. $t"
    }

    private fun addPet() {
        face = ImageView(this).apply { defaultFocusHighlightEnabled = false }
        bubble = text("", 14f, R.color.surface, true).apply {
            background = this@PetService.round(R.color.on, 14); setPadding(dp(12), dp(5), dp(12), dp(6)); maxLines = 1; visibility = View.GONE
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setGravity(Gravity.CENTER_HORIZONTAL); setPadding(dp(4), dp(8), dp(4), dp(4)); clipToPadding = false
            addView(face, faceSize())
            minimumWidth = dp(48); minimumHeight = dp(48)
            addView(bubble, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        }
        val (right, y) = petLook.spot()
        lp = LayoutParams(WRAP, WRAP, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        place(right, y)
        box.defaultFocusHighlightEnabled = false; drag(box); wm.addView(box, lp); pet = box
        breath = ValueAnimator.ofFloat(0f, 6.2832f).apply {
            duration = 2600; repeatCount = ValueAnimator.INFINITE; interpolator = null
            addUpdateListener { face.translationY = -abs(sin(it.animatedValue as Float / 2)) * dp(3) }; start()
        }
    }

    private var size = 100
    private fun faceSize(): LinearLayout.LayoutParams { size = petLook.size(); return LinearLayout.LayoutParams(dp(81 * size / 100), dp(72 * size / 100)) }
    /** El dibujo puede ser pequeño; la zona que se toca, no. */
    private fun resize(p: LinearLayout) { face.layoutParams = faceSize(); snap?.cancel(); val (r, y) = petLook.spot(); place(r, y); wm.updateViewLayout(p, lp) }

    private fun bounds() = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else resources.displayMetrics.let { it.widthPixels to it.heightPixels }

    /** Se ancla al borde elegido, así la etiqueta crece hacia dentro de la pantalla. */
    private fun place(right: Boolean, y: Float) {
        lp.gravity = Gravity.TOP or if (right) Gravity.RIGHT else Gravity.LEFT
        lp.x = 0; lp.y = (y.coerceIn(.05f, .82f) * bounds().second).toInt()
    }

    private var talking = false
    private fun drag(v: View) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moving = false
        val far = dp(96)
        // Pulsación larga sin moverla: nota de voz mientras el dedo siga ahí.
        val long = Runnable { if (!moving && !calls.on && OpenClaw.paired) { talking = true; v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); NoteRecorder.press(this) } }
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    snap?.cancel(); moving = false; talking = false; h.removeCallbacks(long); h.postDelayed(long, ViewConfiguration.getLongPressTimeout().toLong()); sx = e.rawX; sy = e.rawY
                    ox = if (lp.gravity and Gravity.RIGHT == Gravity.RIGHT) bounds().first - v.width - lp.x else lp.x; oy = lp.y
                }
                MotionEvent.ACTION_MOVE -> if (talking) NoteRecorder.move(kotlin.math.hypot(e.rawX - sx, e.rawY - sy) > far) else {
                    if (!moving && (abs(e.rawX - sx) > slop || abs(e.rawY - sy) > slop)) { moving = true; h.removeCallbacks(long); lp.gravity = Gravity.TOP or Gravity.LEFT }
                    if (moving) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(v, lp) }
                }
                MotionEvent.ACTION_UP -> { h.removeCallbacks(long); if (talking) { talking = false; NoteRecorder.release(false) } else if (moving) settle(v) else v.performClick() }
                MotionEvent.ACTION_CANCEL -> { h.removeCallbacks(long); if (talking) { talking = false; NoteRecorder.release(true) } else if (moving) settle(v) }
            }
            true
        }
        v.setOnClickListener {
            startActivity(if (calls.on) CallActivity.resume(this) else if (OpenClaw.paired) ChatActivity.intent(this) else MainActivity.intent(this))
        }
    }

    private fun settle(v: View) {
        val (w, hh) = bounds(); val right = lp.x + v.width / 2 > w / 2; val y = lp.y.toFloat() / hh
        petLook.setSpot(right, y.coerceIn(.05f, .82f))
        snap = ValueAnimator.ofInt(lp.x, if (right) w - v.width else 0).apply {
            duration = 180
            addUpdateListener { if (pet != null) { lp.x = it.animatedValue as Int; wm.updateViewLayout(v, lp) } }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { if (pet != null && lp.gravity and Gravity.RIGHT != Gravity.RIGHT) { place(right, y); wm.updateViewLayout(v, lp) } }
            }); start()
        }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c); if (pet != null) { bubble.setTextColor(getColor(R.color.surface)); bubble.background = round(R.color.on, 14) }
        pet?.let { val (r, y) = petLook.spot(); snap?.cancel(); place(r, y); wm.updateViewLayout(it, lp) }
    }
    private fun removePet() { breath?.cancel(); if (talking) { talking = false; NoteRecorder.release(true) }; snap?.removeAllListeners(); snap?.cancel(); pet?.let { wm.removeView(it) }; pet = null }
    override fun onDestroy() { Changes.unlisten(onClaw); h.removeCallbacksAndMessages(null); removePet(); super.onDestroy() }

    companion object {
        /** Arranca o para según lo que haga falta. */
        fun sync(c: Context) {
            val i = Intent(c, PetService::class.java)
            if (petLook.shown() || linkSettings.alerts() || calls.on) try { c.startForegroundService(i) } catch (e: IllegalStateException) { /* Android no deja ahora; lo hará al abrir la app */ }
            else c.stopService(i)
        }
    }
}
