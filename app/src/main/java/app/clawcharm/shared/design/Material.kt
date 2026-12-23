package app.clawcharm.shared.design

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.clawcharm.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDragHandleView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.cos
import kotlin.math.sin

// Las piezas de Material 3 que usan todas las pantallas.

fun Context.tint(c: Int) = ColorStateList.valueOf(getColor(c))
fun Context.icon(id: Int, color: Int = R.color.onv, size: Int = 24) = ImageView(this).apply {
    setImageResource(id); imageTintList = tint(color); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }.size(dp(size), dp(size))

fun Context.button(s: String, bg: Int = R.color.secondary, fg: Int = R.color.onsecondary, icon: Int = 0, h: Int = 48, r: Int = h / 2, click: () -> Unit) = MaterialButton(this).apply {
    text = s; isAllCaps = false; textSize = if (h > 60) 17f else 15f; typeface = BOLD; letterSpacing = 0f; insetTop = 0; insetBottom = 0; stateListAnimator = null
    minHeight = dp(h); minimumHeight = dp(h); minWidth = dp(48); minimumWidth = dp(48); cornerRadius = dp(r); setPadding(dp(18), dp(8), dp(18), dp(8))
    paint(bg, fg); if (icon != 0) { setIconResource(icon); iconSize = dp(if (h > 60) 24 else 20); iconPadding = dp(if (h > 60) 4 else 8); iconGravity = if (h > 60) MaterialButton.ICON_GRAVITY_TEXT_TOP else MaterialButton.ICON_GRAVITY_TEXT_START }
    // Con el icono arriba, el texto queda descentrado hasta que se coloca por segunda vez.
    if (icon != 0 && h > 60) addOnLayoutChangeListener(object : View.OnLayoutChangeListener { override fun onLayoutChange(v: View, a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, i: Int) { removeOnLayoutChangeListener(this); post { requestLayout() } } })
    setOnClickListener { click() }
}
fun MaterialButton.paint(bg: Int, fg: Int) {
    val st = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
    backgroundTintList = ColorStateList(st, intArrayOf(context.getColor(R.color.highest), context.getColor(bg)))
    ColorStateList(st, intArrayOf(context.getColor(R.color.onv), context.getColor(fg))).let { setTextColor(it); iconTint = it }
}
/** Botón de menor peso. */
fun Context.tonal(s: String, icon: Int = 0, h: Int = 48, r: Int = h / 2, click: () -> Unit) = button(s, R.color.sc, R.color.onsc, icon, h, r, click)
fun Context.main(s: String, icon: Int = 0, h: Int = 48, r: Int = h / 2, click: () -> Unit) = button(s, R.color.primary, R.color.onprimary, icon, h, r, click)

/** Botón de solo icono: el nombre lo oye quien usa lector de pantalla. */
fun Context.iconButton(id: Int, label: String, bg: Int = 0, fg: Int = R.color.on, s: Int = 48, r: Int = s / 2, click: () -> Unit) = ImageButton(this).apply {
    setImageResource(id); imageTintList = tint(fg); contentDescription = label; tooltipText = label; setPadding(0, 0, 0, 0); scaleType = ImageView.ScaleType.CENTER
    val d = if (bg == 0) null else round(bg, r)
    background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x33888888), d, if (d == null) round(R.color.on, r) else null)
    setOnClickListener { click() } }.size(dp(s), dp(s))

/** Botones pegados: solo se redondean las esquinas de los extremos. */
fun Context.joined(l: List<MaterialButton>, r: Int = 20) = LinearLayout(this).apply {
    l.forEachIndexed { i, b -> val a = dp(if (i == 0) r else 6).toFloat(); val z = dp(if (i == l.size - 1) r else 6).toFloat()
        b.shapeAppearanceModel = ShapeAppearanceModel.builder().setTopLeftCornerSize(a).setBottomLeftCornerSize(a).setTopRightCornerSize(z).setBottomRightCornerSize(z).build()
        b.setPadding(dp(6), 0, dp(6), 0); addView(b, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = dp(2) }) } }

/** La forma ondulada que va detrás de la mascota. */
class Cookie(color: Int, private val n: Int = 9, private val a: Float = .028f) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }; private val path = Path()
    override fun onBoundsChange(b: Rect) { path.reset(); val s = minOf(b.width(), b.height()).toFloat()
        for (i in 0 until 240) { val t = 2 * Math.PI * i / 240; val r = s * ((.5 - a) + a * cos(n * t)); val x = (b.exactCenterX() + r * sin(t)).toFloat(); val y = (b.exactCenterY() - r * cos(t)).toFloat(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        path.close() }
    override fun draw(c: Canvas) = c.drawPath(path, p)
    override fun setAlpha(v: Int) { p.alpha = v }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Deprecated("Lo pide Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
/** La mascota sobre su forma. [w]: ancho del dibujo. */
fun Context.badge(face: ImageView, side: Int, w: Int, color: Int, n: Int = 9) = FrameLayout(this).apply {
    background = Cookie(getColor(color), n); (face.parent as? android.view.ViewGroup)?.removeView(face)
    addView(face, FrameLayout.LayoutParams(dp(w), dp(w * 8 / 9), Gravity.CENTER)) }.size(dp(side), dp(side))

// ---- Listas agrupadas ----
private fun Context.part(c: Int, first: Boolean, last: Boolean): GradientDrawable = round(c, 20, first, first, last, last, 6)
/** Filas unidas: redondas por fuera, casi rectas por dentro. */
fun Context.group(vararg v: View, color: Int = R.color.container) = column(*v, gap = 2).apply {
    v.forEachIndexed { i, x -> val d = context.part(if (x.isSelected) R.color.pc else color, i == 0, i == v.size - 1); x.background = if (x.isClickable) ripple(d) else d } }
fun Context.heading(s: String) = text(s, 14f, R.color.primary, true).apply { setPadding(dp(4), 0, dp(4), 0); isAccessibilityHeading = true }
fun Context.section(title: String, vararg v: View) = column(heading(title), group(*v), gap = 8)
private fun Context.dot(id: Int) = FrameLayout(this).apply { background = round(R.color.sc, 20); addView(icon(id, R.color.onsc, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)) }.size(dp(40), dp(40))

/** Una fila: icono, nombre, lo que tiene puesto y, a la derecha, una flecha o un interruptor. */
fun Context.item(label: String, value: TextView? = null, icon: Int = 0, end: View? = icon(R.drawable.i_right), tap: () -> Unit) =
    row(*listOfNotNull(if (icon == 0) null else dot(icon), column(*listOfNotNull(text(label, 16f, R.color.on, true).apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false) }, value).toTypedArray()).weight(), end).toTypedArray(), gap = 12).apply {
        setPadding(dp(if (icon == 0) 16 else 12), dp(8), dp(14), dp(8)); minimumHeight = dp(if (icon == 0) 56 else 60); isClickable = true; isFocusable = true; setOnClickListener { tap() } }
/** Fila con interruptor. Se pone al día con [Check.refresh]. */
class Check(val view: View, private val s: MaterialSwitch, private val now: () -> Boolean) { fun refresh() { val v = now(); if (s.isChecked != v) s.isChecked = v } }
/** La marca de Material dentro del interruptor, solo cuando está puesto. */
private fun MaterialSwitch.setOnOff() { thumbIconDrawable = android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_checked), context.getDrawable(R.drawable.i_check)); addState(intArrayOf(), android.graphics.drawable.ColorDrawable(0)) }
    thumbIconTintList = context.tint(R.color.primary) }
fun Context.check(label: String, sub: String = "", icon: Int = 0, now: () -> Boolean, set: (Boolean) -> Unit): Check {
    val s = MaterialSwitch(this).apply { setOnOff(); isChecked = now(); isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    val v = item(label, if (sub.isEmpty()) null else text(sub, 14f), icon, s) { set(!now()); s.isChecked = now() }
    v.accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(h: View, i: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(h, i); i.className = "android.widget.Switch"; i.isCheckable = true; @Suppress("DEPRECATION") run { i.isChecked = s.isChecked } } }
    return Check(v, s, now)
}

// ---- Paneles y avisos ----
fun Context.dialog(title: String): MaterialAlertDialogBuilder = MaterialAlertDialogBuilder(this).setTitle(title)
/** Panel que sube desde abajo. */
fun Activity.sheet(title: String, sub: String = "", fill: (LinearLayout, () -> Unit) -> Unit): BottomSheetDialog {
    val d = BottomSheetDialog(this); val body = column()
    body.setPadding(dp(16), 0, dp(16), dp(24))
    body.addView(column(*listOfNotNull(text(title, 24f, R.color.on, true).apply { isAccessibilityHeading = true }, if (sub.isEmpty()) null else text(sub, 14f)).toTypedArray(), gap = 2).apply { setPadding(dp(4), 0, dp(4), dp(16)) })
    fill(body) { d.dismiss() }
    d.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(column(BottomSheetDragHandleView(context), body)) })
    d.behavior.skipCollapsed = true; d.behavior.state = BottomSheetBehavior.STATE_EXPANDED; d.show(); return d
}
/** Elegir uno: sirve para voces, modelos, idiomas y demás. [foot]: acciones al pie. */
fun Activity.choose(title: String, names: List<String>, now: Int, sub: String = "", foot: List<Pair<String, () -> Unit>> = emptyList(), extra: View? = null, set: (Int) -> Unit) = sheet(title, sub) { body, close ->
    body.addView(group(*names.mapIndexed { i, n -> val on = i == now
        row(MaterialRadioButton(this).apply { isChecked = on; isClickable = false; isFocusable = false; minWidth = 0; minHeight = 0; minimumWidth = 0; minimumHeight = 0; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            text(n, 16f, if (on) R.color.onpc else R.color.on, on).weight(), gap = 6).apply { setPadding(dp(10), dp(8), dp(16), dp(8)); minimumHeight = dp(56); isClickable = true; isFocusable = true; isSelected = on
            accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(h: View, x: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(h, x); x.className = "android.widget.RadioButton"; x.isCheckable = true; @Suppress("DEPRECATION") run { x.isChecked = on } } }
            setOnClickListener { close(); set(i) } } }.toTypedArray(), color = R.color.lowest), LinearLayout.LayoutParams(MATCH, WRAP))
    if (extra != null) body.addView(extra, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(20) })
    foot.forEachIndexed { i, (n, f) -> body.addView(tonal(n) { close(); f() }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(if (i == 0) 16 else 8) }) }
}.let {}
