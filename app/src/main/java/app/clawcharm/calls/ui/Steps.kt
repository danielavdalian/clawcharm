package app.clawcharm.calls.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.clawcharm.R
import app.clawcharm.shared.design.BOLD
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.group
import kotlin.math.abs

/** El color de cada paso, el mismo en la lista y en la barra de tiempos. */
private val STEP = listOf(R.color.secondary to R.color.onsecondary, R.color.primary to R.color.onprimary, R.color.highest to R.color.on, R.color.onv to R.color.surface)

/** El número de un paso y la línea que baja hasta el siguiente. */
class Rail(c: Context, private val n: Int, private val last: Boolean) : View(c) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.getColor(R.color.highest) }
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.getColor(STEP[n - 1].first) }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.getColor(STEP[n - 1].second); textAlign = Paint.Align.CENTER; textSize = 16 * c.resources.displayMetrics.density; typeface = BOLD }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(k: Canvas) {
        val w = width.toFloat(); val r = context.dp(12).toFloat(); val t = context.dp(2).toFloat()
        k.drawRoundRect(0f, 0f, w, w, r, r, box); k.drawText("$n", w / 2, w / 2 - (ink.ascent() + ink.descent()) / 2, ink)
        if (!last) k.drawRoundRect(w / 2 - t, w + 2 * t, w / 2 + t, height - 2 * t, t, t, line)
    }
}
/** Un paso: a la izquierda el número y la línea, a la derecha qué pasa y con qué. */
fun Context.step(n: Int, last: Boolean, head: View, note: View, vararg v: View) = LinearLayout(this).apply {
    gravity = Gravity.TOP
    addView(Rail(context, n, last), LinearLayout.LayoutParams(dp(36), MATCH))
    addView(column(column(head, note, gap = 2).apply { setPadding(dp(4), dp(6), dp(4), 0) }, group(*v), gap = 8).apply { setPadding(0, 0, 0, if (last) 0 else dp(20)) }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
}

/** Cuánto pesa cada paso en la espera de la última llamada. */
class Bar(c: Context) : View(c) {
    private var l = emptyList<Pair<Int, Long>>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 13 * c.resources.displayMetrics.density; typeface = BOLD }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun set(v: List<Pair<Int, Long>>) { if (v != l) { l = v; invalidate() } }
    override fun onDraw(k: Canvas) {
        val sum = l.sumOf { it.second }; if (sum <= 0) return
        val gap = context.dp(3).toFloat(); val min = context.dp(28).toFloat(); val r = context.dp(6).toFloat(); val free = width - gap * (l.size - 1) - min * l.size; var x = 0f
        for ((n, ms) in l) { val w = min + free * ms / sum; p.color = context.getColor(STEP[n - 1].first); ink.color = context.getColor(STEP[n - 1].second)
            k.drawRoundRect(RectF(x, 0f, x + w, height.toFloat()), r, r, p); k.drawText("$n", x + w / 2, height / 2f - (ink.ascent() + ink.descent()) / 2, ink); x += w + gap }
    }
}

/** Unas barras que se mueven con tu voz: enseñan que te oye en todo momento, también mientras habla ella. */
class Wave(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.getColor(R.color.primary) }
    private val shape = floatArrayOf(.3f, .5f, .8f, .6f, 1f, .75f, .45f, .8f, .5f, .3f); private var v = 0f
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun level(x: Float) { val n = if (x > v) x else v * .7f + x * .3f; if (kotlin.math.abs(n - v) > .004f) { v = n; invalidate() } }
    override fun onDraw(k: Canvas) {
        val w = context.dp(6).toFloat(); val gap = context.dp(5).toFloat(); var x = (width - w * shape.size - gap * (shape.size - 1)) / 2
        for (s in shape) { val h = maxOf(w, height * s * v); k.drawRoundRect(x, (height - h) / 2, x + w, (height + h) / 2, w / 2, w / 2, p); x += w + gap }
    }
}
