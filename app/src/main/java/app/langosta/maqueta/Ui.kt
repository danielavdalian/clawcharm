package app.langosta.maqueta

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()

fun Context.round(color: Int, radius: Int, tl: Boolean = true, tr: Boolean = true, br: Boolean = true, bl: Boolean = true, small: Int = 4): GradientDrawable {
    val r = dp(radius).toFloat(); val s = dp(small).toFloat()
    fun c(b: Boolean) = if (b) r else s
    return GradientDrawable().apply {
        setColor(getColor(color))
        cornerRadii = floatArrayOf(c(tl), c(tl), c(tr), c(tr), c(br), c(br), c(bl), c(bl))
    }
}

fun Context.text(s: String, size: Float = 16f, color: Int = R.color.onv, bold: Boolean = false) = TextView(this).apply {
    text = s; textSize = size; defaultFocusHighlightEnabled = false; setTextColor(getColor(color)); setLineSpacing(0f, 1.15f)
    if (bold) typeface = BOLD
}
val BOLD: Typeface = Typeface.create(Typeface.DEFAULT, 700, false)
fun Context.ripple(d: Drawable) = RippleDrawable(ColorStateList.valueOf(0x33888888), d, null)

fun Context.column(vararg v: View, gap: Int = 0) = stack(LinearLayout.VERTICAL, gap, v)
fun Context.row(vararg v: View, gap: Int = 0) = stack(LinearLayout.HORIZONTAL, gap, v).apply { gravity = Gravity.CENTER_VERTICAL }
private fun Context.stack(o: Int, gap: Int, v: Array<out View>) = LinearLayout(this).apply {
    orientation = o
    v.forEachIndexed { i, x ->
        val lp = (x.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(if (o == LinearLayout.VERTICAL) MATCH else WRAP, WRAP)
        if (i > 0) if (o == LinearLayout.VERTICAL) lp.topMargin = dp(gap) else lp.marginStart = dp(gap)
        addView(x, lp)
    }
}
fun <T : View> T.weight(w: Float = 1f, height: Int = WRAP): T { layoutParams = LinearLayout.LayoutParams(0, height, w); return this }
fun <T : View> T.size(w: Int, h: Int): T { layoutParams = LinearLayout.LayoutParams(w, h); return this }

fun Context.field(hint: String, type: Int, bg: Int = R.color.surface) = android.widget.EditText(this).apply {
    this.hint = hint; textSize = 16f; setTextColor(getColor(R.color.on)); setHintTextColor(getColor(R.color.onv))
    background = if (bg == 0) null else round(bg, 16); setPadding(dp(16), dp(12), dp(16), dp(12)); minHeight = dp(48)
    inputType = android.text.InputType.TYPE_CLASS_TEXT or type
    if (type == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
}
fun Context.card(title: String, sub: String, vararg v: View) =
    column(column(*listOfNotNull(text(title, 18f, R.color.on, true), if (sub.isEmpty()) null else text(sub, 14f)).toTypedArray(), gap = 2).apply { setPadding(dp(4), 0, dp(4), 0) }, *v, gap = 12).apply {
        background = round(R.color.container, 28); setPadding(dp(16), dp(18), dp(16), dp(16)) }
fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

/** Única puerta de entrada a lo que usa la llave de propietario. Una vez dentro no se pide nada más. Sin situación, pide la huella siempre. */
object Gate {
    fun open(a: Activity, title: String, sit: Sit? = null, ok: () -> Unit, no: () -> Unit) {
        if (!Lock.asks(a, sit)) return ok()
        if (!a.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            Toast.makeText(a, tr("Pon un bloqueo de pantalla en el móvil: sin él no abro a tu agente."), Toast.LENGTH_LONG).show()
            no(); return
        }
        val b = BiometricPrompt.Builder(a).setTitle(title).setSubtitle(Prefs.petName(a))
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        b.setConfirmationRequired(false)
        b.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) { Lock.passed(); ok() }
            override fun onAuthenticationError(code: Int, msg: CharSequence?) = no()
        })
    }
}
