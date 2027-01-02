package app.clawcharm.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.Screens
import app.clawcharm.calls
import app.clawcharm.calls.ui.CallActivity
import app.clawcharm.conversation
import app.clawcharm.lock.Gate
import app.clawcharm.lock.Lock
import app.clawcharm.lock.Sit
import app.clawcharm.notices.Notif
import app.clawcharm.petRoster
import app.clawcharm.pets.Presence
import app.clawcharm.pets.adapters.Art
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.Changes
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.icon
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.ripple
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.size
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.tint
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.OpenClaw
import kotlin.math.abs

/** El chat que sale sobre lo que estés haciendo, al tocar la mascota, un aviso o el widget. Hacia arriba pasa a ser [ChatPage], una pantalla de la app. */
open class ChatActivity : Activity() {
    /** Es una pantalla de la app, y no un panel sobre otra. */
    protected open val page = false
    private lateinit var panel: View
    /** Lo que hace tu agente, debajo del último mensaje: donde va a salir su respuesta. */
    private lateinit var doing: View
    private lateinit var face: ImageView
    private lateinit var state: TextView
    /** Lo que se ve sin ningún mensaje: el saludo y qué puedes pedirle o, mientras se abre, solo un aviso. */
    private lateinit var hello: View
    private lateinit var pet: ImageView
    private lateinit var hi: TextView
    private lateinit var ask: TextView
    private lateinit var chips: View
    /** Encima del primer mensaje: que se está trayendo lo anterior, o que lo hay. */
    private lateinit var above: TextView
    /** Vuelve al último mensaje. Solo sale si queda lejos, y con otro color si allí hay algo que no has visto. */
    private lateinit var down: ImageView; private var unseen = false
    private lateinit var list: LinearLayout
    /** Todo lo que se desliza: el saludo, los mensajes y lo que hace. */
    private lateinit var flow: View
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: android.widget.ImageButton
    private lateinit var micBtn: android.widget.ImageButton
    /** Lo de abajo: el campo para escribir o, con un audio fijado o ya grabado, lo que puedes hacer con él. */
    private lateinit var write: View
    private lateinit var talk: LinearLayout
    private lateinit var clock: TextView
    private lateinit var review: ClipView
    private lateinit var hearBtn: View
    /** Mientras mantienes pulsado: cuánto llevas, sobre el campo, y el candado, sobre el micrófono. */
    private lateinit var holding: TextView
    private lateinit var lockHint: View
    private val rows = mutableListOf<Msg>()
    private var unlocked = false
    private var asking = false
    /** Se está ampliando: al acabar de crecer se pasa a la app. */
    private var full = false
    /** Lo que has adjuntado y aún no has mandado. */
    private lateinit var tray: Tray
    /** Desde cuándo está delante el selector de archivos, o 0. Mientras tanto el chat no se cierra. */
    private var picking = 0L
    /** El chat se queda abajo del todo aunque crezca, hasta que lo tocas. */
    private var follow = true
    /** Hasta cuándo se baja despacio: solo por un mensaje nuevo que llega con el chat ya abierto. */
    private var glide = 0L
    /** A qué velocidad se desliza la conversación, en puntos por segundo, y cuándo se movió por última vez. */
    private var speed = 0f; private var moved = 0L
    /** Tienes el dedo puesto en ella. */
    private var held = false
    /** La mueve la app para que no se note que ha crecido por arriba. */
    private var fixing = false
    private val onClaw: () -> Unit = { render() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val name = text(petRoster.name(), 17f, R.color.on, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER; isAccessibilityHeading = true }
        val call = ring(R.drawable.i_call, tr("Llamar")) { NoteRecorder.detach(this); startActivity(CallActivity.start(this, true)) }
        val left = if (page) ring(R.drawable.i_back, tr("Volver")) { finish() } else ring(R.drawable.i_close, tr("Cerrar el chat")) { finish() }
        val right = if (page) row(call) else row(ring(R.drawable.i_gear, tr("Abrir la app")) { startActivity(MainActivity.intent(this), android.app.ActivityOptions.makeCustomAnimation(this, R.anim.up, 0).toBundle()); finish() }, call, gap = 8)
        // El nombre queda en el centro de la pantalla, haya uno o dos botones a la derecha.
        val head = FrameLayout(this).apply {
            addView(name, FrameLayout.LayoutParams(MATCH, dp(48)).apply { marginStart = dp(if (page) 56 else 112); marginEnd = marginStart })
            addView(left, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START)); addView(right, FrameLayout.LayoutParams(WRAP, dp(48), Gravity.END)) }
        // Quien no puede arrastrar la cabecera, la toca.
        if (!page) { name.setOnClickListener { expand() }; androidx.core.view.ViewCompat.replaceAccessibilityAction(name, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, tr("Ampliar el chat"), null) }
        fun face(w: Int) = ImageView(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }.size(dp(w), dp(w * 8 / 9))
        face = face(36); state = text("", 16f).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        doing = row(face, state.weight(), gap = 12).apply { setPadding(0, dp(20), 0, dp(4)); visibility = View.GONE }
        pet = face(if (page) 108 else 81)
        hi = text("", 21f, R.color.on).apply { gravity = Gravity.CENTER; typeface = MEDIUM; setPadding(0, dp(if (page) 24 else 16), 0, 0) }; ask = text("", 18f).apply { gravity = Gravity.CENTER }
        chips = column(*listOf(tr("Resumen del día"), tr("¿Qué tienes pendiente?"), tr("¿En qué estás trabajando?")).map { t ->
            button(t, R.color.surface, R.color.on) { conversation.send(t) }.apply { typeface = MEDIUM; strokeWidth = dp(1); strokeColor = tint(R.color.line); layoutParams = LinearLayout.LayoutParams(WRAP, WRAP) } }.toTypedArray(), gap = 8).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(if (page) 32 else 20), 0, 0) }
        hello = column(pet, hi, ask, chips, gap = 2).apply { gravity = Gravity.CENTER; visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }
        // El aire va por dentro: así la barra de desplazamiento queda en el borde de la pantalla y no pisa nada.
        above = text("", 14f).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), dp(8), dp(16), dp(8)); visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
            setOnClickListener { if (conversation.more) conversation.older() else if (conversation.stuck) runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Channel.GUIDE))) } }; isClickable = false }
        list = column(); flow = column(above, hello, list, doing).apply { setPadding(dp(SIDE), 0, dp(SIDE), 0) }
        scroll = object : ScrollView(this) {
            override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean { if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) follow = false; return super.onInterceptTouchEvent(e) }
            override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { held = e.actionMasked != android.view.MotionEvent.ACTION_UP && e.actionMasked != android.view.MotionEvent.ACTION_CANCEL; return super.dispatchTouchEvent(e) }
            private var tall = 0
            /** Se coloca antes de pintarse: ni al abrirlo ni cuando llega una foto se ve la conversación subir y bajar. */
            override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
                // Al salir el teclado queda menos sitio: si estabas abajo del todo, ahí sigues.
                val end = b - t < tall && scrollY + tall >= flow.height
                val stay = if (follow || rows.isEmpty()) null else (0 until list.childCount).map(list::getChildAt).firstOrNull { it.isLaidOut && it.height > 0 && list.top + it.bottom > scrollY } as Slot?; val was = stay?.spot ?: 0
                super.onLayout(ch, l, t, r, b); tall = b - t; removeCallbacks(look); post(look)
                // El saludo se lee desde arriba: con el teclado puede no caber entero.
                if (rows.isEmpty()) return
                if (!follow && !end) {
                    // Lo que estás leyendo no se mueve aunque llegue algo por encima. Si se estaba deslizando, sigue con el mismo impulso; y si ya se paraba, se para aquí: el impulso de antes lo devolvería a donde estaba.
                    val d = if (stay == null || stay.parent !== list) 0 else stay.spot - was
                    if (d != 0) { fixing = true; scrollTo(0, scrollY + d); fixing = false; if (!held) fling(if (now() - moved < 150 && abs(speed) > dp(50)) speed.toInt() else 0) }
                    return
                }
                // Mientras se desliza, lo que crezca sigue el mismo camino: un salto a la vez lo dejaría a medias.
                if (now() < glide) { glide = maxOf(glide, now() + 300); post { smoothScrollTo(0, flow.height) } } else scrollTo(0, flow.height)
            }
        }.apply { addView(flow); isFillViewport = true; clipToPadding = false }
        scroll.setOnScrollChangeListener { _, _, y, _, old ->
            if (!fixing) { val t = now(); speed = if (t - moved in 1..60) (speed + (y - old) * 1000f / (t - moved)) / 2 else 0f; moved = t }
            // También se sube sin tocar, con un teclado o un lector de pantalla.
            if (!fixing && y < old && y + scroll.height < flow.height - dp(48)) follow = false
            look.run()
        }
        down = ring(R.drawable.i_down, tr("Ir al final")) { follow = true; glide = 0; scroll.scrollTo(0, flow.height); scroll.fling(0) }.apply { visibility = View.INVISIBLE }
        input = EditText(this).apply {
            hint = tr("Escribe a tu agente"); textSize = 16f; setTextColor(getColor(R.color.on)); setHintTextColor(getColor(R.color.onv))
            background = null; setPadding(dp(6), dp(12), dp(6), dp(12)); minHeight = dp(48); maxLines = 4
            // «Raw»: el teclado sigue ofreciendo enviar, pero el campo parte las líneas y crece hasta maxLines. Con inputType a secas se quedaría en una.
            setRawInputType(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { submit(); true } else false }
        }
        sendBtn = iconButton(R.drawable.i_send, tr("Enviar"), R.color.on, R.color.surface) { submit() }
        // Con el dedo se mantiene pulsado; un lector de pantalla solo sabe tocar, y entonces empieza ya fijado.
        micBtn = iconButton(R.drawable.i_mic, tr("Grabar un audio")) { NoteRecorder.start(this, hands = true) }.apply { setOnTouchListener(Hold()) }
        fun words() = text("", 16f, R.color.on, true).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(8), dp(12)); minHeight = dp(48); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" }
        // Tapa el campo y el «+», pero no el micrófono, que está debajo del dedo.
        holding = words().apply { background = round(R.color.high, 24); visibility = View.GONE; isClickable = true }
        tray = Tray(this, ::pick, ::buttons)
        val clip = iconButton(R.drawable.i_add, tr("Adjuntar")) { tray.ask() }
        write = bar(FrameLayout(this).apply { addView(row(clip, input.weight()).apply { gravity = Gravity.BOTTOM }, FrameLayout.LayoutParams(MATCH, WRAP)); addView(holding, FrameLayout.LayoutParams(MATCH, MATCH)) }.weight(), micBtn, sendBtn)
        clock = words()
        review = ClipView(this, NotePlayer.MINE, { NoteRecorder.ms }) { it(NoteRecorder.take, null) }.apply { setPadding(dp(4), dp(4), dp(12), dp(4)) }
        hearBtn = iconButton(R.drawable.i_stop, tr("Parar y escuchar")) { NoteRecorder.hear() }
        talk = bar(iconButton(R.drawable.i_trash, tr("Descartar el audio")) { NoteRecorder.discard() },
            FrameLayout(this).apply { addView(clock, FrameLayout.LayoutParams(MATCH, WRAP)); addView(review, FrameLayout.LayoutParams(MATCH, WRAP)) }.weight(), hearBtn,
            iconButton(R.drawable.i_send, tr("Enviar el audio"), R.color.on, R.color.surface) { NoteRecorder.send() }).apply { visibility = View.GONE }
        lockHint = row(text(tr("Desliza hacia arriba para fijar"), 14f, R.color.on), icon(R.drawable.i_lock, R.color.on, 20), gap = 10).apply { background = edge(R.color.high, 24); setPadding(dp(18), 0, dp(18), 0); visibility = View.GONE }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) = buttons()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        // El candado sale por encima de los mensajes: así no se mueve nada al pulsar.
        val stage = FrameLayout(this).apply { addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH)); addView(down, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM)); addView(lockHint, FrameLayout.LayoutParams(WRAP, dp(48), Gravity.END or Gravity.BOTTOM).apply { marginEnd = dp(16) }) }
        // La cabecera del panel se arrastra: hacia arriba lo convierte en una pantalla de la app; hacia abajo lo cierra.
        val grip = View(this).apply { background = round(R.color.outline, 2); layoutParams = LinearLayout.LayoutParams(dp(32), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL } }
        val top = if (page) head.apply { setPadding(dp(16), dp(8), dp(16), 0) } else Grab(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), 0); addView(grip); addView(head, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }) }
        val col = column(top, stage.also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }, tray.view, write, talk, gap = 12)
        for (v in listOf(tray.view, write, talk)) (v.layoutParams as LinearLayout.LayoutParams).apply { marginStart = dp(16); marginEnd = dp(16) }
        col.setPadding(0, 0, 0, dp(14)); col.isClickable = true
        panel = col; shape()
        // Al salir el teclado o crecer el campo queda menos sitio: el último mensaje sigue a la vista.
        val root = object : FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) {
                // Como pantalla o con el teclado abierto ocupa todo el hueco; si no, dos tercios.
                val room = MeasureSpec.getSize(h); val screen = resources.displayMetrics.heightPixels
                (panel.layoutParams as LayoutParams).height = if (page || full || room < screen * .8f) room - paddingTop - paddingBottom else (room * .66f).toInt()
                super.onMeasure(w, h)
            }
        }
        root.fitsSystemWindows = true
        root.addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        // Un toque fuera sin querer no debe tirar lo que estás grabando.
        if (!page) root.setOnClickListener { if (!NoteRecorder.on) finish() }
        panel.visibility = View.INVISIBLE
        setContentView(root)
        // Al cambiar entre claro y oscuro la pantalla se crea otra vez.
        @Suppress("DEPRECATION") (lastNonConfigurationInstance as? Draft ?: passed.takeIf { page })?.let { input.setText(it.text); input.setSelection(input.text.length); tray.put(it.files) }; if (page) passed = null
    }
    private fun draft() = Draft(input.text.toString(), tray.files.toList())
    @Deprecated("Basta para esto")
    override fun onRetainNonConfigurationInstance(): Any = draft()

    /** Un fondo con su borde fino. */
    private fun edge(c: Int, r: Int) = round(c, r).apply { setStroke(dp(1), getColor(R.color.line)) }
    /** Los botones de la cabecera. */
    private fun ring(id: Int, label: String, click: () -> Unit) = iconButton(id, label, click = click).apply { background = ripple(edge(R.color.container, 24)) }
    /** La barra de abajo, con todo dentro. Si el texto crece, los botones se quedan en la última línea. */
    private fun bar(vararg v: View) = row(*v).apply { gravity = Gravity.BOTTOM; background = edge(R.color.high, 28); setPadding(dp(4), dp(4), dp(4), dp(4)) }

    /** Las esquinas de arriba solo se redondean cuando se ve algo detrás. */
    private fun shape() { panel.background = if (page || full) round(R.color.surface, 0, small = 0) else round(R.color.surface, 28, br = false, bl = false, small = 0) }
    /** Crece desde donde lo ha dejado el dedo hasta ocupar la pantalla, y ahí le deja el sitio a [ChatPage], dentro de la app y con lo que tuvieras a medias. */
    private fun expand() {
        if (full || !unlocked) return
        // Un audio a medias, o un archivo que se está leyendo, es de esta ventana: primero se acaba.
        if (NoteRecorder.on || tray.loading) { panel.animate().translationY(0f).setDuration(160).start(); return }
        val from = panel.top + panel.translationY
        full = true; shape(); keys().hideSoftInputFromWindow(input.windowToken, 0); panel.requestLayout()
        panel.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                panel.viewTreeObserver.removeOnPreDrawListener(this)
                // Nunca por encima de su sitio: se vería un hueco debajo.
                panel.translationY = (from - panel.top).coerceAtLeast(0f); panel.animate().translationY(0f).setDuration(180).withEndAction { if (!isFinishing) hand() }.start(); return true
            }
        })
    }
    /** Debajo queda la pantalla principal, para volver a ella. Este panel se cierra solo al quedar tapado. */
    private fun hand() {
        passed = draft()
        startActivities(arrayOf(MainActivity.intent(this), ChatPage.intent(this, true)), android.app.ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())
    }

    private fun now() = android.os.SystemClock.uptimeMillis()
    /** Mira qué queda cerca de lo que se ve: las fotos que hay que poner y, si falta poco para el principio, lo de antes. */
    private val look = Runnable {
        if (far && down.visibility != View.VISIBLE || !far && down.visibility == View.VISIBLE) down.visibility = if (far) View.VISIBLE else View.INVISIBLE
        if (!far) mark(false)
        if (unlocked && rows.isNotEmpty()) { extras.sight(scroll); if (scroll.scrollY < scroll.height * 3 / 2 && conversation.flows) conversation.older() }
    }
    /** El último mensaje queda a más de una pantalla: estás leyendo lo de antes. */
    private val far get() = rows.isNotEmpty() && scroll.scrollY + 2 * scroll.height < flow.height
    private fun mark(on: Boolean) { if (unseen != on) { unseen = on; down.imageTintList = tint(if (on) R.color.primary else R.color.on) } }
    private fun keys() = getSystemService(android.view.inputmethod.InputMethodManager::class.java)

    // ---- Adjuntar ----
    private val tired = Runnable { leave() }
    private fun pick(i: Intent) {
        picking = android.os.SystemClock.elapsedRealtime()
        // Si te vas del selector a otra parte, el chat no se queda abierto detrás.
        panel.postDelayed(tired, 120_000)
        try { @Suppress("DEPRECATION") startActivityForResult(i, if (i.type == "*/*") EXACT else PICK) } catch (e: android.content.ActivityNotFoundException) { picked(); toast(tr("No hay ninguna app para abrirlo.")) }
    }
    private fun picked(): Long { val t = picking; picking = 0; panel.removeCallbacks(tired); return t }
    @Deprecated("Basta para esto")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if ((q == PICK || q == EXACT) && r == RESULT_OK) tray.add(d, q == EXACT) }

    /** El micrófono: graba mientras lo mantienes pulsado y al soltar manda. Hacia arriba lo fija; lejos hacia la izquierda, al soltar lo descarta. */
    private inner class Hold : View.OnTouchListener {
        private var x = 0f; private var y = 0f
        private fun buzz(v: View) = v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; v.isPressed = true; NoteRecorder.start(this@ChatActivity); if (NoteRecorder.on) buzz(v) }
                // Con las coordenadas de la pantalla: al fijarlo, el botón cambia de sitio.
                android.view.MotionEvent.ACTION_MOVE -> { val up = y - e.rawY; val left = x - e.rawX
                    if (up > dp(56) && up > left) { if (NoteRecorder.lock()) buzz(v) } else NoteRecorder.move(left > dp(96)) }
                android.view.MotionEvent.ACTION_UP -> { v.isPressed = false; NoteRecorder.release(false) }
                android.view.MotionEvent.ACTION_CANCEL -> { v.isPressed = false; if (NoteRecorder.byHand) NoteRecorder.hear() }
            }
            return true
        }
    }

    private inner class Grab(c: Context) : LinearLayout(c) {
        private val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop
        private var x = 0f; private var y = 0f; private var speed: android.view.VelocityTracker? = null
        override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
            if (e.action == android.view.MotionEvent.ACTION_DOWN) { x = e.rawX; y = e.rawY }
            return e.action == android.view.MotionEvent.ACTION_MOVE && kotlin.math.abs(e.rawY - y) > slop && kotlin.math.abs(e.rawY - y) > kotlin.math.abs(e.rawX - x)
        }
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            val v = speed ?: android.view.VelocityTracker.obtain().also { speed = it }
            // Con las coordenadas de la pantalla: el panel se mueve con el dedo.
            val s = android.view.MotionEvent.obtain(e); s.setLocation(e.rawX, e.rawY); v.addMovement(s); s.recycle()
            val d = e.rawY - y
            when (e.action) {
                android.view.MotionEvent.ACTION_MOVE -> panel.translationY = if (d > 0) d else d / 3
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    v.computeCurrentVelocity(1000); val q = v.yVelocity; v.recycle(); speed = null; val up = e.action == android.view.MotionEvent.ACTION_UP
                    if (up && !full && (d < -dp(40) || d < -slop && q < -dp(350))) expand()
                    else if (up && (d > dp(110) || d > slop && q > dp(700))) finish()
                    else panel.animate().translationY(0f).setDuration(160).start()
                }
            }
            return true
        }
    }

    override fun onResume() {
        super.onResume()
        // Vuelves del selector: no se pide otra vez la huella, salvo que se haya apagado la pantalla mientras elegías.
        if (picked().let { it > 0 && Lock.darkSince(it) }) leave()
        // Otra ventana del chat ha podido estar encima.
        if (unlocked) { front = this; Screens.chat = true; return }
        if (asking) return
        if (page && ChatPage.passed()) return enter()
        asking = true
        window.decorView.post {
            Gate.open(this, tr("Abrir el chat"), Sit.CHAT, ok = {
                asking = false; enter()
            }, no = { finish() })
        }
    }

    private fun enter() {
        val e = OpenClaw.unlock()
        if (e != null) { android.widget.Toast.makeText(this, e, android.widget.Toast.LENGTH_LONG).show(); startActivity(MainActivity.intent(this)); finish(); return }
        unlocked = true; follow = true; glide = 0; front = this; panel.visibility = View.VISIBLE
        if (!page) { panel.translationY = dp(60).toFloat(); panel.alpha = 0f; panel.animate().translationY(0f).alpha(1f).setDuration(180).start() }
        // El teclado no sale solo: quizá solo quieras leer. Tocar el campo lo abre.
        Screens.chat = true; Notif.cancelMessage(applicationContext, conversation.key); Changes.listen(onClaw)
    }

    /** Al salir o bloquear el móvil, el panel se cierra y la pantalla se vacía. Volver pasa otra vez por la huella, si toca. */
    override fun onStop() { super.onStop(); if (unlocked && picking == 0L && !isChangingConfigurations) { leave(); if (!page) finish() } }
    override fun onDestroy() { panel.removeCallbacks(tired); leave(); super.onDestroy() }
    private fun leave() {
        NoteRecorder.detach(this); if (!unlocked) return
        unlocked = false; panel.visibility = View.INVISIBLE; keys().hideSoftInputFromWindow(input.windowToken, 0)
        Changes.unlisten(onClaw); extras.close(); rows.clear(); list.removeAllViews()
        // Si el chat sigue abierto en otra ventana, lo que comparten es suyo.
        if (front === this) { front = null; NotePlayer.close(); Pictures.close(); Screens.chat = false }
    }

    private fun submit() {
        val t = input.text.toString().trim()
        if (tray.loading) return toast(tr("Espera a que se carguen los archivos."))
        if (t.isEmpty() && tray.empty) { if (conversation.busy) conversation.abort(); return }
        val files = tray.take(); val id = java.util.UUID.randomUUID().toString()
        // Lo que acabas de mandar ya lo tiene el móvil: no hace falta pedirlo para enseñarlo.
        files.filter { it.kind == "image" }.let { l -> val seen = files.filter { it.kind != "audio" }; for (f in l) Pictures.keep(Attached.sent(id, seen.indexOf(f)), f.bytes) }
        files.filter { it.kind == "audio" }.forEachIndexed { i, f -> NotePlayer.keep(Clip.sent(id, i), f.bytes) }
        input.setText(""); conversation.send(t, files = files, id = id)
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        // Al pedirlo se ha soltado el dedo: hay que volver a pulsar.
        if (r.isNotEmpty()) android.widget.Toast.makeText(this, if (r[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) tr("Ya puedes: mantén pulsado el micrófono y habla.") else tr("Falta el permiso del micrófono."), android.widget.Toast.LENGTH_LONG).show()
    }
    /** Pone lo de abajo según cómo va el audio: con el dedo puesto, fijado o ya grabado. */
    private fun recording() {
        val on = NoteRecorder.on && NoteRecorder.inChat; val hand = on && NoteRecorder.byHand; val free = on && !hand; val live = NoteRecorder.step == NoteRecorder.Step.REC
        // Si la pantalla se apaga, el chat se cierra y el audio se pierde.
        if (panel.keepScreenOn != on) { panel.keepScreenOn = on; panel.removeCallbacks(tick); if (on) panel.postDelayed(tick, 500) }
        // Con el dedo puesto, el micrófono no se mueve de debajo: el campo sigue ahí, tapado, y el teclado también.
        input.alpha = if (hand) 0f else 1f; holding.visibility = if (hand) View.VISIBLE else View.GONE
        lockHint.visibility = if (hand && live && !NoteRecorder.away) View.VISIBLE else View.GONE
        if (hand != micBtn.isSelected) { micBtn.isSelected = hand; micBtn.imageTintList = tint(if (hand) R.color.surface else R.color.on); micBtn.background = ripple(round(if (hand) R.color.on else R.color.high, 24)) }
        if (free != (talk.visibility == View.VISIBLE)) {
            if (free) keys().hideSoftInputFromWindow(input.windowToken, 0)
            write.visibility = if (free) View.GONE else View.VISIBLE; talk.visibility = if (free) View.VISIBLE else View.GONE
        }
        if (!on) return
        val time = "● " + NoteRecorder.clock
        if (hand) { holding.text = if (NoteRecorder.away) tr("Suelta para cancelar") else if (live) time + "  " + tr("← para cancelar") else tr("Enviando"); return }
        val done = NoteRecorder.step == NoteRecorder.Step.HEAR
        review.visibility = if (done) View.VISIBLE else View.INVISIBLE; clock.visibility = if (done) View.INVISIBLE else View.VISIBLE; hearBtn.visibility = if (live) View.VISIBLE else View.GONE
        if (done) review.show() else { clock.text = if (live) time else if (NoteRecorder.away) tr("Audio descartado.") else if (NoteRecorder.sending) tr("Enviando") else tr("Un momento"); clock.contentDescription = if (live) tr("Grabando") + " " + NoteRecorder.clock else null }
        for (i in listOf(0, 3)) talk.getChildAt(i).isEnabled = live || done
    }
    private val tick = object : Runnable { override fun run() { recording(); if (panel.keepScreenOn) panel.postDelayed(this, 500) } }

    /** Con el campo vacío y una respuesta en marcha, el botón sirve para pararla. Sin nada que enviar ni parar, deja el sitio al micrófono, que en una llamada está ocupado. */
    private fun buttons() {
        // Con el dedo en el micrófono nada cambia de sitio.
        if (NoteRecorder.byHand && NoteRecorder.inChat) { if (sendBtn.visibility == View.VISIBLE) sendBtn.visibility = View.INVISIBLE; return }
        val blank = input.text.isBlank() && tray.empty; val mic = blank && !calls.on
        micBtn.visibility = if (mic) View.VISIBLE else View.GONE; sendBtn.visibility = if (!mic || conversation.busy) View.VISIBLE else View.GONE
        val s = if (conversation.busy && blank) tr("Parar") else tr("Enviar"); if (sendBtn.contentDescription != s) { sendBtn.contentDescription = s; sendBtn.setImageResource(if (s == tr("Parar")) R.drawable.i_stop else R.drawable.i_send) }
    }

    /** Lo que se cuenta debajo del último mensaje, y con qué cara. Null si no hay nada que contar: está tranquila, su respuesta ya se está escribiendo o el fallo ya sale como mensaje. */
    private fun news(): Pair<Mood, String>? {
        // En una llamada la mascota cuenta la llamada; aquí interesa la conversación.
        val m = if (calls.on) conversation.mood else Presence.mood; val last = conversation.messages.lastOrNull()
        conversation.uploading?.let { return m to tr("Subiendo: %s", "$it %") }
        if (m == Mood.IDLE || m == Mood.ERR && last?.local == true || m == Mood.TALK && last != null && !last.mine && last.text.isNotEmpty()) return null
        return m to if (calls.on) m.label else Presence.headline
    }
    private fun show(v: View, on: Boolean) { val s = if (on) View.VISIBLE else View.GONE; if (v.visibility != s) v.visibility = s }
    private fun say(v: TextView, s: String) { if (v.text.toString() != s) v.text = s }

    private fun render() {
        buttons(); recording()
        val what = news(); val all = conversation.chatRows.let { if (!conversation.busy && untouched(it)) emptyList() else it }; val end = scroll.scrollY + scroll.height >= flow.height - dp(48)
        val up = if (!conversation.loaded) "" else if (conversation.digging || conversation.flows) tr("Cargando lo anterior") else if (conversation.more) tr("Ver lo anterior") else if (conversation.stuck) tr("Para ver lo anterior, actualiza el complemento de Clawcharm en tu OpenClaw.") else ""
        show(above, up.isNotEmpty()); say(above, up); (conversation.more && !conversation.flows && !conversation.digging || conversation.stuck).let { if (above.isClickable != it) { above.isClickable = it; above.setTextColor(getColor(if (it) R.color.primary else R.color.onv)) } }
        if (what != null) { Art.show(face, what.first); say(state, what.second); if (end && doing.visibility != View.VISIBLE) follow = true }
        show(doing, what != null); show(hello, all.isEmpty() && what == null)
        if (all.isEmpty()) {
            if (rows.isNotEmpty()) { rows.clear(); list.removeAllViews() }
            // Hasta que no llega el historial no se sabe si está vacía: saludar antes sería un parpadeo.
            val open = conversation.loaded; for (v in listOf(pet, hi, chips)) show(v, open)
            if (open) { Art.show(pet, Mood.IDLE); say(hi, today()) }; say(ask, if (open) tr("¿En qué te ayudo?") else tr("Abriendo la conversación.")); return
        }
        val first = rows.isEmpty(); val last = list.getChildAt(list.childCount - 1); val away = far
        // El historial se lee entero cada vez, y casi todo ya está en pantalla: cada mensaje conserva su sitio, sus fotos y sus gráficos, y solo se pinta lo que cambia.
        if (rows.size != all.size || rows.indices.any { rows[it] !== all[it] }) {
            val old = rows.indices.map(::slot); val was = pair(rows, all); val stay = was.toSet()
            old.forEachIndexed { i, b -> if (i !in stay) list.removeView(b) }; extras.again()
            all.forEachIndexed { i, m -> if (was[i] >= 0) old[was[i]].bubble.m = m
                else list.addView(Slot(m), i, LinearLayout.LayoutParams(MATCH, WRAP)) }
            // Sin burbujas, lo que separa a uno de otro es el aire que hay entre los dos.
            all.forEachIndexed { i, m -> val v = list.getChildAt(i); val lp = v.layoutParams as LinearLayout.LayoutParams; val gap = dp(if (i == 0) 4 else if (m.mine != all[i - 1].mine) 20 else if (m.mine) 8 else 16); if (lp.topMargin != gap) { lp.topMargin = gap; v.requestLayout() } }
            rows.clear(); rows += all; dates()
        }
        var grew = false; for (i in rows.indices) if (slot(i).bubble.show() && i == rows.size - 1) grew = true
        // Lo nuevo se enseña. Si estabas leyendo más arriba y solo crece la respuesta, no se mueve; y si estás lejos, tampoco con un mensaje suyo.
        val fresh = grew && list.getChildAt(rows.size - 1) !== last
        if (fresh && away && !all.last().mine) mark(true) else if (fresh || grew && end) follow = true
        // Lo que viene del historial ya tiene hora, y no se desliza: puede llegar tarde, con el chat recién abierto.
        if (fresh && follow && !first && all.last().at == 0L) glide = now() + 400
    }

    /** Cada día tiene su frase entera: en otros idiomas no basta con cambiar el nombre del día. */
    private fun today() = listOf(tr("Feliz lunes"), tr("Feliz martes"), tr("Feliz miércoles"), tr("Feliz jueves"), tr("Feliz viernes"), tr("Feliz sábado"), tr("Feliz domingo"))[java.time.LocalDate.now().dayOfWeek.value - 1]

    private fun slot(i: Int) = list.getChildAt(i) as Slot
    /** Entre un día y otro se dice cuál es, y también dónde empieza una conversación nueva: lo de encima, tu agente ya no lo tiene delante. */
    private fun dates() {
        val now = java.time.LocalDate.now(); var day = now
        fun name(d: java.time.LocalDate) = if (d == now) tr("Hoy") else if (d == now.minusDays(1)) tr("Ayer") else java.time.format.DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(Language.locale, if (d.year == now.year) "EEEdMMM" else "dMMMy"), Language.locale).format(d).replaceFirstChar { it.titlecase(Language.locale) }
        // Si lo primero que se ve es de hoy, no hace falta decirlo. Tampoco que empieza una conversación, si no hay otra antes.
        rows.forEachIndexed { i, m -> val d = if (m.at > 0) java.time.Instant.ofEpochMilli(m.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() else now
            slot(i).head(if (m.begins && (i > 0 || conversation.more)) name(d) + (if (m.at > 0) ", " + android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(m.at)) else "") + " · " + tr("Conversación nueva") else if (d != day) name(d) else ""); day = d }
    }
    /** El sitio de un mensaje: él y, si hace falta, la fecha encima. */
    private inner class Slot(m: Msg) : LinearLayout(this@ChatActivity) {
        val bubble = Bubble(m); private var line: TextView? = null
        /** A qué altura está el mensaje. La fecha de encima puede salir después, y no debe empujarlo. */
        val spot get() = list.top + top + bubble.top
        init { orientation = VERTICAL; addView(bubble, LayoutParams(if (m.mine) WRAP else MATCH, WRAP).apply { gravity = Gravity.END }) }
        fun head(s: String) {
            if (s == line?.text?.toString().orEmpty()) return
            if (s.isEmpty()) { removeView(line); line = null; return }
            val v = line ?: text("", 13f).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(16)) }.also { line = it; addView(it, 0, LayoutParams(MATCH, WRAP)) }; v.text = s
        }
    }

    /** Lo ancho que puede ser lo que va dentro de una de tus burbujas. */
    private val snug get() = (resources.displayMetrics.widthPixels * .8f).toInt() - dp(32)
    private val extras by lazy { Extras(this, resources.displayMetrics.run { ((widthPixels / density).toInt() - 2 * SIDE) * density }.toInt(), ::pretty) }
    /** Un mensaje en pantalla: su texto y, debajo, los audios, botones y archivos que traiga. Solo los tuyos llevan burbuja; tu agente escribe sobre el fondo, y los avisos de la app van más apagados. */
    private inner class Bubble(var m: Msg) : LinearLayout(this@ChatActivity) {
        private val body = text("", if (m.local && !m.mine) 14f else 16f, if (m.local && !m.mine) R.color.onv else R.color.on).apply {
            if (m.mine) maxWidth = snug; setTextIsSelectable(true); setLinkTextColor(getColor(if (m.mine) R.color.on else R.color.primary)) }
        private var said: String? = null; private var had = ""; private var pale = m.local && !m.mine
        private var callShown: CallCard? = null
        private var callTitle: TextView? = null
        private var callPending: View? = null
        init {
            orientation = VERTICAL; addView(body, LayoutParams(WRAP, WRAP))
            if (m.mine) background = round(R.color.highest, 22)
            if (m.call != null) {
                background = edge(R.color.container, 18); setPadding(dp(14), dp(12), dp(14), dp(12))
                val icon = ImageView(this@ChatActivity).apply { setImageResource(R.drawable.i_call); imageTintList = tint(R.color.primary); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                val title = text("", 15f, R.color.on, true).apply { setPadding(dp(8), 0, 0, 0); isAccessibilityHeading = true }
                callTitle = title
                addView(row(icon, title).apply { gravity = Gravity.CENTER_VERTICAL; icon.layoutParams = LayoutParams(dp(20), dp(20)) }, 0, LayoutParams(MATCH, WRAP))
                val progress = android.widget.ProgressBar(this@ChatActivity).apply { isIndeterminate = true; indeterminateTintList = tint(R.color.primary); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                val label = text(tr("Resumiendo la llamada…"), 14f, R.color.onv).apply { setPadding(dp(8), 0, 0, 0) }
                callPending = row(progress, label).apply { gravity = Gravity.CENTER_VERTICAL; progress.layoutParams = LayoutParams(dp(16), dp(16)); visibility = GONE }
                addView(callPending, LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                (body.layoutParams as LayoutParams).topMargin = dp(8)
                body.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        }
        private fun showCall(c: CallCard): Boolean {
            if (callShown == c) return false
            callShown = c; callTitle?.text = tr("Llamada de %s", c.duration)
            val pending = c.state == CallCard.State.PENDING
            callPending?.visibility = if (pending) VISIBLE else GONE
            body.visibility = if (pending) GONE else VISIBLE
            body.text = when (c.state) {
                CallCard.State.PENDING -> ""
                CallCard.State.READY -> pretty(c.summary)
                CallCard.State.FAILED -> tr("No se pudo resumir la llamada.")
            }
            body.setTextColor(getColor(if (c.state == CallCard.State.FAILED) R.color.onv else R.color.on))
            return true
        }
        /** Lo pone al día. Devuelve si trae algo nuevo. */
        fun show(): Boolean {
            m.call?.let { return showCall(it) }
            val has = m.sounds.joinToString { "${it.id}${it.at}${it.ms}" } + "|" + extras.mark(m); val new = said != m.text || had != has
            if (said != m.text) { said = m.text; body.text = pretty(m.text) }
            (m.waiting || m.local && !m.mine).let { if (pale != it) { pale = it; body.setTextColor(getColor(if (it) R.color.onv else R.color.on)) } }
            if (had != has) {
                had = has; removeViews(1, childCount - 1)
                for (c in m.sounds) addView(ClipView(this@ChatActivity, c.id, { c.ms }) { conversation.fetch(c, it) }, LayoutParams(dp(232), WRAP).apply { if (m.text.isNotEmpty()) topMargin = dp(6) })
                for (v in m.kept.flatMap { extras.of(it, if (m.mine) snug else MATCH) }) addView(v, ((v.layoutParams as? LayoutParams) ?: LayoutParams(WRAP, WRAP)).apply { topMargin = dp(8) })
            }
            body.visibility = if (m.text.isEmpty() && childCount > 1) GONE else VISIBLE
            // Un audio solo se ajusta más a su burbuja: el botón ya es redondo.
            if (m.mine) { if (body.visibility == GONE && m.sounds.isNotEmpty() && m.kept.isEmpty()) setPadding(dp(4), dp(4), dp(14), dp(4)) else setPadding(dp(16), dp(10), dp(16), dp(11)) }
            for (i in 1 until childCount) (getChildAt(i) as? ClipView)?.show()
            return new
        }
    }

    /** Negritas, código y enlaces; el resto del formato se queda como texto. */
    private fun pretty(s: String): CharSequence {
        val b = android.text.SpannableStringBuilder(s.replace(Regex("(?m)^#{1,6}\\s+(.+)$"), "**$1**").replace(Regex("(?m)^(\\s*)[-*]\\s+"), "$1• "))
        fun mark(re: Regex, skip: Int, span: () -> Any) { while (true) { val m = re.find(b) ?: return; val a = m.range.first; val e = m.range.last + 1
            b.setSpan(span(), a, e, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); b.delete(e - skip, e); b.delete(a, a + skip) } }
        mark(Regex("```[\\s\\S]+?```"), 3) { android.text.style.TypefaceSpan("monospace") }
        mark(Regex("\\*\\*[^*\\n]+\\*\\*"), 2) { android.text.style.StyleSpan(android.graphics.Typeface.BOLD) }
        mark(Regex("`[^`\\n]+`"), 1) { android.text.style.TypefaceSpan("monospace") }
        android.text.util.Linkify.addLinks(b, android.text.util.Linkify.WEB_URLS)
        // Si un punto de una lista ocupa varias líneas, las demás empiezan donde el texto y no debajo del punto.
        for (m in Regex("(?m)^ *• .+$").findAll(b)) b.setSpan(android.text.style.LeadingMarginSpan.Standard(0, dp(10)), m.range.first, m.range.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    companion object {
        private const val PICK = 9
        /** El aire a cada lado de la conversación. */
        private const val SIDE = 20
        private val MEDIUM: android.graphics.Typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 500, false)
        /** Lo que se manda tal como es. */
        private const val EXACT = 10
        /** Lo que tenías a medias en el panel, de camino a la pantalla. */
        private var passed: Draft? = null
        /** La ventana del chat que se está usando. */
        private var front: ChatActivity? = null
        fun intent(c: Context) = Intent(c, ChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** El mismo chat como una pantalla de la app, con su flecha para volver. */
class ChatPage : ChatActivity() {
    override val page = true
    companion object {
        /** Cuándo se ha pasado por la huella para abrirla. Vale una vez y un momento, y no va en el intent: Android lo guarda, y volvería a valer si recrea la pantalla. */
        private var pass = 0L
        internal fun passed(): Boolean { val p = pass; pass = 0; return p > 0 && android.os.SystemClock.elapsedRealtime() - p < 5000 }
        /** [unlocked]: solo desde dentro de la app, cuando se acaba de pasar por la huella. */
        fun intent(c: Context, unlocked: Boolean = false): Intent { pass = if (unlocked) android.os.SystemClock.elapsedRealtime() else 0; return Intent(c, ChatPage::class.java) }
    }
}
