package app.clawcharm.chat

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import app.clawcharm.R
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.tint
import app.clawcharm.shared.language.tr

/** Un audio del chat. [id]: su nombre; el de uno de tu agente es con el que se pide a tu OpenClaw. [ms]: lo que dura, o 0 si no lo dice. [at]: dónde guarda tu OpenClaw uno que mandaste tú. */
class Clip(val id: String, val ms: Long, val at: String = "") {
    /** Lo mandaste tú. */
    val mine get() = id.startsWith(SENT)
    /** El nombre con el que lo guarda el canal, o vacío si lo guarda la conversación. */
    val file get() = if (id.startsWith(KEPT)) id.removePrefix(KEPT) else ""
    companion object {
        private const val SENT = "sent:"; private const val KEPT = "kept:"
        fun kept(file: String) = KEPT + file
        /** El nombre sale del envío: así es el mismo antes y después de que lo cuente tu OpenClaw, y no se corta si está sonando. */
        fun sent(key: String, n: Int = 0) = SENT + key + if (n > 0) ":$n" else ""
    }
}

/** El mando de un audio: ponerlo, pararlo, ir a otro punto y ver por dónde va. [ms]: lo que dura, mientras no se haya abierto. [mine]: va en un globo tuyo, del color principal. */
@android.annotation.SuppressLint("ViewConstructor")
class ClipView(c: Context, private val key: String, private val ms: () -> Long, mine: Boolean = false, get: (done: (ByteArray?, String?) -> Unit) -> Unit) : LinearLayout(c) {
    private val ink = if (mine) R.color.onprimary else R.color.primary
    private val go = c.iconButton(R.drawable.i_play, tr("Escuchar"), ink, if (mine) R.color.primary else R.color.onprimary, 40) { NotePlayer.toggle(c, key, get) }
    private val bar = SeekBar(c).apply {
        progressTintList = tint(c, ink); thumbTintList = tint(c, ink); progressBackgroundTintList = tint(c, if (mine) ink else R.color.outline); splitTrack = false
        contentDescription = tr("Por dónde va el audio")
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, mine: Boolean) { if (mine) { NotePlayer.seek(key, v); show() } }
            override fun onStartTrackingTouch(s: SeekBar) {} ; override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }
    private val time = c.text("", 13f, if (mine) ink else R.color.onv).apply { maxLines = 1; fontFeatureSettings = "tnum" }
    private val tick = Runnable { show() }
    private var icon = 0
    private fun tint(c: Context, v: Int): ColorStateList = c.tint(v)

    init {
        gravity = Gravity.CENTER_VERTICAL
        addView(go); addView(bar, LayoutParams(0, c.dp(40), 1f)); addView(time, LayoutParams(WRAP, WRAP))
        show()
    }
    fun show() {
        val on = NotePlayer.playing(key); val wait = NotePlayer.loading(key); val full = NotePlayer.length(key); val all = if (full > 0) full else ms().toInt(); val at = NotePlayer.at(key)
        val i = if (on) R.drawable.i_pause else if (wait) R.drawable.i_close else R.drawable.i_play
        if (i != icon) { icon = i; go.setImageResource(i); go.contentDescription = if (on) tr("Pausar") else if (wait) tr("Cancelar") else tr("Escuchar") }
        bar.isEnabled = full > 0; bar.max = all.coerceAtLeast(1); bar.progress = at
        time.text = if (wait) tr("Un momento") else if (on || at > 0) NoteRecorder.time(at.toLong()) + " / " + NoteRecorder.time(all.toLong()) else if (all > 0) NoteRecorder.time(all.toLong()) else tr("Audio")
        removeCallbacks(tick); if (on) postDelayed(tick, 200)
    }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); show() }
}
