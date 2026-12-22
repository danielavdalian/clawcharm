package app.langosta.maqueta

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import java.io.File
import kotlin.math.abs

/** El dibujo de la mascota en cada estado: el de serie, teñido, o el tuyo. */
object Art {
    /** Lado de cada estado y rejilla de la imagen completa: 3 columnas por 2 filas, en el orden de [Mood]. */
    const val SIDE = 512; const val COLS = 3; const val ROWS = 2
    const val W = SIDE * COLS; const val H = SIDE * ROWS
    const val OWN = "own"
    /** Giro del color, en grados, sobre el rojo original. */
    val COLORS = listOf("" to 0f, "naranja" to 20f, "dorada" to 36f, "verde" to 125f, "azul" to 200f, "morada" to 265f, "rosa" to 322f)
    private val BASE = intArrayOf(R.drawable.pet_idle, R.drawable.pet_think, R.drawable.pet_work, R.drawable.pet_talk, R.drawable.pet_err, R.drawable.pet_off)
    private val cache = arrayOfNulls<Bitmap>(6); private val small = arrayOfNulls<Bitmap>(6)
    private var version = 0

    private fun file(c: Context, m: Mood) = File(File(c.filesDir, "mascota").apply { mkdirs() }, "${m.name.lowercase()}.png")
    fun hasOwn(c: Context) = file(c, Mood.IDLE).exists()
    fun hasOwn(c: Context, m: Mood) = file(c, m).exists()
    fun reset(c: Context) { cache.fill(null); small.fill(null); version++; Claw.changed(); Widgets.refresh(c) }
    fun use(c: Context, skin: String) { Prefs.setSkin(c, skin); reset(c) }

    fun of(c: Context, m: Mood): Bitmap = cache[m.ordinal] ?: (own(c, m) ?: stock(c, m, Prefs.skin(c))).also { cache[m.ordinal] = it }
    private fun own(c: Context, m: Mood): Bitmap? {
        if (Prefs.skin(c) != OWN) return null
        BitmapFactory.decodeFile(file(c, m).path)?.let { return it }
        // Un estado que no has subido usa la imagen tranquila; sin conexión, en gris.
        val idle = BitmapFactory.decodeFile(file(c, Mood.IDLE).path) ?: return null
        return if (m == Mood.OFF) paint(idle) { hsv -> hsv[1] *= .1f; hsv[2] = hsv[2] * .7f + .15f } else idle
    }
    fun stock(c: Context, m: Mood, skin: String): Bitmap {
        val b = BitmapFactory.decodeResource(c.resources, BASE[m.ordinal], BitmapFactory.Options().apply { inScaled = false })
        val turn = COLORS.firstOrNull { it.first == skin }?.second ?: 0f
        return if (turn == 0f) b else paint(b) { hsv -> if (hsv[1] > .3f) hsv[0] = (hsv[0] + turn) % 360f }
    }
    private fun paint(b: Bitmap, f: (FloatArray) -> Unit): Bitmap {
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); val hsv = FloatArray(3); val seen = HashMap<Int, Int>()
        for (i in px.indices) { val p = px[i]; if (Color.alpha(p) == 0) continue
            px[i] = if (seen.size < 4000) seen.getOrPut(p) { Color.colorToHSV(p, hsv); f(hsv); Color.HSVToColor(Color.alpha(p), hsv) } else seen[p] ?: run { Color.colorToHSV(p, hsv); f(hsv); Color.HSVToColor(Color.alpha(p), hsv) } }
        return Bitmap.createBitmap(px, b.width, b.height, Bitmap.Config.ARGB_8888)
    }
    /** Para los widgets y los avisos, que solo admiten imágenes pequeñas. */
    fun mini(c: Context, m: Mood): Bitmap = small[m.ordinal] ?: of(c, m).let { b -> val k = 216f / maxOf(b.width, b.height); if (k >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) }.also { small[m.ordinal] = it }
    /** Se llama varias veces por segundo: solo toca la vista si cambia algo. */
    fun show(v: ImageView, m: Mood) { val k = "$version${m.name}"; if (v.tag == k) return; v.tag = k; v.setImageBitmap(of(v.context, m)) }

    // ---- Subir la tuya ----
    class Draft(val faces: Map<Mood, Bitmap>, val size: String, val sheet: Boolean, val opaque: Boolean)

    /** Lo que medía la última imagen leída, antes de reducirla. */
    var original = ""; private set
    fun read(c: Context, u: Uri): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, i, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.isMutableRequired = false
            original = "${i.size.width} × ${i.size.height}"
            val big = maxOf(i.size.width, i.size.height); if (big > 3072) { val k = 3072f / big; d.setTargetSize((i.size.width * k).toInt().coerceAtLeast(1), (i.size.height * k).toInt().coerceAtLeast(1)) }
        }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }.getOrNull()
    fun looksLikeSheet(b: Bitmap) = abs(b.width / b.height.toFloat() - W / H.toFloat()) < .04f

    /** Parte la imagen en estados, le quita el fondo liso si no es transparente y recorta el aire que sobra, igual en todos para que no salte. */
    fun cut(b: Bitmap, sheet: Boolean, only: Mood? = null): Draft {
        val cells = if (sheet) Mood.entries.map { m -> val x = m.ordinal % COLS; val y = m.ordinal / COLS; val w = b.width / COLS; val hh = b.height / ROWS; m to fit(b, Rect(x * w, y * hh, x * w + w, y * hh + hh)) }
            else listOf((only ?: Mood.IDLE) to fit(b, Rect(0, 0, b.width, b.height)))
        // La parte de la casilla que ocupa la imagen: una vertical deja aire a los lados.
        val sw = if (sheet) b.width / COLS else b.width; val sh = if (sheet) b.height / ROWS else b.height; val zk = SIDE / maxOf(sw, sh).toFloat()
        val zw = (sw * zk).toInt().coerceIn(16, SIDE); val zh = (sh * zk).toInt().coerceIn(16, SIDE); val z = Rect((SIDE - zw + 1) / 2, (SIDE - zh + 1) / 2, (SIDE + zw) / 2, (SIDE + zh) / 2)
        var solid = false
        val clean = cells.map { (m, x) -> val px = IntArray(SIDE * SIDE); x.getPixels(px, 0, SIDE, 0, 0, SIDE, SIDE)
            if (!clear(px, z)) { wipe(px, z); if (!clear(px, z)) solid = true }; m to px }
        var box: Rect? = null
        for ((_, px) in clean) bounds(px)?.let { r -> box = box?.apply { union(r) } ?: r }
        val r = box ?: Rect(0, 0, SIDE, SIDE); r.inset(-8, -8); if (!r.intersect(0, 0, SIDE, SIDE)) r.set(0, 0, SIDE, SIDE)
        return Draft(clean.associate { (m, px) -> m to Bitmap.createBitmap(Bitmap.createBitmap(px, SIDE, SIDE, Bitmap.Config.ARGB_8888), r.left, r.top, r.width(), r.height()) }, original, sheet, solid)
    }
    private fun fit(b: Bitmap, from: Rect): Bitmap { val o = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val k = SIDE / maxOf(from.width(), from.height()).toFloat(); val w = from.width() * k; val hh = from.height() * k
        Canvas(o).drawBitmap(b, from, RectF((SIDE - w) / 2, (SIDE - hh) / 2, (SIDE + w) / 2, (SIDE + hh) / 2), Paint(Paint.FILTER_BITMAP_FLAG)); return o }
    private fun clear(px: IntArray, z: Rect): Boolean { var n = 0; for (y in z.top until z.bottom) for (x in z.left until z.right) if (Color.alpha(px[y * SIDE + x]) < 128) n++; return n > z.width() * z.height() / 12 }
    private fun bounds(px: IntArray): Rect? { val r = Rect(SIDE, SIDE, -1, -1)
        for (i in px.indices) if (Color.alpha(px[i]) > 24) { val x = i % SIDE; val y = i / SIDE; if (x < r.left) r.left = x; if (x >= r.right) r.right = x + 1; if (y < r.top) r.top = y; if (y >= r.bottom) r.bottom = y + 1 }
        return r.takeIf { it.right > it.left && it.bottom > it.top } }
    /** Borra desde los bordes hacia dentro todo lo que se parezca al color de las esquinas. */
    private fun wipe(px: IntArray, z: Rect) {
        val e = 6; val corners = listOf(z.left + e to z.top + e, z.right - 1 - e to z.top + e, z.left + e to z.bottom - 1 - e, z.right - 1 - e to z.bottom - 1 - e).map { (x, y) -> px[y * SIDE + x] }.filter { Color.alpha(it) > 200 }
        if (corners.isEmpty()) return
        fun far(a: Int, b: Int) = abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
        // El color que más se repite en las esquinas: así una pose que toque una de ellas no engaña.
        val bg = corners.minBy { x -> corners.sumOf { minOf(far(x, it), 200) } }; if (corners.count { far(it, bg) < 60 } < 2) return
        val q = IntArray(px.size); var n = 0; val seen = BooleanArray(px.size)
        fun add(i: Int) { if (!seen[i] && (Color.alpha(px[i]) < 30 || far(px[i], bg) < 90)) { seen[i] = true; q[n++] = i } }
        for (k in 0 until SIDE) { add(k); add(px.size - 1 - k); add(k * SIDE); add(k * SIDE + SIDE - 1) }
        var i = 0
        while (i < n) { val p = q[i++]; val x = p % SIDE; if (x > 0) add(p - 1); if (x < SIDE - 1) add(p + 1); if (p >= SIDE) add(p - SIDE); if (p < px.size - SIDE) add(p + SIDE) }
        for (k in 0 until n) px[q[k]] = 0
    }
    /** Con una hoja se cambian los seis; con una sola imagen, o es la única o es la de un estado. */
    fun save(c: Context, d: Draft, only: Mood?) {
        if (only == null) Mood.entries.forEach { file(c, it).delete() }
        else if (!hasOwn(c)) Mood.entries.forEach { m -> write(c, m, of(c, m)) } // se parte de la que tienes puesta
        d.faces.forEach { (m, b) -> write(c, m, b) }
        use(c, OWN)
    }
    private fun write(c: Context, m: Mood, b: Bitmap) = file(c, m).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** Qué hace en cada estado: sale en la pantalla y en el prompt. */
    fun pose(m: Mood) = when (m) {
        Mood.IDLE -> tr("tranquila y de frente, con la boca cerrada"); Mood.THINK -> tr("pensativa, mirando hacia arriba"); Mood.WORK -> tr("trabajando concentrada, con una herramienta")
        Mood.TALK -> tr("hablando, con la boca abierta"); Mood.ERR -> tr("apurada, algo ha salido mal"); Mood.OFF -> tr("dormida y con colores apagados")
    }
    fun prompt(who: String) = listOf(
        tr("Dibuja la hoja de imágenes de una mascota para una app de móvil: %s.", who.trim().trimEnd('.').ifEmpty { tr("un personaje sencillo y simpático, a tu elección") }),
        tr("Un solo archivo PNG de exactamente %s × %s píxeles, con fondo transparente. Si no puedes hacerlo transparente, usa un fondo verde liso #00FF00 y no pongas ese color en el personaje.", W, H),
        tr("Es una rejilla invisible de %s columnas y %s filas: seis casillas de %s × %s píxeles, sin líneas, sin huecos y sin texto.", COLS, ROWS, SIDE, SIDE),
        tr("Arriba, de izquierda a derecha: 1) %s; 2) %s; 3) %s.", pose(Mood.IDLE), pose(Mood.THINK), pose(Mood.WORK)),
        tr("Abajo, de izquierda a derecha: 4) %s; 5) %s; 6) %s.", pose(Mood.TALK), pose(Mood.ERR), pose(Mood.OFF)),
        tr("El mismo personaje en las seis: mismo tamaño, colores y posición, de cuerpo entero, centrado y con unos 40 píxeles libres hasta el borde de su casilla. La 1 y la 4 deben ser iguales salvo la boca, porque se alternan para que parezca que habla."),
        tr("Formas simples, contorno marcado y sin sombras en el suelo: se verá a unos 2 centímetros.")).joinToString("\n\n")
}

/** La pestaña de la mascota: tamaño, nombre, color, sus seis estados y la tuya propia. */
class Mascota(private val a: MainActivity) {
    private lateinit var grid: LinearLayout
    private lateinit var colors: LinearLayout
    private lateinit var look: ImageView
    private lateinit var name: EditText
    private lateinit var size: Slider
    private lateinit var pct: TextView
    private lateinit var shown: Check
    private val h = Handler(Looper.getMainLooper())

    fun view(): View {
        grid = a.column(); colors = LinearLayout(a); look = ImageView(a); pct = a.text("", 15f, R.color.on, true)
        val stage = FrameLayout(a).apply { background = Cookie(a.getColor(R.color.surface)); addView(look) }.size(a.dp(156), a.dp(156))
        val top = a.row(stage, View(a).weight(1f, 1), a.main(tr("Subir la tuya"), R.drawable.i_add, 56, 18) { choose(null) }.apply { maxLines = 2 }).apply { gravity = Gravity.BOTTOM; background = a.round(R.color.pc, 36); setPadding(a.dp(12), a.dp(12), a.dp(14), a.dp(14)) }
        shown = a.check(tr("Mostrar la mascota"), tr("Flota sobre tus otras apps. Tócala para abrir el chat. Mantenla pulsada, habla y suelta para mandar un audio. Arrástrala para moverla."), now = { Prefs.pet(a) && android.provider.Settings.canDrawOverlays(a) }) { a.togglePet() }
        size = Slider(a).apply { valueFrom = Prefs.PET_MIN.toFloat(); valueTo = Prefs.PET_MAX.toFloat(); stepSize = 5f; isTickVisible = false; labelBehavior = LabelFormatter.LABEL_GONE; contentDescription = tr("Tamaño")
            addOnChangeListener { _, v, me -> say(v.toInt()); if (me && v.toInt() != Prefs.petSize(a)) { Prefs.setPetSize(a, v.toInt()); Claw.changed() } } }
        name = a.field("Langosta", InputType.TYPE_TEXT_FLAG_CAP_WORDS, 0).apply { setText(own()); filters = arrayOf(android.text.InputFilter.LengthFilter(24)); maxLines = 1; isSingleLine = true; gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 0); contentDescription = tr("Nombre")
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE; setOnFocusChangeListener { _, f -> if (!f) leave() }; setOnEditorActionListener { v, _, _ -> v.clearFocus(); a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); true } }
        val who = a.field(tr("Por ejemplo: un gato astronauta con casco"), InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply { maxLines = 3 }
        val recipe = a.text("", 13f, R.color.on).apply { background = a.round(R.color.surface, 16); setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12)); setTextIsSelectable(true) }
        fun fill() { recipe.text = Art.prompt(who.text.toString()) }
        who.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(e: android.text.Editable?) = fill(); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} ; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
        fill()
        fun part(title: String, sub: String, vararg v: View) = a.column(a.column(a.text(title, 16f, R.color.on, true).apply { isAccessibilityHeading = true }, a.text(sub, 14f), gap = 2).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, *v, gap = 8)
        val v = a.pane(tr("Mascota"), top,
            a.group(shown.view, a.row(a.text(tr("Nombre"), 16f, R.color.on, true), name.weight(1f, a.dp(48)), a.icon(R.drawable.i_edit, size = 20).apply { setOnClickListener { name.requestFocus() } }, gap = 12).apply { setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(4)) }),
            a.column(a.row(a.column(a.text(tr("Tamaño"), 16f, R.color.on, true), a.text(tr("Así se verá sobre las demás apps."), 14f), gap = 2).weight(), pct).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, size),
            part(tr("Color"), tr("De la langosta de serie, o la tuya si has subido una."), HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(colors) }),
            part(tr("Sus seis estados"), tr("Toca uno para cambiar solo esa imagen."), grid),
            a.card(tr("Sube la tuya"), tr("Vale una sola imagen para todos los estados. Si quieres una por estado, sube un PNG con las seis:"), a.text(spec(), 14f, R.color.on).apply { setPadding(a.dp(4), 0, a.dp(4), 0) },
                a.text(tr("Con otra medida de la misma proporción también vale. Si el fondo es liso, se lo quito yo."), 14f).apply { setPadding(a.dp(4), 0, a.dp(4), 0) },
                a.main(tr("Elegir imagen")) { choose(null) }),
            a.card(tr("Prompt para crearla"), tr("Di cómo la quieres, copia el prompt y pégalo en una IA que haga imágenes. Luego sube aquí el resultado."), who, recipe,
                a.row(a.button(tr("Copiar")) { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("prompt", recipe.text.toString())); a.toast(tr("Prompt copiado.")) }.weight(),
                    a.tonal(tr("Compartir")) { a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, recipe.text.toString()), null)) }.weight(), gap = 8)))
        draw(); refresh(); return v
    }
    private fun own() = Prefs.petName(a).takeIf { it != "Langosta" }.orEmpty()
    private fun say(v: Int) { pct.text = "$v %"; val w = a.dp(81 * v / 100); if (look.layoutParams?.width != w) look.layoutParams = FrameLayout.LayoutParams(w, a.dp(72 * v / 100), Gravity.CENTER) }
    /** Lo que puede haber cambiado por otro lado: con tus palabras, desde el aviso o al dar un permiso. */
    fun refresh() { shown.refresh(); Art.show(look, Mood.IDLE)
        val v = (Prefs.petSize(a) / 5 * 5).toFloat(); if (size.value != v) size.value = v; say(v.toInt()); if (!name.hasFocus() && name.text.toString() != own()) name.setText(own()) }
    private fun spec() = tr("%s × %s píxeles, fondo transparente: %s columnas y %s filas de %s × %s.", Art.W, Art.H, Art.COLS, Art.ROWS, Art.SIDE, Art.SIDE) + "\n\n" +
        Mood.entries.joinToString("\n") { "${it.ordinal + 1}. ${it.label}: ${Art.pose(it)}" }

    private fun faces(get: (Mood) -> Bitmap, tap: ((Mood) -> Unit)?) = a.column(*Mood.entries.chunked(3).map { l -> a.row(*l.map { m ->
        a.column(ImageView(a).apply { setImageBitmap(get(m)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; layoutParams = LinearLayout.LayoutParams(MATCH, a.dp(56)) },
            a.text("${m.ordinal + 1}. ${m.label}", 13f, R.color.on, true).apply { gravity = Gravity.CENTER_HORIZONTAL; maxLines = 2 }, gap = 6).apply {
            setPadding(a.dp(4), a.dp(12), a.dp(4), a.dp(10)); val d = a.round(R.color.container, 16); background = if (tap != null) a.ripple(d) else d
            if (tap != null) { isClickable = true; isFocusable = true; setOnClickListener { tap(m) } } }.weight(1f, MATCH) }.toTypedArray(), gap = 6) }.toTypedArray(), gap = 6)

    private fun draw() {
        Art.show(look, Mood.IDLE)
        grid.removeAllViews(); grid.addView(faces({ Art.of(a, it) }) { choose(it) }, LinearLayout.LayoutParams(MATCH, WRAP))
        colors.removeAllViews(); val now = Prefs.skin(a); val hsv = FloatArray(3)
        val l = Art.COLORS.map { it.first } + if (Art.hasOwn(a)) listOf(Art.OWN) else emptyList()
        l.forEachIndexed { i, k -> val on = k == now
            val label = when (k) { "" -> tr("Original"); "naranja" -> tr("Naranja"); "dorada" -> tr("Dorada"); "verde" -> tr("Verde"); "azul" -> tr("Azul"); "morada" -> tr("Morada"); "rosa" -> tr("Rosa"); else -> tr("La tuya") }
            Color.colorToHSV(a.getColor(R.color.coral), hsv); hsv[0] = (hsv[0] + (Art.COLORS.firstOrNull { it.first == k }?.second ?: 0f)) % 360f
            val d = a.round(if (k == Art.OWN) R.color.container else R.color.coral, if (on) 16 else 24).apply { if (k != Art.OWN) setColor(Color.HSVToColor(hsv)); if (on) setStroke(a.dp(3), a.getColor(R.color.on)) }
            val v = android.widget.ImageButton(a).apply { background = a.ripple(d); contentDescription = label; tooltipText = label; isSelected = on; setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8)); scaleType = ImageView.ScaleType.FIT_CENTER
                if (k == Art.OWN) setImageBitmap(BitmapFactory.decodeFile(File(a.filesDir, "mascota/idle.png").path)) else if (on) { setImageResource(R.drawable.i_check); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }
                setOnClickListener { Art.use(a, k); draw() } }
            colors.addView(v, LinearLayout.LayoutParams(a.dp(48), a.dp(48)).apply { if (i > 0) marginStart = a.dp(if (l.size > 7) 8 else 3) }) }
    }

    private var wanted: Mood? = null
    private fun choose(m: Mood?) { wanted = m
        try { @Suppress("DEPRECATION") a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 8) } catch (e: Exception) { a.toast(tr("Este móvil no tiene con qué elegir imágenes.")) } }
    fun save(o: Bundle) { o.putString("wanted", wanted?.name) }
    fun restore(b: Bundle) { wanted = Mood.entries.firstOrNull { it.name == b.getString("wanted") } }
    fun picked(r: Int, d: Intent?) {
        val u = d?.data ?: return; if (r != Activity.RESULT_OK) return
        val only = wanted; a.toast(tr("Preparando la imagen"))
        Thread { val b = Art.read(a, u); val x = b?.takeIf { it.width >= 96 && it.height >= 96 }?.let { runCatching { Art.cut(it, only == null && Art.looksLikeSheet(it), only) }.getOrNull() }
            h.post { if (!a.isDestroyed) when { b == null -> a.toast(tr("No puedo leer esa imagen. Prueba con un PNG.")); x == null -> a.toast(tr("Es demasiado pequeña: %s píxeles.", Art.original)); else -> preview(b, x, only) } } }.start()
    }
    private fun preview(b: Bitmap, d: Art.Draft, only: Mood?) {
        val note = listOfNotNull(tr("Tu imagen mide %s píxeles.", d.size),
            when { only != null -> tr("Cambia solo el estado «%s».", only.label); d.sheet -> tr("La he partido en seis estados."); else -> tr("No tiene la proporción de seis estados, así que uso la misma imagen para todos.") },
            if (d.opaque) tr("El fondo no es transparente ni liso, así que se verá un recuadro.") else null).joinToString(" ")
        val idle = d.faces[Mood.IDLE]
        val box = a.column(a.text(note, 14f), faces({ m -> d.faces[m] ?: if (only != null) Art.of(a, m) else idle!! }, null), gap = 12); box.setPadding(a.dp(20), a.dp(12), a.dp(20), 0)
        val q = a.dialog(tr("¿La uso?")).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(tr("Usarla")) { _, _ -> Art.save(a, d, only); draw(); a.toast(tr("Lista.")) }.setNegativeButton(tr("Cancelar"), null)
        if (only == null && d.sheet) q.setNeutralButton(tr("Es una sola imagen")) { _, _ -> Thread { val x = Art.cut(b, false); h.post { if (!a.isDestroyed) preview(b, x, null) } }.start() }
        q.show()
    }
    /** Al salir se guarda el nombre. */
    fun leave() { if (name.text.toString().trim() != own()) { Prefs.setPetName(a, name.text.toString()); Notif.channels(a); Claw.changed(); PetService.sync(a) } }
}
