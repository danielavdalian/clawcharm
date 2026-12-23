package app.clawcharm.settings

import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.clawcharm.App
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.agentBook
import app.clawcharm.conversation
import app.clawcharm.lock.Gate
import app.clawcharm.lock.Sit
import app.clawcharm.petRoster
import app.clawcharm.petSettings
import app.clawcharm.pets.domain.Part
import app.clawcharm.pets.domain.To
import app.clawcharm.shared.Changes
import app.clawcharm.shared.design.Check
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.check
import app.clawcharm.shared.design.choose
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.field
import app.clawcharm.shared.design.item
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.sheet
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw

/** Las filas de ajustes: enseñan un valor, se tocan para cambiarlo y saben para qué mascota es el cambio. */
class Rows(val a: MainActivity) {
    /** Se puede cambiar de agente ahora; si no, dice por qué. */
    var canSwitch: () -> Boolean = { true }
    /** Lo que hay que volver a dibujar además de los valores. */
    var more: () -> Unit = {}
    fun refresh() { values.forEach { (v, f) -> val s = f(); if (v.text.toString() != s) v.text = s }; checks.forEach { it.refresh() }; sometimes.forEach { (v, f) -> v.visibility = if (f()) View.VISIBLE else View.GONE }; more() }
    val h = Handler(Looper.getMainLooper())
    val values = ArrayList<Pair<TextView, () -> String>>()
    val checks = ArrayList<Check>()
    /** Filas que solo se ven cuando sirven de algo. */
    private val sometimes = ArrayList<Pair<View, () -> Boolean>>()
    fun onlyIf(f: () -> Boolean, v: View): View { sometimes += v to f; v.visibility = if (f()) View.VISIBLE else View.GONE; return v }

    fun line(label: String, value: () -> String, icon: Int = 0, tap: () -> Unit): View {
        val v = a.text(value(), 14f); values += v to value; return a.item(label, v, icon, tap = tap)
    }

    fun switch(label: String, sub: String = "", icon: Int = 0, now: () -> Boolean, set: (Boolean) -> Unit) = a.check(label, sub, icon, now, set).also { checks += it }.view
    /** De dónde se ha abierto lo que se está eligiendo. Desde la llamada se pregunta al guardar. */
    var to = To.HERE
    fun <T> seen(f: () -> T): T = if (to == To.GENERAL) petSettings.general(f) else f()

    fun whom(go: (To) -> Unit) { if (petRoster.all().size < 2) return go(To.HERE)
        a.sheet(tr("¿Para quién es?"), tr("Las mascotas que ya tienen lo suyo lo conservan.")) { body, close ->
            body.addView(a.column(a.main(tr("Solo para %s", petRoster.name())) { close(); go(To.PET) }, a.tonal(tr("Para todas")) { close(); go(To.ALL) }, gap = 8), LinearLayout.LayoutParams(MATCH, WRAP)) } }
    fun keep(run: (To) -> Unit) { if (to != To.HERE) { run(to); redraw() } else whom { run(it); redraw() } }

    /** Al pie de cada elección, si la mascota tiene lo suyo: volver a la general. */
    fun like(x: Part): List<Pair<String, () -> Unit>> = if (to == To.GENERAL || !petSettings.own(x)) emptyList() else listOf(tr("Usar la general") to {
        if (x != Part.AGENT || canSwitch()) { petSettings.drop(x); if (x == Part.AGENT) conversation.follow(); if (x == Part.TALK) (a.application as App).language(); redraw() } })
    fun petRow(x: Part, label: String, value: () -> String, icon: Int, tap: () -> Unit) = line(label, { if (petSettings.own(x)) value() else tr("Como la general: %s", value()) }, icon) { to = To.PET; tap() }
    fun allRow(label: String, value: () -> String, icon: Int, tap: () -> Unit) = line(label, { petSettings.general(value) }, icon) { to = To.GENERAL; petSettings.general(tap) }
    fun callRow(label: String, value: () -> String, icon: Int = 0, tap: () -> Unit) = line(label, value, icon) { to = To.HERE; tap() }
    fun live(size: Float, color: Int = R.color.onv, bold: Boolean = false, f: () -> String) = a.text(f(), size, color, bold).also { values += it to f }
    fun redraw() { Changes.tell(); a.again() }
    fun <T> pick(title: String, l: List<T>, now: T, name: (T) -> String, foot: List<Pair<String, () -> Unit>> = emptyList(), set: (T) -> Unit) = a.choose(title, l.map(name), l.indexOf(now), foot = foot) { set(l[it]) }

    fun write(title: String, sub: String, text: String, ok: String, lines: Int = 1, max: Int = 0, more: List<Pair<String, () -> Unit>> = emptyList(), done: (String) -> Unit) {
        val f = a.field("", bg = R.color.highest, type = if (lines > 1) InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        if (max > 0) f.filters = arrayOf(android.text.InputFilter.LengthFilter(max))
        f.setText(text); if (lines == 1) f.setSelectAllOnFocus(true) else f.setSelection(text.length); if (lines > 1) { f.minLines = lines; f.maxLines = 8; f.gravity = android.view.Gravity.TOP }
        val box = a.column(*listOfNotNull(if (sub.isEmpty()) null else a.text(sub, 14f), f).toTypedArray(), gap = 10); box.setPadding(a.dp(20), a.dp(12), a.dp(20), 0)
        a.dialog(title).setView(android.widget.ScrollView(a).apply { addView(box) }).setPositiveButton(ok) { _, _ -> done(f.text.toString().trim()) }.setNegativeButton(tr("Cancelar"), null).apply { more.firstOrNull()?.let { (n, g) -> setNeutralButton(n) { _, _ -> g() } } }.show()
    }

    /** Abre la conexión de propietario tras la huella y la mantiene hasta que se llama a end. */
    fun withOwner(title: String, go: (end: () -> Unit) -> Unit) = Gate.open(a, title, Sit.SET, ok = {
        val e = OpenClaw.unlock(); if (e != null) a.toast(e) else {
            OpenClaw.holding = true; OpenClaw.tidy(); var over = false
            fun end() { if (!over) { over = true; OpenClaw.holding = false; OpenClaw.tidy() } }
            fun wait(n: Int) { if (OpenClaw.owner.on) go(::end) else if (n == 0) { end(); a.toast(tr("No llego a tu OpenClaw. %s", OpenClaw.owner.reason).trim()) } else h.postDelayed({ wait(n - 1) }, 300) }
            wait(40) } }, no = {})
    fun who() = if (petSettings.isGeneral) tr("tu agente") else agentBook.label
}
