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
import android.widget.HorizontalScrollView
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
import app.clawcharm.shared.Changes
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.badge
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.icon
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.tint
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import kotlin.math.abs

/** El chat que sale sobre lo que estés haciendo, al tocar la mascota, un aviso o el widget. Hacia arriba pasa a ser [ChatPage], una pantalla de la app. */
open class ChatActivity : Activity() {
    /** Es una pantalla de la app, y no un panel sobre otra. */
    protected open val page = false
    private lateinit var panel: View
    private lateinit var face: ImageView
    private lateinit var state: TextView
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: android.widget.ImageButton
    private lateinit var micBtn: View
    /** Lo de abajo: el campo para escribir o, con un audio fijado o ya grabado, lo que puedes hacer con él. */
    private lateinit var write: View
    private lateinit var talk: LinearLayout
    private lateinit var clock: TextView
    private lateinit var review: ClipView
    private lateinit var hearBtn: View
    /** Mientras mantienes pulsado: cuánto llevas, sobre el campo, y el candado, sobre el micrófono. */
    private lateinit var holding: TextView
    private lateinit var chips: View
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
    private val onClaw: () -> Unit = { render() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        face = ImageView(this)
        state = text("", 14f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        val who = column(text(petRoster.name(), 18f, R.color.on, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, state).weight()
        val call = iconButton(R.drawable.i_call, tr("Llamar"), R.color.primary, R.color.onprimary, r = 16) { NoteRecorder.detach(this); startActivity(CallActivity.start(this, true)) }
        val head = if (page) row(iconButton(R.drawable.i_back, tr("Volver")) { finish() }, badge(face, 44, 28, R.color.pc), who, call, gap = 4)
            else row(badge(face, 52, 34, R.color.pc), who, iconButton(R.drawable.i_gear, tr("Abrir la app")) { startActivity(MainActivity.intent(this), android.app.ActivityOptions.makeCustomAnimation(this, R.anim.up, 0).toBundle()); finish() }, iconButton(R.drawable.i_close, tr("Cerrar el chat")) { finish() }, call, gap = 4)
        (who.layoutParams as LinearLayout.LayoutParams).apply { marginStart = dp(12); marginEnd = dp(4) }
        // Quien no puede arrastrar la cabecera, la toca.
        if (!page) { who.setOnClickListener { expand() }; androidx.core.view.ViewCompat.replaceAccessibilityAction(who, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, tr("Ampliar el chat"), null) }
        list = column()
        scroll = object : ScrollView(this) {
            override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean { if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) follow = false; return super.onInterceptTouchEvent(e) }
            private var tall = 0
            /** Se coloca antes de pintarse: ni al abrirlo ni cuando llega una foto se ve la conversación subir y bajar. */
            override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
                // Al salir el teclado queda menos sitio: si estabas abajo del todo, ahí sigues.
                val end = b - t < tall && scrollY + tall >= list.height
                super.onLayout(ch, l, t, r, b); tall = b - t
                if (!follow && !end) return
                // Mientras se desliza, lo que crezca sigue el mismo camino: un salto a la vez lo dejaría a medias.
                if (now() < glide) { glide = maxOf(glide, now() + 300); post { smoothScrollTo(0, list.height) } } else scrollTo(0, list.height)
            }
        }.apply { addView(list); isFillViewport = true; clipToPadding = false }
        chips = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row(*listOf(tr("Resumen del día"), tr("¿Qué tienes pendiente?"), tr("¿En qué estás trabajando?")).map { t ->
                button(t, R.color.container, R.color.on, r = 16) { conversation.send(t) }.apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 500, false); strokeWidth = dp(1); strokeColor = tint(R.color.outline) } }.toTypedArray(), gap = 8))
        }
        input = EditText(this).apply {
            hint = tr("Escribe a tu agente"); textSize = 16f; setTextColor(getColor(R.color.on)); setHintTextColor(getColor(R.color.onv))
            background = round(R.color.highest, 28); setPadding(dp(20), dp(14), dp(56), dp(14)); minHeight = dp(56); maxLines = 4
            // «Raw»: el teclado sigue ofreciendo enviar, pero el campo parte las líneas y crece hasta maxLines. Con inputType a secas se quedaría en una.
            setRawInputType(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { submit(); true } else false }
        }
        sendBtn = iconButton(R.drawable.i_send, tr("Enviar"), R.color.secondary, R.color.onsecondary, 56, 20) { submit() }
        // Con el dedo se mantiene pulsado; un lector de pantalla solo sabe tocar, y entonces empieza ya fijado.
        micBtn = iconButton(R.drawable.i_mic, tr("Grabar un audio"), R.color.sc, R.color.onsc, 56, 20) { NoteRecorder.start(this, hands = true) }.apply { setOnTouchListener(Hold()) }
        fun pill() = text("", 16f, R.color.on, true).apply { background = round(R.color.highest, 28); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(14), dp(12), dp(14)); minHeight = dp(56); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" }
        holding = pill().apply { visibility = View.GONE; isClickable = true }
        tray = Tray(this, ::pick, ::buttons)
        val clip = iconButton(R.drawable.i_attach, tr("Adjuntar"), fg = R.color.onv) { tray.ask() }
        write = row(FrameLayout(this).apply { addView(input, FrameLayout.LayoutParams(MATCH, WRAP)); addView(clip, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(6), dp(4)) }); addView(holding, FrameLayout.LayoutParams(MATCH, MATCH)) }.weight(), micBtn, sendBtn, gap = 8).apply { gravity = Gravity.BOTTOM }
        clock = pill()
        review = ClipView(this, NotePlayer.MINE, { NoteRecorder.ms }) { it(NoteRecorder.take, null) }.apply { background = round(R.color.highest, 28); setPadding(dp(8), dp(8), dp(16), dp(8)) }
        hearBtn = iconButton(R.drawable.i_stop, tr("Parar y escuchar"), R.color.sc, R.color.onsc, 56, 20) { NoteRecorder.hear() }
        talk = row(iconButton(R.drawable.i_trash, tr("Descartar el audio"), R.color.sc, R.color.onsc, 56, 20) { NoteRecorder.discard() },
            FrameLayout(this).apply { addView(clock, FrameLayout.LayoutParams(MATCH, WRAP)); addView(review, FrameLayout.LayoutParams(MATCH, WRAP)) }.weight(), hearBtn,
            iconButton(R.drawable.i_send, tr("Enviar el audio"), R.color.secondary, R.color.onsecondary, 56, 20) { NoteRecorder.send() }, gap = 8).apply { visibility = View.GONE }
        lockHint = row(text(tr("Desliza hacia arriba para fijar"), 14f, R.color.onsc), icon(R.drawable.i_lock, R.color.onsc, 20), gap = 10).apply { background = round(R.color.sc, 24); setPadding(dp(18), 0, dp(18), 0); visibility = View.GONE }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) = buttons()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val over = FrameLayout(this).apply { addView(chips, FrameLayout.LayoutParams(MATCH, WRAP)); addView(lockHint, FrameLayout.LayoutParams(WRAP, MATCH, Gravity.END)) }
        // La cabecera del panel se arrastra: hacia arriba lo convierte en una pantalla de la app; hacia abajo lo cierra.
        val grip = View(this).apply { background = round(R.color.outline, 2); layoutParams = LinearLayout.LayoutParams(dp(32), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL } }
        val top = if (page) head.apply { setPadding(dp(4), dp(8), dp(16), 0) } else Grab(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), 0); addView(grip); addView(head, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }) }
        val col = column(top, scroll.also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }, over, tray.view, write, talk, gap = 12)
        for (v in listOf(scroll, over, tray.view, write, talk)) (v.layoutParams as LinearLayout.LayoutParams).apply { marginStart = dp(16); marginEnd = dp(16) }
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

    /** Las esquinas de arriba solo se redondean cuando se ve algo detrás. */
    private fun shape() { panel.background = if (page || full) round(R.color.container, 0, small = 0) else round(R.color.container, 28, br = false, bl = false, small = 0) }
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
        lockHint.visibility = if (hand && live && !NoteRecorder.away) View.VISIBLE else View.GONE; suggest()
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

    /** Las sugerencias dejan el sitio a lo que adjuntas. Con el dedo en el micrófono no se mueve nada. */
    private fun suggest() { chips.visibility = if (NoteRecorder.inChat && NoteRecorder.byHand) View.INVISIBLE else if (tray.empty) View.VISIBLE else View.GONE }
    /** Con el campo vacío y una respuesta en marcha, el botón sirve para pararla. Sin nada que enviar ni parar, deja el sitio al micrófono, que en una llamada está ocupado. */
    private fun buttons() {
        // Con el dedo en el micrófono nada cambia de sitio.
        if (NoteRecorder.byHand && NoteRecorder.inChat) { if (sendBtn.visibility == View.VISIBLE) sendBtn.visibility = View.INVISIBLE; return }
        suggest(); val blank = input.text.isBlank() && tray.empty; val mic = blank && !calls.on
        micBtn.visibility = if (mic) View.VISIBLE else View.GONE; sendBtn.visibility = if (!mic || conversation.busy) View.VISIBLE else View.GONE
        val s = if (conversation.busy && blank) tr("Parar") else tr("Enviar"); if (sendBtn.contentDescription != s) { sendBtn.contentDescription = s; sendBtn.setImageResource(if (s == tr("Parar")) R.drawable.i_stop else R.drawable.i_send) }
    }

    private fun render() {
        Art.show(face, Presence.mood); state.text = conversation.uploading?.let { tr("Subiendo: %s", "$it %") } ?: Presence.headline; buttons(); recording()
        val all = conversation.messages
        if (all.isEmpty()) { if (rows.isNotEmpty()) { rows.clear(); list.removeAllViews() }
            val say = if (OpenClaw.owner.on) tr("Escríbele algo para empezar.") else tr("Abriendo la conversación.")
            if (list.childCount == 0) list.addView(text(say, 16f).apply { gravity = Gravity.CENTER; setPadding(0, dp(32), 0, 0) }) else (list.getChildAt(0) as? TextView)?.text = say; return }
        if (rows.isEmpty()) list.removeAllViews()
        val first = rows.isEmpty(); val last = list.getChildAt(list.childCount - 1); val end = scroll.scrollY + scroll.height >= list.height - dp(48)
        // El historial se lee entero cada vez, y casi todo ya está en pantalla: cada mensaje conserva su sitio, sus fotos y sus gráficos, y solo se pinta lo que cambia.
        if (rows.size != all.size || rows.indices.any { rows[it] !== all[it] }) {
            val old = rows.indices.map { list.getChildAt(it) as Bubble }; val was = pair(rows, all); val stay = was.toSet()
            old.forEachIndexed { i, b -> if (i !in stay) list.removeView(b) }; extras.again()
            all.forEachIndexed { i, m -> if (was[i] >= 0) old[was[i]].m = m
                else list.addView(Bubble(m), i, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8); gravity = if (m.mine) Gravity.END else Gravity.START }) }
            rows.clear(); rows += all
        }
        var grew = false; for (i in rows.indices) if ((list.getChildAt(i) as Bubble).show() && i == rows.size - 1) grew = true
        // Lo nuevo se enseña. Si estabas leyendo más arriba y solo crece la respuesta, no se mueve.
        val fresh = grew && list.getChildAt(rows.size - 1) !== last
        if (fresh || grew && end) follow = true
        // Lo que viene del historial ya tiene hora, y no se desliza: puede llegar tarde, con el chat recién abierto.
        if (fresh && !first && all.last().at == 0L) glide = now() + 400
    }

    private val extras by lazy { Extras(this, (resources.displayMetrics.widthPixels * .8f).toInt() - dp(32), resources.displayMetrics.run { ((widthPixels / density).toInt() - 64) * density }.toInt(), ::pretty) }
    /** Un mensaje en pantalla: su texto y, debajo, los audios, botones y archivos que traiga. */
    private inner class Bubble(var m: Msg) : LinearLayout(this@ChatActivity) {
        private val body = text("", 16f, if (m.mine) R.color.onprimary else if (m.local) R.color.onsc else R.color.on).apply {
            maxWidth = (resources.displayMetrics.widthPixels * .8f).toInt() - dp(32); setTextIsSelectable(true); setLinkTextColor(getColor(if (m.mine) R.color.onprimary else R.color.primary)) }
        private var said: String? = null; private var had = ""
        init {
            orientation = VERTICAL; setPadding(dp(16), dp(11), dp(16), dp(12)); addView(body, LayoutParams(WRAP, WRAP))
            background = if (m.mine) round(R.color.primary, 24, br = false, small = 6) else round(if (m.local) R.color.sc else R.color.highest, 24, bl = false, small = 6)
        }
        /** Lo pone al día. Devuelve si trae algo nuevo. */
        fun show(): Boolean {
            val has = m.sounds.joinToString { "${it.id}${it.at}${it.ms}" } + "|" + extras.mark(m); val new = said != m.text || had != has
            if (said != m.text) { said = m.text; body.text = pretty(m.text) }
            if (had != has) {
                had = has; removeViews(1, childCount - 1)
                for (c in m.sounds) addView(ClipView(this@ChatActivity, c.id, { c.ms }, m.mine) { conversation.fetch(c, it) }, LayoutParams(dp(248), WRAP).apply { topMargin = dp(4) })
                for (v in m.kept.flatMap(extras::of)) addView(v, ((v.layoutParams as? LayoutParams) ?: LayoutParams(WRAP, WRAP)).apply { topMargin = dp(8) })
            }
            body.visibility = if (m.text.isEmpty() && childCount > 1) GONE else VISIBLE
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
        return b
    }

    companion object {
        private const val PICK = 9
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
