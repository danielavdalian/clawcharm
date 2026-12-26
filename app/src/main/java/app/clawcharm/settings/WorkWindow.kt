package app.clawcharm.settings

import android.content.DialogInterface
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.TabStopSpan
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.size
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Work
import app.clawcharm.works
import com.google.android.material.progressindicator.CircularProgressIndicator

/** Enseña en directo el cambio que se está haciendo en tu OpenClaw. Cerrarla no lo para: sigue en segundo plano. */
class WorkWindow(private val a: MainActivity) {
    private val h = Handler(Looper.getMainLooper())
    private var d: AlertDialog? = null
    private var draw: () -> Unit = {}
    /** Lo que hay que hacer si se deja en segundo plano. */
    private var away: () -> Unit = {}
    val showing get() = d?.isShowing == true
    private val tick = object : Runnable { override fun run() { draw(); if (works.on) h.postDelayed(this, 1000) } }

    fun open(away: () -> Unit = {}) {
        if (showing || a.isDestroyed || a.isFinishing) return
        this.away = away
        val spin = CircularProgressIndicator(a).apply { isIndeterminate = true; indicatorSize = a.dp(22); trackThickness = a.dp(3); setIndicatorColor(a.getColor(R.color.primary)) }
        val state = a.text("", 15f, R.color.on, true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }; val clock = a.text("", 14f)
        val log = a.text("", 12.5f).apply { typeface = Typeface.MONOSPACE; setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10)) }
        val roll = NestedScrollView(a).apply { addView(log); background = a.round(R.color.lowest, 16) }
        val box = a.column(a.row(spin, state.weight(), clock, gap = 12).apply { minimumHeight = a.dp(40) }, roll.size(MATCH, a.dp(280)), gap = 14).apply { setPadding(a.dp(24), a.dp(16), a.dp(24), 0) }
        val w = a.dialog(works.title).setView(box).setPositiveButton(tr("En segundo plano"), null).show(); d = w
        draw = {
            spin.visibility = if (works.on) View.VISIBLE else View.GONE
            val s = if (works.on) tr("Trabajando en tu OpenClaw") else works.result; if (state.text.toString() != s) state.text = s
            state.setTextColor(a.getColor(if (works.on || works.good) R.color.on else R.color.primary)); clock.text = tr("%s s", works.seconds)
            // Si has subido a leer algo, no te lo mueve.
            val low = roll.scrollY + roll.height >= log.height - a.dp(24)
            log.text = written(); if (low) roll.post { roll.scrollTo(0, log.height) }
            w.getButton(DialogInterface.BUTTON_POSITIVE)?.text = if (works.on) tr("En segundo plano") else tr("Cerrar")
        }
        works.seen = { draw() }
        w.setOnDismissListener { h.removeCallbacks(tick); works.seen = {}; draw = {}; d = null
            if (works.on && !a.isDestroyed && !a.isFinishing) { this.away(); a.toast(tr("Sigue en marcha. Puedes volver a verlo en Ajustes.")) } }
        tick.run()
    }
    fun close() { d?.dismiss() }
    /** La pantalla se va; el cambio, no. */
    fun drop() { d?.setOnDismissListener(null); h.removeCallbacksAndMessages(null); if (showing) { works.seen = {}; d?.dismiss() }; d = null }

    private fun written(): CharSequence { val s = SpannableStringBuilder()
        for (l in works.lines) {
            if (s.isNotEmpty()) s.append('\n')
            val from = s.length; val log = l.state == Work.State.LOG
            s.append(tr("%s s", l.at / 1000)).append('\t').append(when (l.state) { Work.State.RUN -> "…"; Work.State.OK -> "✓"; Work.State.BAD -> "✗"; Work.State.LOG -> "" }).append('\t').append(l.text)
            if (!log && l.took >= 1000) s.append(" · ").append(tr("%s s", l.took / 1000).replace(' ', '\u00a0')); if (l.why.isNotEmpty()) s.append(": ").append(l.why)
            for (x in listOf(TabStopSpan.Standard(a.dp(38)), TabStopSpan.Standard(a.dp(56)), LeadingMarginSpan.Standard(0, a.dp(56)))) s.setSpan(x, from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(ForegroundColorSpan(a.getColor(if (log) R.color.onv else if (l.state == Work.State.BAD) R.color.primary else R.color.on)), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return s }
}
