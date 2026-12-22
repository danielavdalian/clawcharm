package app.langosta.maqueta

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class ChatActivity : Activity() {
    private lateinit var panel: View
    private lateinit var face: ImageView
    private lateinit var state: TextView
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private var unlocked = false
    private var asking = false
    private val onSim: () -> Unit = { render() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (resources.getBoolean(R.bool.secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        face = ImageView(this).size(dp(54), dp(48))
        state = text("", 14f)
        val head = row(face, column(text("Langosta", 19f, R.color.ink, true), state).weight(),
            button("Llamar", R.color.blush, R.color.deep) { startActivity(CallActivity.start(this, true)) },
            button("✕", R.color.white, R.color.ink) { finish() }.apply { contentDescription = "Cerrar el chat"; setPadding(0, 0, 0, 0) }.size(dp(48), dp(48)), gap = 8)
        list = column()
        scroll = ScrollView(this).apply { addView(list); isFillViewport = true; clipToPadding = false }
        val chips = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row(*listOf("Resumen del día", "¿Hay correos sin contestar?", "¿Terminó la copia?").map { t ->
                button(t, R.color.pale, R.color.ink) { Sim.send(t) } }.toTypedArray(), gap = 8))
        }
        input = EditText(this).apply {
            hint = "Escribe a tu agente"; textSize = 16f; setTextColor(getColor(R.color.ink)); setHintTextColor(getColor(R.color.mid))
            background = round(R.color.pale, 24); setPadding(dp(18), dp(12), dp(18), dp(12)); minHeight = dp(48); maxLines = 4
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { submit(); true } else false }
        }
        val col = column(head, scroll.also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }, chips,
            row(input.weight(), button("Enviar", R.color.deep) { submit() }, gap = 8), gap = 12)
        col.setPadding(dp(16), dp(16), dp(16), dp(14)); col.isClickable = true
        col.background = round(R.color.white, 24, br = false, bl = false, small = 0)
        panel = col
        val root = object : FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) {
                // Con el teclado abierto ocupa todo el hueco; si no, dos tercios.
                val full = MeasureSpec.getSize(h); val screen = resources.displayMetrics.heightPixels
                (panel.layoutParams as LayoutParams).height = if (full < screen * .8f) full - paddingTop else (full * .66f).toInt()
                super.onMeasure(w, h)
            }
        }
        root.fitsSystemWindows = true
        root.addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        root.setOnClickListener { finish() }
        panel.visibility = View.INVISIBLE
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (unlocked || asking) return
        asking = true
        window.decorView.post {
            Gate.open(this, "Abrir el chat", ok = {
                asking = false; unlocked = true; panel.visibility = View.VISIBLE
                panel.translationY = dp(60).toFloat(); panel.alpha = 0f; panel.animate().translationY(0f).alpha(1f).setDuration(180).start()
                Sim.chatOpen = true; Sim.listen(onSim)
            }, no = { finish() })
        }
    }

    /** Al salir o bloquear el móvil se cierra, y volver pide la huella otra vez. */
    override fun onStop() { super.onStop(); if (unlocked) finish() }
    override fun onDestroy() { Sim.unlisten(onSim); if (unlocked) Sim.chatOpen = false; super.onDestroy() }

    private fun submit() {
        val t = input.text.toString().trim()
        if (t.isEmpty() || Sim.busy) return
        input.setText(""); Sim.send(t)
    }

    private fun render() {
        face.setImageResource(Sim.mood.face); state.text = Sim.mood.label
        val shown = list.childCount
        if (shown > Sim.messages.size) list.removeAllViews()
        for (i in list.childCount until Sim.messages.size) {
            val m = Sim.messages[i]
            val v = text(m.text, 16f, if (m.mine) R.color.white else R.color.ink).apply {
                background = if (m.mine) round(R.color.ink, 18, br = false) else round(R.color.blush, 18, bl = false)
                setPadding(dp(14), dp(10), dp(14), dp(10)); maxWidth = (resources.displayMetrics.widthPixels * .76f).toInt()
            }
            list.addView(v, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8); gravity = if (m.mine) Gravity.END else Gravity.START })
        }
        val last = Sim.messages.last(); val tv = list.getChildAt(list.childCount - 1) as TextView
        val grew = tv.text.length != last.text.length
        if (grew) tv.text = last.text
        if (grew || shown != list.childCount) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    companion object {
        fun intent(c: Context) = Intent(c, ChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
