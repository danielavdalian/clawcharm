package app.clawcharm.pets.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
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
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.agentBook
import app.clawcharm.agentNotes
import app.clawcharm.calls
import app.clawcharm.conversation
import app.clawcharm.notices.Notif
import app.clawcharm.petLook
import app.clawcharm.petRoster
import app.clawcharm.petSettings
import app.clawcharm.pets.adapters.Art
import app.clawcharm.pets.adapters.PetKeeper
import app.clawcharm.pets.adapters.PetPhoto
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetLook
import app.clawcharm.pets.domain.PetPrompt
import app.clawcharm.pets.domain.PetRoster
import app.clawcharm.settings.SettingsRows
import app.clawcharm.shared.Changes
import app.clawcharm.shared.design.Check
import app.clawcharm.shared.design.Cookie
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.card
import app.clawcharm.shared.design.check
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.field
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.icon
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.ripple
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.sheet
import app.clawcharm.shared.design.size
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider

/** La pestaña de la mascota: cuál, su nombre, tamaño, color y seis estados, y añadir las tuyas. */
class PetScreen(private val a: MainActivity, private val s: SettingsRows) {
    private lateinit var grid: LinearLayout
    private lateinit var colors: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var title: TextView
    private lateinit var tint: View
    private lateinit var hint: TextView
    private lateinit var each: TextView
    private lateinit var edit: View
    private var drawn = ""
    private lateinit var look: ImageView
    private lateinit var name: EditText
    private lateinit var size: Slider
    private lateinit var pct: TextView
    private lateinit var shown: Check
    private val h = Handler(Looper.getMainLooper())

    fun view(): View {
        grid = a.column(); colors = LinearLayout(a); look = ImageView(a); pct = a.text("", 15f, R.color.on, true)
        val stage = FrameLayout(a).apply { background = Cookie(a.getColor(R.color.surface)); addView(look) }.size(a.dp(156), a.dp(156))
        strip = LinearLayout(a); title = a.text("", 28f, R.color.onpc, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1f) }
        val top = a.row(stage, title.weight(), gap = 16).apply { background = a.round(R.color.pc, 36); setPadding(a.dp(12), a.dp(12), a.dp(18), a.dp(12)) }
        shown = a.check(tr("Mostrar la mascota"), tr("Flota sobre tus otras apps. Tócala para abrir el chat. Mantenla pulsada, habla y suelta para mandar un audio. Arrástrala para moverla."), now = { petLook.shown() && android.provider.Settings.canDrawOverlays(a) }) { a.togglePet() }
        size = Slider(a).apply { valueFrom = PetLook.MIN.toFloat(); valueTo = PetLook.MAX.toFloat(); stepSize = 5f; isTickVisible = false; labelBehavior = LabelFormatter.LABEL_GONE; contentDescription = tr("Tamaño")
            addOnChangeListener { _, v, me -> say(v.toInt()); if (me && v.toInt() != petLook.size()) { petLook.setSize(v.toInt()); Changes.tell() } } }
        name = a.field("Langosta", InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 0).apply { setText(own()); filters = arrayOf(android.text.InputFilter.LengthFilter(PetRoster.NAME_MAX)); maxLines = 1; isSingleLine = true; gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 0); contentDescription = tr("Nombre")
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE; setOnFocusChangeListener { _, f -> if (!f) leave() }; setOnEditorActionListener { v, _, _ -> v.clearFocus(); a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); true } }
        val who = a.field(tr("Por ejemplo: un gato astronauta con casco"), InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply { maxLines = 3 }
        val recipe = a.text("", 13f, R.color.on).apply { background = a.round(R.color.surface, 16); setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12)); setTextIsSelectable(true) }
        fun fill() { recipe.text = PetPrompt.write(who.text.toString()) }
        who.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(e: android.text.Editable?) = fill(); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} ; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
        fill()
        fun part(title: String, sub: String, vararg v: View) = a.column(a.column(a.text(title, 16f, R.color.on, true).apply { isAccessibilityHeading = true }, a.text(sub, 14f), gap = 2).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, *v, gap = 8)
        each = a.text("", 14f); hint = a.text("", 14f)
        fun part(title: String, sub: TextView, vararg v: View) = a.column(a.column(a.text(title, 16f, R.color.on, true).apply { isAccessibilityHeading = true }, sub, gap = 2).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, *v, gap = 8)
        tint = part(tr("Color"), tr("Solo para la langosta."), HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(colors) })
        edit = a.row(a.tonal(tr("Cambiar imagen")) { choose(null, petRoster.current()) }.weight(), a.button(tr("Borrar mascota"), R.color.hang, R.color.onhang, R.drawable.i_trash) { remove() }.weight(), gap = 8)
        val v = a.pane(tr("Mascota"), top,
            part(tr("Tus mascotas"), hint, HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(strip) }),
            a.group(shown.view, a.row(a.text(tr("Nombre"), 16f, R.color.on, true), name.weight(1f, a.dp(48)), a.icon(R.drawable.i_edit, size = 20).apply { setOnClickListener { name.requestFocus() } }, gap = 12).apply { setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(4)) }),
            part(tr("Su configuración"), tr("Solo para esta mascota. Lo que no cambies sale de la general, en Ajustes."), a.group(*s.petRows())),
            a.tonal(tr("Crear un agente con esta mascota"), R.drawable.i_add) { name.clearFocus(); leave(); s.agents.agentWith(petRoster.current()) },
            a.column(a.row(a.column(a.text(tr("Tamaño"), 16f, R.color.on, true), a.text(tr("Así se verá sobre las demás apps."), 14f), gap = 2).weight(), pct).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, size),
            tint, part(tr("Sus seis estados"), each, grid, edit),
            a.card(tr("Añadir una mascota"), tr("Vale una sola imagen para todos los estados. Si quieres una por estado, sube un PNG con las seis:"), a.text(spec(), 14f, R.color.on).apply { setPadding(a.dp(4), 0, a.dp(4), 0) },
                a.text(tr("Con otra medida de la misma proporción también vale. Si el fondo es liso, se lo quito yo."), 14f).apply { setPadding(a.dp(4), 0, a.dp(4), 0) },
                a.main(tr("Elegir imagen")) { choose(null, null) }),
            a.card(tr("Prompt para crearla"), tr("Di cómo la quieres, copia el prompt y pégalo en una IA que haga imágenes. Luego sube aquí el resultado."), who, recipe,
                a.row(a.button(tr("Copiar")) { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("prompt", recipe.text.toString())); a.toast(tr("Prompt copiado.")) }.weight(),
                    a.tonal(tr("Compartir")) { a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, recipe.text.toString()), null)) }.weight(), gap = 8)))
        draw(); refresh(); return v
    }
    private fun own() = petRoster.given(petRoster.current())
    private fun key() = listOf(petRoster.current(), petLook.skin(), Art.stamp, petRoster.all().size).joinToString("|")
    private fun say(v: Int) { pct.text = "$v %"; val w = a.dp(81 * v / 100); if (look.layoutParams?.width != w) look.layoutParams = FrameLayout.LayoutParams(w, a.dp(72 * v / 100), Gravity.CENTER) }
    /** Lo que puede haber cambiado por otro lado: con tus palabras, desde el aviso o al dar un permiso. */
    fun refresh() { shown.refresh(); if (drawn != key()) draw(); title.text = petRoster.name()
        val v = (petLook.size() / 5 * 5).toFloat(); if (size.value != v) size.value = v; say(v.toInt()); if (!name.hasFocus() && name.text.toString() != own()) name.setText(own()) }
    private fun spec() = tr("%s × %s píxeles, fondo transparente: %s columnas y %s filas de %s × %s.", PetPrompt.W, PetPrompt.H, PetPrompt.COLS, PetPrompt.ROWS, PetPrompt.SIDE, PetPrompt.SIDE) + "\n\n" +
        Mood.entries.joinToString("\n") { "${it.ordinal + 1}. ${it.label}: ${PetPrompt.pose(it)}" }

    private fun faces(get: (Mood) -> Bitmap, tap: ((Mood) -> Unit)?) = a.column(*Mood.entries.chunked(3).map { l -> a.row(*l.map { m ->
        a.column(ImageView(a).apply { setImageBitmap(get(m)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; layoutParams = LinearLayout.LayoutParams(MATCH, a.dp(56)) },
            a.text("${m.ordinal + 1}. ${m.label}", 13f, R.color.on, true).apply { gravity = Gravity.CENTER_HORIZONTAL; maxLines = 2 }, gap = 6).apply {
            setPadding(a.dp(4), a.dp(12), a.dp(4), a.dp(10)); val d = a.round(R.color.container, 16); background = if (tap != null) a.ripple(d) else d
            if (tap != null) { isClickable = true; isFocusable = true; setOnClickListener { tap(m) } } }.weight(1f, MATCH) }.toTypedArray(), gap = 6) }.toTypedArray(), gap = 6)

    private fun draw() {
        drawn = key(); val id = petRoster.current(); val mine = id.isNotEmpty()
        Art.show(look, Mood.IDLE); title.text = petRoster.name(); name.hint = petRoster.usual(id); pets(id)
        hint.text = if (petRoster.all().size > 1) tr("Toca una para usarla. Con ella cambian su agente, su voz y lo demás que le hayas puesto.") else tr("Toca una para usarla.")
        each.text = if (mine) tr("Toca uno para cambiar solo esa imagen.") else tr("Así se ve en cada momento.")
        tint.visibility = if (mine) View.GONE else View.VISIBLE; edit.visibility = if (mine) View.VISIBLE else View.GONE
        grid.removeAllViews(); grid.addView(faces({ Art.of(a, it) }, if (mine) { m -> choose(m, id) } else null), LinearLayout.LayoutParams(MATCH, WRAP))
        colors.removeAllViews(); val now = petLook.skin(); val hsv = FloatArray(3)
        val l = Art.COLORS.map { it.first }
        l.forEachIndexed { i, k -> val on = k == now
            val label = when (k) { "" -> tr("Original"); "naranja" -> tr("Naranja"); "dorada" -> tr("Dorada"); "verde" -> tr("Verde"); "azul" -> tr("Azul"); "morada" -> tr("Morada"); else -> tr("Rosa") }
            Color.colorToHSV(a.getColor(R.color.coral), hsv); hsv[0] = (hsv[0] + (Art.COLORS.firstOrNull { it.first == k }?.second ?: 0f)) % 360f
            val d = a.round(R.color.coral, if (on) 16 else 24).apply { setColor(Color.HSVToColor(hsv)); if (on) setStroke(a.dp(3), a.getColor(R.color.on)) }
            val v = android.widget.ImageButton(a).apply { background = a.ripple(d); contentDescription = label; tooltipText = label; isSelected = on; setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8)); scaleType = ImageView.ScaleType.FIT_CENTER
                if (on) { setImageResource(R.drawable.i_check); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }
                setOnClickListener { Art.color(a, k); draw() } }
            colors.addView(v, LinearLayout.LayoutParams(a.dp(48), a.dp(48)).apply { if (i > 0) marginStart = a.dp(3) }) }
    }
    /** Una casilla por mascota y, al final, la de añadir. */
    private fun pets(now: String) {
        strip.removeAllViews(); var picked: View? = null
        fun tile(img: ImageView, label: String, on: Boolean, tap: () -> Unit) { val d = a.round(if (on) R.color.sc else R.color.container, 20).apply { if (on) setStroke(a.dp(3), a.getColor(R.color.on)) }
            val v = a.column(img.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; layoutParams = LinearLayout.LayoutParams(MATCH, a.dp(60)) },
                a.text(label, 13f, if (on) R.color.onsc else R.color.on, true).apply { gravity = Gravity.CENTER_HORIZONTAL; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, gap = 6).apply {
                setPadding(a.dp(8), a.dp(12), a.dp(8), a.dp(10)); background = a.ripple(d); isClickable = true; isFocusable = true; isSelected = on; contentDescription = label; setOnClickListener { tap() } }
            if (on) picked = v; strip.addView(v, LinearLayout.LayoutParams(a.dp(108), WRAP).apply { if (strip.childCount > 0) marginStart = a.dp(6) }) }
        petRoster.all().forEach { id -> tile(ImageView(a).apply { setImageBitmap(Art.thumb(a, id)) }, petRoster.name(id), id == now) { if (id == petRoster.current()) return@tile; if (calls.on) return@tile a.toast(tr("Espera a que acabe la llamada.")); name.clearFocus(); leave(); PetKeeper.wear(a, id); name.setText(own()); draw(); s.redraw() } }
        tile(ImageView(a).apply { setImageResource(R.drawable.i_add); imageTintList = android.content.res.ColorStateList.valueOf(a.getColor(R.color.primary)); setPadding(0, a.dp(14), 0, a.dp(14)) }, tr("Añadir"), false) { choose(null, null) }
        val at = picked; strip.post { (strip.parent as? HorizontalScrollView)?.let { p -> if (at != null && (at.right > p.scrollX + p.width || at.left < p.scrollX)) p.scrollTo(at.left - a.dp(40), 0) } }
    }
    private fun remove() { val id = petRoster.current(); if (id.isEmpty()) return
        name.clearFocus(); leave(); val called = petRoster.name()
        fun drop() { PetKeeper.delete(a, id); name.setText(own()); draw() }
        val pics = tr("Se borran sus imágenes de este móvil y vuelve la langosta. No se puede deshacer.")
        // Si tiene para ella un agente creado aquí, se pregunta también por él. A los demás, o si lo comparte, ni se les nombra.
        val has = petSettings.petAgent(id)?.takeIf { it in agentNotes.made() && !petSettings.shared(it, id) }; val g = agentBook.mine().firstOrNull { it.id == has }
        if (g == null) { val lost = agentBook.all.isEmpty() && has != null
            a.dialog(tr("¿Borrar a %s?", called)).setMessage(if (lost) pics + "\n\n" + tr("Su agente seguirá en tu OpenClaw: ahora no hay conexión para eliminarlo.") else pics)
                .setPositiveButton(tr("Borrar")) { _, _ -> drop() }.setNegativeButton(tr("Cancelar"), null).show(); return }
        val who = g.label
        a.sheet(tr("¿Borrar a %s?", called), pics) { body, close ->
            body.addView(a.column(a.text(tr("La lleva tu agente %s. ¿Quieres eliminarlo también?", who), 16f, R.color.on, true), a.text(s.agents.gone(who), 14f),
                a.button(tr("La mascota y su agente"), R.color.hang, R.color.onhang, R.drawable.i_trash) { close(); s.agents.deleteAgents(listOf(g)) { drop() } }, a.tonal(tr("Solo la mascota")) { close(); drop() }, a.tonal(tr("Cancelar")) { close() }, gap = 12), LinearLayout.LayoutParams(MATCH, WRAP)) } }

    private var wanted: Mood? = null
    /** A cuál le cambias la imagen; null, es una nueva. */
    private var target: String? = null
    private fun choose(m: Mood?, id: String?) { wanted = m; target = id
        try { @Suppress("DEPRECATION") a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 8) } catch (e: Exception) { a.toast(tr("Este móvil no tiene con qué elegir imágenes.")) } }
    fun save(o: Bundle) { o.putString("wanted", wanted?.name); o.putString("target", target) }
    fun restore(b: Bundle) { wanted = Mood.entries.firstOrNull { it.name == b.getString("wanted") }; target = b.getString("target") }
    fun picked(r: Int, d: Intent?) {
        val u = d?.data ?: return; if (r != Activity.RESULT_OK) return
        val only = wanted; val id = target; a.toast(tr("Preparando la imagen"))
        Thread { val b = PetPhoto.read(a, u); val x = b?.takeIf { it.width >= 96 && it.height >= 96 }?.let { runCatching { PetPhoto.cut(it, only == null && PetPhoto.looksLikeSheet(it), only) }.getOrNull() }
            h.post { if (!a.isDestroyed) when { b == null -> a.toast(tr("No puedo leer esa imagen. Prueba con un PNG.")); x == null -> a.toast(tr("Es demasiado pequeña: %s píxeles.", PetPhoto.original)); else -> preview(b, x, only, id) } } }.start()
    }
    private fun preview(b: Bitmap, d: PetPhoto.Draft, only: Mood?, id: String?, called: String = "") {
        val note = listOfNotNull(tr("Tu imagen mide %s píxeles.", d.size),
            when { only != null -> tr("Cambia solo el estado «%s».", only.label); d.sheet -> tr("La he partido en seis estados."); else -> tr("No tiene la proporción de seis estados, así que uso la misma imagen para todos.") },
            if (d.opaque) tr("El fondo no es transparente ni liso, así que se verá un recuadro.") else null).joinToString(" ")
        val idle = d.faces[Mood.IDLE]
        val n = if (id != null) null else a.field(tr("Nombre"), InputType.TYPE_TEXT_FLAG_CAP_WORDS, R.color.highest).apply { setText(called); isSingleLine = true; filters = arrayOf(android.text.InputFilter.LengthFilter(PetRoster.NAME_MAX)) }
        val box = a.column(*listOfNotNull(n).toTypedArray(), a.text(note, 14f), faces({ m -> d.faces[m] ?: if (only != null) Art.of(a, m) else idle!! }, null), gap = 12); box.setPadding(a.dp(20), a.dp(12), a.dp(20), 0)
        val q = a.dialog(tr("¿La uso?")).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(tr("Usarla")) { _, _ -> name.clearFocus(); leave(); PetPhoto.save(a, d, only, id, n?.text?.toString().orEmpty()); name.setText(own()); draw(); s.redraw(); if (id == null && conversation.canPick && !calls.on) offer() else a.toast(tr("Lista.")) }.setNegativeButton(tr("Cancelar"), null)
        if (only == null && d.sheet) q.setNeutralButton(tr("Es una sola imagen")) { _, _ -> Thread { val x = PetPhoto.cut(b, false); h.post { if (!a.isDestroyed) preview(b, x, null, id, n?.text?.toString().orEmpty()) } }.start() }
        q.show()
    }
    /** Recién añadida: empieza como la general, pero puede ser para un agente nuevo. */
    private fun offer() { val pet = petRoster.current()
        a.dialog(tr("%s ya está en tus mascotas", petRoster.name())).setMessage(tr("Con ella hablas con %s. ¿Quieres crear un agente nuevo para ella?", agentBook.label))
            .setPositiveButton(tr("Crear agente")) { _, _ -> s.agents.agentWith(pet) }.setNegativeButton(tr("Ahora no"), null).show() }
    /** Al salir se guarda el nombre. Si tu agente lo creaste aquí, puede cambiar con ella. */
    fun leave() { if (name.text.toString().trim() != own()) { petRoster.rename(petRoster.current(), name.text.toString()); val n = own(); name.setText(n); pets(petRoster.current()); Notif.channels(a); Changes.tell(); PetService.sync(a); s.agents.offerName(n) } }
}
