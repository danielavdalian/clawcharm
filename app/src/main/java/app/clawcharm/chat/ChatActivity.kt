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
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import kotlin.math.abs

class ChatActivity : Activity() {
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
    /** Hay que sacar el teclado en cuanto la ventana pueda recibirlo. */
    private var typing = false
    /** A toda la pantalla, en vez de los dos tercios de siempre. */
    private var full = false
    private val onClaw: () -> Unit = { render() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        face = ImageView(this)
        state = text("", 14f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        val head = row(badge(face, 52, 34, R.color.pc), column(text(petRoster.name(), 18f, R.color.on, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, state).weight().apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(4) },
            iconButton(R.drawable.i_gear, tr("Abrir la app")) { whole() }, iconButton(R.drawable.i_close, tr("Cerrar el chat")) { finish() },
            iconButton(R.drawable.i_call, tr("Llamar"), R.color.primary, R.color.onprimary, r = 16) { NoteRecorder.detach(this); startActivity(CallActivity.start(this, true)) }, gap = 4)
        (head.getChildAt(1).layoutParams as LinearLayout.LayoutParams).marginStart = dp(12)
        list = column()
        scroll = ScrollView(this).apply { addView(list); isFillViewport = true; clipToPadding = false }
        chips = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row(*listOf(tr("Resumen del día"), tr("¿Qué tienes pendiente?"), tr("¿En qué estás trabajando?")).map { t ->
                button(t, R.color.container, R.color.on, r = 16) { conversation.send(t) }.apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 500, false); strokeWidth = dp(1); strokeColor = tint(R.color.outline) } }.toTypedArray(), gap = 8))
        }
        input = EditText(this).apply {
            hint = tr("Escribe a tu agente"); textSize = 16f; setTextColor(getColor(R.color.on)); setHintTextColor(getColor(R.color.onv))
            background = round(R.color.highest, 28); setPadding(dp(20), dp(14), dp(20), dp(14)); minHeight = dp(56); maxLines = 4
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
        write = row(FrameLayout(this).apply { addView(input, FrameLayout.LayoutParams(MATCH, WRAP)); addView(holding, FrameLayout.LayoutParams(MATCH, MATCH)) }.weight(), micBtn, sendBtn, gap = 8).apply { gravity = Gravity.BOTTOM }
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
        // La cabecera se arrastra: hacia arriba amplía el chat; hacia abajo lo devuelve a su tamaño o, si ya lo tenía, lo cierra.
        val grip = View(this).apply { background = round(R.color.outline, 2); layoutParams = LinearLayout.LayoutParams(dp(32), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL } }
        val top = Grab(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), 0); addView(grip); addView(head, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }) }
        val col = column(top, scroll.also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }, over, write, talk, gap = 12)
        for (v in listOf(scroll, over, write, talk)) (v.layoutParams as LinearLayout.LayoutParams).apply { marginStart = dp(16); marginEnd = dp(16) }
        col.setPadding(0, 0, 0, dp(14)); col.isClickable = true
        panel = col; shape()
        // Al salir el teclado o crecer el campo queda menos sitio: el último mensaje sigue a la vista.
        scroll.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> val was = ob - ot; if (b - t < was && scroll.scrollY + was >= list.height) scroll.post { scroll.scrollTo(0, list.height) } }
        val root = object : FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) {
                // Ampliado o con el teclado abierto ocupa todo el hueco; si no, dos tercios.
                val room = MeasureSpec.getSize(h); val screen = resources.displayMetrics.heightPixels
                (panel.layoutParams as LayoutParams).height = if (full || room < screen * .8f) room - paddingTop - paddingBottom else (room * .66f).toInt()
                super.onMeasure(w, h)
            }
        }
        root.fitsSystemWindows = true
        root.addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        // Un toque fuera sin querer no debe tirar lo que estás grabando.
        root.setOnClickListener { if (!NoteRecorder.on) finish() }
        panel.visibility = View.INVISIBLE
        setContentView(root)
    }

    /** Las esquinas de arriba solo se redondean cuando se ve algo detrás. */
    private fun shape() { panel.background = if (full) round(R.color.container, 0, small = 0) else round(R.color.container, 28, br = false, bl = false, small = 0) }
    /** Amplía el chat a toda la pantalla, o lo devuelve a su tamaño, desde donde lo ha dejado el dedo. Recoge el teclado: con él abierto no se notaría la diferencia. */
    private fun resize(v: Boolean) {
        val from = panel.top + panel.translationY
        full = v; shape(); keys().hideSoftInputFromWindow(input.windowToken, 0); panel.requestLayout()
        panel.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                panel.viewTreeObserver.removeOnPreDrawListener(this)
                // Nunca por encima de su sitio: se vería un hueco debajo.
                panel.translationY = (from - panel.top).coerceAtLeast(0f); panel.animate().translationY(0f).setDuration(180).start(); return true
            }
        })
    }

    private fun keys() = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
    /** Listo para escribir. Tras la huella la ventana tarda un momento en volver a tener el foco, y antes el teclado no sale. */
    private fun type() { input.requestFocus(); typing = true; if (hasWindowFocus()) showKeys() }
    private fun showKeys() { if (typing) { typing = false; input.post { keys().showSoftInput(input, 0) } } }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) showKeys() }

    private fun whole() {
        // Si abrimos el chat desde la app, basta con descubrir la pantalla que ya está detrás.
        if (!intent.getBooleanExtra(FROM_MAIN, false)) {
            startActivity(MainActivity.intent(this), android.app.ActivityOptions.makeCustomAnimation(this, R.anim.up, 0).toBundle())
        }
        finish()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        // Android puede reutilizar la ventana del chat al abrirla por otra vía.
        intent.putExtra(FROM_MAIN, i.getBooleanExtra(FROM_MAIN, false))
    }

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
                    if (up && !full && (d < -dp(56) || d < -slop && q < -dp(500))) resize(true)
                    else if (up && (d > dp(110) || d > slop && q > dp(700))) { if (full) resize(false) else finish() }
                    else panel.animate().translationY(0f).setDuration(160).start()
                }
            }
            return true
        }
    }

    override fun onResume() {
        super.onResume()
        if (unlocked || asking) return
        if (intent.getBooleanExtra("unlocked", false)) { intent.removeExtra("unlocked"); enter(); return }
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
        unlocked = true; panel.visibility = View.VISIBLE
        panel.translationY = dp(60).toFloat(); panel.alpha = 0f; panel.animate().translationY(0f).alpha(1f).setDuration(180).start()
        Screens.chat = true; Notif.cancelMessage(applicationContext, conversation.key); Changes.listen(onClaw)
        type()
    }

    /** Al salir o bloquear el móvil se cierra, y volver pasa otra vez por la huella, si toca. */
    override fun onStop() { super.onStop(); if (unlocked && !isChangingConfigurations) { NoteRecorder.detach(this); NotePlayer.close(); extras.close(); Pictures.close(); finish() } }
    override fun onDestroy() { NoteRecorder.detach(this); if (unlocked) { NotePlayer.close(); extras.close(); Pictures.close() }; Changes.unlisten(onClaw); if (unlocked) Screens.chat = false; super.onDestroy() }

    private fun submit() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) { if (conversation.busy) conversation.abort(); return }
        input.setText(""); conversation.send(t)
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
        lockHint.visibility = if (hand && live && !NoteRecorder.away) View.VISIBLE else View.GONE; chips.visibility = if (hand) View.INVISIBLE else View.VISIBLE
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
        val blank = input.text.isBlank(); val mic = blank && !calls.on
        micBtn.visibility = if (mic) View.VISIBLE else View.GONE; sendBtn.visibility = if (!mic || conversation.busy) View.VISIBLE else View.GONE
        val s = if (conversation.busy && input.text.isBlank()) tr("Parar") else tr("Enviar"); if (sendBtn.contentDescription != s) { sendBtn.contentDescription = s; sendBtn.setImageResource(if (s == tr("Parar")) R.drawable.i_stop else R.drawable.i_send) }
    }

    private fun render() {
        Art.show(face, Presence.mood); state.text = Presence.headline; buttons(); recording()
        val all = conversation.messages
        val before = rows.size
        // Si el historial ha cambiado por detrás, se pinta de nuevo; si solo ha crecido, se añade lo nuevo.
        if (rows.size > all.size || rows.indices.any { rows[it] !== all[it] }) { rows.clear(); list.removeAllViews() }
        if (all.isEmpty()) { val say = if (OpenClaw.owner.on) tr("Escríbele algo para empezar.") else tr("Abriendo la conversación.")
            if (list.childCount == 0) list.addView(text(say, 16f).apply { gravity = Gravity.CENTER; setPadding(0, dp(32), 0, 0) }) else (list.getChildAt(0) as? TextView)?.text = say; return }
        if (rows.isEmpty()) list.removeAllViews()
        for (i in rows.size until all.size) {
            val m = all[i]; rows += m
            list.addView(Bubble(m), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8); gravity = if (m.mine) Gravity.END else Gravity.START })
        }
        var grew = before != rows.size
        for (i in rows.indices) if ((list.getChildAt(i) as Bubble).show() && i == rows.size - 1) grew = true
        // Sin fullScroll: ese, además de bajar, le quita el foco al campo de texto.
        if (grew) scroll.post { scroll.smoothScrollTo(0, list.height) }
    }

    private val extras by lazy { Extras(this, (resources.displayMetrics.widthPixels * .8f).toInt() - dp(32), ::pretty) }
    /** Un mensaje en pantalla: su texto y, debajo, los audios, botones y archivos que traiga. */
    private inner class Bubble(private val m: Msg) : LinearLayout(this@ChatActivity) {
        private val body = text("", 16f, if (m.mine) R.color.onprimary else if (m.local) R.color.onsc else R.color.on).apply {
            maxWidth = (resources.displayMetrics.widthPixels * .8f).toInt() - dp(32); setTextIsSelectable(true); setLinkTextColor(getColor(if (m.mine) R.color.onprimary else R.color.primary)) }
        private var said: String? = null; private var had = ""
        init {
            orientation = VERTICAL; setPadding(dp(16), dp(11), dp(16), dp(12)); addView(body, LayoutParams(WRAP, WRAP))
            background = if (m.mine) round(R.color.primary, 24, br = false, small = 6) else round(if (m.local) R.color.sc else R.color.highest, 24, bl = false, small = 6)
        }
        /** Lo pone al día. Devuelve si trae algo nuevo. */
        fun show(): Boolean {
            val has = m.sounds.joinToString { it.id + it.at } + "|" + extras.mark(m); val new = said != m.text || had != has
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
        private const val FROM_MAIN = "fromMain"
        /** unlocked: solo desde dentro de la app, cuando se acaba de poner la huella. */
        fun intent(c: Context, unlocked: Boolean = false) = Intent(c, ChatActivity::class.java)
            .putExtra("unlocked", unlocked).putExtra(FROM_MAIN, c is MainActivity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
