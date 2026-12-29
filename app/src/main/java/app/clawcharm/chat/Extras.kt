package app.clawcharm.chat

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import app.clawcharm.R
import app.clawcharm.conversation
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.item
import app.clawcharm.shared.design.icon
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.tint
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import com.google.android.material.button.MaterialButton
import java.nio.ByteBuffer

internal fun weight(n: Long) = if (n >= 1024 * 1024) "%.1f MB".format(n / 1048576.0) else "${(n + 1023) / 1024} KB"
/** Lo que contesta el canal cuando ya no guarda un archivo. */
internal const val NO_FILE = "unknown file"

/** Lo más larga que puede ser una foto para que cualquier móvil la pinte. */
private const val SIDE = 8192
/** Entre cuánto hay que dividir cada lado para no pasar de [most] puntos. Una foto entera de cámara no cabría en memoria. */
internal fun shrink(w: Int, h: Int, most: Long): Int { var n = 1; while (w.toLong() * h / (n * n) > most || maxOf(w, h) / n > SIDE) n *= 2; return n }

/** Las fotos de tu agente y las tuyas. Solo en memoria y con el chat abierto: al cerrarlo se olvidan. */
object Pictures {
    private val kept = LinkedHashMap<String, Bitmap>()
    /** Los archivos tal como llegaron: así, verlos en grande o descargarlos no los trae otra vez. */
    private val files = LinkedHashMap<String, ByteArray>()
    private const val KEEP = 48 * 1024 * 1024; private const val SMALL = 2_400_000L; private const val BIG = 12_000_000L
    private val main = Handler(Looper.getMainLooper())
    private var turn = 0
    /** Cuánto ocupa cada una en pantalla. Se recuerda al cerrar el chat: es solo una medida. */
    val sizes = object : LinkedHashMap<String, Pair<Int, Int>>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Int, Int>>?) = size > 200 }
    fun close() { turn++; kept.clear(); files.clear() }
    fun has(f: Attached) = f.id in kept
    fun load(f: Attached, done: (Bitmap?) -> Unit) {
        kept[f.id]?.let { return done(it) }
        draw(f, SMALL) { p -> if (p != null) { kept[f.id] = p; while (kept.size > 1 && kept.values.sumOf { it.byteCount } > KEEP) kept.remove(kept.keys.first()) }; done(p) }
    }
    /** Con todo el detalle que cabe en memoria, para verla en grande. No se guarda. */
    fun whole(f: Attached, done: (Bitmap?) -> Unit) = draw(f, BIG, done)
    /** El archivo, sin volver a traerlo si ya está. */
    fun file(f: Attached, done: (ByteArray?, String?) -> Unit) {
        files[f.id]?.let { return done(it, null) }
        val t = turn
        conversation.fetchFile(f) { b, why -> if (b != null && t == turn && f.kind == "image") keep(f.id, b); done(b, why) }
    }
    /** Lo tiene a mano, para no traerlo. */
    fun keep(id: String, b: ByteArray) { files[id] = b; while (files.size > 1 && files.values.sumOf { it.size } > KEEP / 2) files.remove(files.keys.first()) }
    private fun draw(f: Attached, most: Long, done: (Bitmap?) -> Unit) {
        val t = turn
        file(f) { b, _ -> if (b == null) return@file done(null)
            Thread({ val p = runCatching { open(b, most) }.getOrNull(); main.post { if (t == turn) done(p) } }, "picture").apply { isDaemon = true }.start() }
    }
    /** ImageDecoder endereza las fotos de cámara, que suelen venir tumbadas. */
    private fun open(b: ByteArray, most: Long) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(b))) { d, i, _ -> d.setTargetSampleSize(shrink(i.size.width, i.size.height, most)) }
}

/** Lo que tu agente añade a un mensaje: textos, botones, fotos y archivos. [whole]: lo ancho que es un gráfico. [pretty]: da formato a un texto. */
class Extras(private val c: Context, whole: Int, private val pretty: (String) -> CharSequence) {
    private val charts = Charts(c, whole)
    /** Cambia cuando hay que volver a dibujarlo. */
    fun mark(m: Msg) = m.kept.joinToString { k -> "${k.id}/${conversation.chosen(k)}/${k.answer?.n}/${k.files.joinToString { it.id + it.at }}" }

    private fun most(wide: Int) = if (wide == MATCH) Int.MAX_VALUE else wide
    /** [wide]: lo ancho que puede ser, o MATCH para todo lo que haya. */
    fun of(k: Kept, wide: Int): List<View> = k.blocks.mapNotNull { b -> when (b.type) {
        "text" -> c.text("", 16f, R.color.on).apply { text = pretty(b.text); maxWidth = most(wide); setTextIsSelectable(true); setLinkTextColor(c.getColor(R.color.primary)) }
        "context" -> c.text("", 13f).apply { text = pretty(b.text); maxWidth = most(wide); setLinkTextColor(c.getColor(R.color.primary)) }
        "divider" -> View(c).apply { setBackgroundColor(c.getColor(R.color.line)); layoutParams = LinearLayout.LayoutParams(wide, c.dp(1)) }
        "buttons" -> buttons(k, b.buttons, wide)
        else -> null
    } } + k.files.mapNotNull { f -> when (f.kind) { "audio" -> null; "image" -> picture(f, wide); "widget" -> charts.of(f); else -> file(f, wide) } }

    /** Se contesta una vez: al elegir, los demás se apagan y el elegido queda marcado. Los enlaces siguen abiertos. */
    private fun buttons(k: Kept, l: List<Choice>, wide: Int): View {
        val now = conversation.chosen(k); val sent = k.answer != null
        val all = l.map { b ->
            val mine = now == b.n
            val s = if (!mine) b.label else if (sent) "✓ " + b.label else b.label + " …"
            val v: MaterialButton = if (b.style == "primary") c.main(s) { tap(k, b) } else if (b.style == "success") c.button(s) { tap(k, b) } else if (b.style == "danger") c.button(s, R.color.pc, R.color.onpc) { tap(k, b) } else c.tonal(s) { tap(k, b) }
            v.apply { isEnabled = b.url.isNotEmpty() || now == null; if (!isEnabled) backgroundTintList = c.tint(if (mine) R.color.highest else R.color.container)
                if (mine) { contentDescription = if (sent) tr("Has elegido: %s", b.label) else tr("Enviando"); setTextColor(c.getColor(R.color.on)) } }
        }
        val side = all.size == 2 && l.all { it.label.length <= 12 }
        return (if (side) c.row(*all.map { it.weight() }.toTypedArray(), gap = 8) else c.column(*all.toTypedArray(), gap = 8)).apply { layoutParams = LinearLayout.LayoutParams(wide, WRAP) }
    }
    private fun tap(k: Kept, b: Choice) {
        if (b.url.isEmpty()) return conversation.press(k, b)
        try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(b.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: ActivityNotFoundException) { c.toast(tr("No hay ninguna app para abrirlo.")) }
    }

    /** Las fotos que no han llegado. */
    private val lost = LinkedHashMap<View, () -> Unit>()
    /** Vuelve a pedirlas: el historial acaba de llegar, así que ya hay conexión. */
    fun again() { val l = lost.values.toList(); lost.clear(); l.forEach { it() } }
    /** Una foto de la conversación. En una larga no caben todas en memoria: solo están puestas las que quedan cerca de lo que se ve. */
    private class Shot(val put: () -> Unit, val drop: () -> Unit) { var on = false }
    private val shots = LinkedHashMap<View, Shot>()
    /** Lo que se ve es [window]: pone las fotos que tiene cerca y quita las que han quedado lejos. */
    fun sight(window: View) {
        val p = IntArray(2); window.getLocationInWindow(p); val top = p[1]; val h = window.height; if (h == 0) return
        shots.keys.removeAll { !it.isAttachedToWindow }
        for ((v, s) in shots) { v.getLocationInWindow(p); val far = maxOf(top - (p[1] + v.height), p[1] - (top + h), 0)
            if (!s.on && far < 2 * h) { s.on = true; s.put() } else if (s.on && far > 4 * h) { s.on = false; s.drop() } }
    }
    private fun picture(f: Attached, wide: Int): View = ImageView(c).apply {
        adjustViewBounds = true; maxHeight = c.dp(320); maxWidth = most(wide); minimumHeight = c.dp(96); minimumWidth = c.dp(96); background = c.round(R.color.sc, 16); clipToOutline = true; contentDescription = tr("Foto: %s", f.name)
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP)
        // Si ya se vio antes, ocupa desde el principio lo que va a ocupar.
        val key = "${f.id}/$wide"; Pictures.sizes[key]?.let { (w, h) -> minimumWidth = w; minimumHeight = h }
        addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ -> if ((v as ImageView).drawable is android.graphics.drawable.BitmapDrawable && r > l && b > t) Pictures.sizes[key] = r - l to b - t }
        // Si no ha llegado, prueba alguna vez más: puede haberle pillado cambiando de wifi a datos. Tocarla también lo intenta.
        var tries = 0
        fun load() { Pictures.load(f) { b ->
            if (shots[this]?.on == false) return@load
            adjustViewBounds = b != null
            if (b != null) { scaleType = ImageView.ScaleType.FIT_CENTER; setImageBitmap(b); setOnClickListener { see(f) } } else { scaleType = ImageView.ScaleType.CENTER; setImageResource(R.drawable.i_close); setOnClickListener { load() }; lost[this] = ::load; if (++tries <= 3) postDelayed({ if (lost.remove(this) != null) load() }, 3000L * tries) }
        } }
        val shot = Shot(::load) { lost.remove(this); Pictures.sizes[key]?.let { (w, h) -> minimumWidth = w; minimumHeight = h }; setImageDrawable(null) }; shots[this] = shot
        // Si ya está en el móvil, sale desde el principio.
        if (Pictures.has(f)) { shot.on = true; load() }
    }
    private var viewer: Viewer? = null
    private fun see(f: Attached) { viewer?.close(); viewer = Viewer(c, f, ::save).apply { show() } }
    /** Al salir del chat no puede quedarse una foto delante, ni un gráfico en marcha. */
    fun close() { viewer?.close(); viewer = null; lost.clear(); shots.clear(); charts.close() }
    /** Los que ya has guardado, y dónde: volver a tocarlos los abre. */
    private val here = HashMap<String, Uri>()
    private fun file(f: Attached, wide: Int): View {
        val sub = c.text("", 13f); val end = c.icon(R.drawable.i_save)
        fun show() { val done = f.id in here; sub.text = listOfNotNull(if (f.size > 0) weight(f.size) else null, if (done) tr("Toca para abrirlo") else tr("Toca para guardarlo")).joinToString(" · "); end.setImageResource(if (done) R.drawable.i_right else R.drawable.i_save) }
        show()
        return c.item(f.name, sub, R.drawable.i_list, end = end) { here[f.id]?.let { if (open(it, f.mime)) return@item; here -= f.id }; save(f) { show() } }.apply { background = c.round(R.color.container, 16); layoutParams = LinearLayout.LayoutParams(wide, WRAP) }
    }
    /** Lo abre con la app que tengas para eso. Devuelve si sigue donde se guardó. */
    private fun open(at: Uri, mime: String): Boolean {
        if (runCatching { c.contentResolver.openFileDescriptor(at, "r")!!.close() }.isFailure) return false
        try { c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(at, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: ActivityNotFoundException) { c.toast(tr("No hay ninguna app para abrirlo.")) }
        return true
    }

    /** Lo deja en Descargas, solo si lo pides: allí ya no lo protege la huella. De una foto, la original. */
    private fun save(f: Attached, step: (Int) -> Unit = {}, done: () -> Unit = {}) {
        c.toast(tr("Descargando")); val app = c.applicationContext
        val whole = f.original ?: return Pictures.file(f) { b, why -> write(app, f, b, why, f.kind == "image" && !f.whole, done) }
        conversation.fetchFile(whole.id, step) { b, why ->
            if (b == null && why == NO_FILE) Pictures.file(f) { small, no -> write(app, f, small, no, true, done) } else write(app, whole, b, why, false, done)
        }
    }
    /** [less]: puede no ser la original, y hay que decirlo. */
    private fun write(app: Context, f: Attached, b: ByteArray?, why: String?, less: Boolean, done: () -> Unit) {
        if (b == null) { done(); return app.toast(why ?: tr("Respuesta no válida")) }
        Thread({
            var place: Uri? = null
            val ok = runCatching { val r = app.contentResolver
                val at = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, f.name); put(MediaStore.Downloads.MIME_TYPE, f.mime) })!!
                try { r.openOutputStream(at)!!.use { it.write(b) } } catch (e: Exception) { r.delete(at, null, null); throw e }; place = at }.isSuccess
            Handler(Looper.getMainLooper()).post { place?.let { here[f.id] = it }; done(); app.toast(if (!ok) tr("No se ha podido guardar.") else if (less) tr("Guardada, pero puede ser una copia reducida.") else tr("Guardado en Descargas: %s", f.name)) }
        }, "save").start()
    }
}
