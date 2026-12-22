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
import android.widget.Button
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

fun Context.text(s: String, size: Float = 16f, color: Int = R.color.mid, bold: Boolean = false) = TextView(this).apply {
    text = s; textSize = size; setTextColor(getColor(color)); setLineSpacing(0f, 1.15f)
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

fun Context.button(s: String, bg: Int = R.color.ink, fg: Int = R.color.white, click: () -> Unit) = Button(this).apply {
    text = s; isAllCaps = false; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; stateListAnimator = null
    setTextColor(getColor(fg)); minHeight = dp(48); minimumHeight = dp(48); minWidth = 0; minimumWidth = 0
    setPadding(dp(18), dp(10), dp(18), dp(10))
    background = ripple(round(bg, 24)); setOnClickListener { click() }
}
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

/** Única puerta de entrada al chat y a la llamada. Una vez dentro no se pide nada más. */
object Gate {
    fun open(a: Activity, title: String, ok: () -> Unit, no: () -> Unit) {
        if (!a.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            Toast.makeText(a, "Este móvil no tiene huella ni bloqueo. En la maqueta te dejo pasar.", Toast.LENGTH_LONG).show()
            ok(); return
        }
        val b = BiometricPrompt.Builder(a).setTitle(title).setSubtitle("Langosta")
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        b.setConfirmationRequired(false)
        b.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) = ok()
            override fun onAuthenticationError(code: Int, msg: CharSequence?) = no()
        })
    }
}
