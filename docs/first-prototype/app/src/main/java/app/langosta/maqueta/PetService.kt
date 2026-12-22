package app.langosta.maqueta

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
import kotlin.math.abs
import kotlin.math.sin

/** Mantiene la langosta encima de las demás apps, y la llamada viva al minimizarla. */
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
    private val onSim: () -> Unit = { render() }
    private val tick = object : Runnable { override fun run() {
        mouth = !mouth; if (pet != null) render()
        h.postDelayed(this, if (Sim.mood == Mood.TALK) 180 else 1000)
    } }

    override fun onBind(i: Intent?) = null
    override fun onCreate() {
        super.onCreate(); wm = getSystemService(WindowManager::class.java)
        foreground(); Sim.listen(onSim); h.post(tick)
    }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { foreground(); update(); return START_STICKY }

    private var notified = ""
    private fun foreground() {
        notified = "${Sim.call != null}"
        val n = Notif.ongoing(this)
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notif.PET, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(Notif.PET, n)
    }

    private fun update() {
        val want = Prefs.pet(this) || Sim.call != null
        if (!want) { stopSelf(); return }
        if (Settings.canDrawOverlays(this)) { if (pet == null) addPet() } else removePet()
        render()
    }

    private fun render() {
        if (Sim.call == null && !Prefs.pet(this)) { stopSelf(); return }
        if (notified != "${Sim.call != null}") foreground()
        val p = pet ?: return
        val m = Sim.mood; val c = Sim.call
        val hide = Sim.chatOpen || Sim.callOpen
        p.visibility = if (hide) View.GONE else View.VISIBLE
        face.setImageResource(if (m == Mood.TALK && mouth) R.drawable.pet_idle else m.face)
        val t = when {
            c != null -> "${c.clock} · ${c.label}"
            Sim.unread -> "Tengo respuesta"
            m == Mood.IDLE -> ""
            else -> m.label
        }
        if (bubble.text.toString() != t) { bubble.text = t; bubble.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }
        p.contentDescription = "Langosta. ${m.label}. $t"
    }

    private fun addPet() {
        face = ImageView(this)
        bubble = text("", 13f, R.color.white, true).apply {
            background = this@PetService.round(R.color.ink, 14); setPadding(dp(10), dp(4), dp(10), dp(5)); maxLines = 1; visibility = View.GONE
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setGravity(Gravity.CENTER_HORIZONTAL); setPadding(dp(4), dp(8), dp(4), dp(4)); clipToPadding = false
            addView(face, LinearLayout.LayoutParams(dp(81), dp(72)))
            addView(bubble, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        }
        val (right, y) = Prefs.spot(this)
        lp = LayoutParams(WRAP, WRAP, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        place(right, y)
        drag(box); wm.addView(box, lp); pet = box
        breath = ValueAnimator.ofFloat(0f, 6.2832f).apply {
            duration = 2600; repeatCount = ValueAnimator.INFINITE; interpolator = null
            addUpdateListener { face.translationY = -abs(sin(it.animatedValue as Float / 2)) * dp(3) }; start()
        }
    }

    private fun bounds() = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else resources.displayMetrics.let { it.widthPixels to it.heightPixels }

    /** Se ancla al borde elegido, así la etiqueta crece hacia dentro de la pantalla. */
    private fun place(right: Boolean, y: Float) {
        lp.gravity = Gravity.TOP or if (right) Gravity.RIGHT else Gravity.LEFT
        lp.x = 0; lp.y = (y.coerceIn(.05f, .82f) * bounds().second).toInt()
    }

    private fun drag(v: View) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moving = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    snap?.cancel(); moving = false; sx = e.rawX; sy = e.rawY
                    ox = if (lp.gravity and Gravity.RIGHT == Gravity.RIGHT) bounds().first - v.width - lp.x else lp.x; oy = lp.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moving && (abs(e.rawX - sx) > slop || abs(e.rawY - sy) > slop)) { moving = true; lp.gravity = Gravity.TOP or Gravity.LEFT }
                    if (moving) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(v, lp) }
                }
                MotionEvent.ACTION_UP -> if (moving) settle(v) else v.performClick()
                MotionEvent.ACTION_CANCEL -> if (moving) settle(v)
            }
            true
        }
        v.setOnClickListener {
            startActivity(if (Sim.call != null) CallActivity.resume(this) else ChatActivity.intent(this))
        }
    }

    private fun settle(v: View) {
        val (w, hh) = bounds(); val right = lp.x + v.width / 2 > w / 2; val y = lp.y.toFloat() / hh
        Prefs.setSpot(this, right, y.coerceIn(.05f, .82f))
        snap = ValueAnimator.ofInt(lp.x, if (right) w - v.width else 0).apply {
            duration = 180
            addUpdateListener { if (pet != null) { lp.x = it.animatedValue as Int; wm.updateViewLayout(v, lp) } }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { if (pet != null && lp.gravity and Gravity.RIGHT != Gravity.RIGHT) { place(right, y); wm.updateViewLayout(v, lp) } }
            }); start()
        }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        pet?.let { val (r, y) = Prefs.spot(this); snap?.cancel(); place(r, y); wm.updateViewLayout(it, lp) }
    }
    private fun removePet() { breath?.cancel(); snap?.removeAllListeners(); snap?.cancel(); pet?.let { wm.removeView(it) }; pet = null }
    override fun onDestroy() { Sim.unlisten(onSim); h.removeCallbacksAndMessages(null); removePet(); super.onDestroy() }

    companion object {
        /** Arranca o para según lo que haya que mostrar. Llamar solo con la app visible. */
        fun sync(c: Context) {
            val i = Intent(c, PetService::class.java)
            if (Prefs.pet(c) || Sim.call != null) c.startForegroundService(i) else c.stopService(i)
        }
    }
}
