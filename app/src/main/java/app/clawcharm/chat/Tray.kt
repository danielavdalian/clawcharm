package app.clawcharm.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import app.clawcharm.R
import app.clawcharm.conversation
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.icon
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.item
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.sheet
import app.clawcharm.shared.design.size
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.language.tr
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer

/** Uno que has elegido y todavía no has mandado. [small]: cómo se ve, si es una foto. */
class Ready(val file: Picked, val small: Bitmap?)
/** Lo que tienes a medias: lo escrito y lo adjunto. Pasa de una ventana del chat a otra sin perderse. */
class Draft(val text: String, val files: List<Ready>)

/** Los archivos que vas a mandar, encima del campo. [open]: abre el selector de Android. [changed]: hay uno más o uno menos. */
class Tray(private val a: Activity, private val open: (Intent) -> Unit, private val changed: () -> Unit) {
    val files = ArrayList<Ready>()
    /** Cuántos se están leyendo: los de la nube tardan. */
    private var reading = 0
    private var shown = 0
    val loading get() = reading > 0
    val empty get() = files.isEmpty() && !loading
    private val line = a.row(gap = 0)
    val view = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(line); visibility = View.GONE }
    private val main = Handler(Looper.getMainLooper())

    fun ask() { a.sheet(tr("Adjuntar")) { body, close -> body.addView(a.group(
        a.item(tr("Fotos y vídeos"), icon = R.drawable.i_photo) { close(); open(photos()) },
        a.item(tr("Archivos"), a.text(tr("De cualquier tipo, sin cambiar nada"), 14f), R.drawable.i_list) { close(); open(anything("*/*")) }, color = R.color.lowest), LinearLayout.LayoutParams(MATCH, WRAP)) } }
    private fun anything(type: String) = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    /** El selector de fotos no da acceso a la galería: solo a lo que eliges. */
    private fun photos(): Intent {
        if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, minOf(10, MediaStore.getPickImagesMaxLimit())).let { return it }
        return anything("image/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
    }

    /** Lo que has elegido. [exact]: tal como es, sin preparar las fotos para que tu agente las vea. */
    fun add(d: Intent?, exact: Boolean) {
        val l = (d?.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } ?: listOfNotNull(d?.data)).distinct()
        val room = conversation.room; val free = room.files - files.size - reading
        if (l.size > free) a.toast(tr("Caben %s archivos por mensaje.", room.files))
        val some = l.take(free.coerceAtLeast(0)); if (some.isEmpty()) return
        reading += some.size; show()
        // De uno en uno: así solo hay uno grande abriéndose en memoria.
        var hint = !room.parts
        Thread({ for (u in some) { var why: String? = null; var big = false
            val r = try { read(u, conversation.room.file, exact) } catch (e: TooBig) { big = true; why = tr("«%s» pesa demasiado. El máximo es %s.", if (e.name.length > 22) e.name.take(11) + "…" + e.name.takeLast(9) else e.name, weight(room.file)); null } catch (e: Exception) { why = tr("No se ha podido leer el archivo."); null } catch (e: OutOfMemoryError) { why = tr("No se ha podido leer el archivo."); null }
            main.post { reading--
                if (r != null && files.sumOf { it.file.bytes.size.toLong() } + r.file.bytes.size > room.all) { big = true; why = tr("Entre todos pesan demasiado. El máximo es %s.", weight(room.all)) } else if (r != null) files += r
                // El límite es otro si tu OpenClaw no sabe recibirlos a trozos: se dice aparte, porque de un aviso solo se ven dos líneas.
                if (!a.isDestroyed) { why?.let(a::toast); if (big && hint) { hint = false; a.toast(tr("Para más grandes, instala o actualiza el canal en tu OpenClaw.")) } }; show() } } }, "attach").start()
    }
    private class TooBig(val name: String) : Exception()

    private fun read(u: Uri, most: Long, exact: Boolean): Ready {
        val r = a.contentResolver; var name = ""; var size = 0L
        runCatching { r.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) { name = it.getString(0).orEmpty(); size = it.getLong(1) } } }
        val mime = r.getType(u) ?: "application/octet-stream"; if (name.isBlank()) name = tr("Archivo")
        // Una foto que pesa de más todavía se puede preparar; lo demás ni se empieza a leer.
        val photo = mime.startsWith("image/") && !exact; val top = if (photo) maxOf(most, PHOTO) else most; if (size > top) throw TooBig(name)
        val b = r.openInputStream(u)!!.use { all(it, top) } ?: throw TooBig(name)
        val f = if (photo) fit(name, mime, b) else Picked(name, mime, b)
        if (f.bytes.isEmpty()) throw IllegalStateException(); if (f.bytes.size > most) throw TooBig(name)
        return Ready(f, if (f.kind == "image") runCatching { small(f.bytes) }.getOrNull() else null)
    }
    private fun all(i: InputStream, most: Long): ByteArray? { val o = ByteArrayOutputStream(); val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) return o.toByteArray(); if (o.size() + n > most) return null; o.write(b, 0, n) } }
    /** Los modelos no entienden todos los formatos de foto, y OpenClaw no les enseña las que pesan más de 6 MB. Las demás van como son. */
    private fun fit(name: String, mime: String, b: ByteArray): Picked {
        if (mime in PLAIN && b.size <= EYES) return Picked(name, mime, b)
        for (most in listOf(13_000_000L, 6_000_000L, 2_000_000L)) {
            val p = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(b))) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetSampleSize(shrink(i.size.width, i.size.height, most)) }
            val o = ByteArrayOutputStream(); p.compress(Bitmap.CompressFormat.JPEG, 90, o); p.recycle()
            if (o.size() <= EYES) return Picked(name.substringBeforeLast('.') + ".jpg", "image/jpeg", o.toByteArray())
        }
        return Picked(name, mime, b)
    }
    private fun small(b: ByteArray) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(b))) { d, i, _ -> d.setTargetSampleSize(shrink(i.size.width, i.size.height, 90_000)) }

    /** Lo que se manda con el mensaje: la bandeja se queda vacía. */
    fun take(): List<Picked> { val l = files.map { it.file }; files.clear(); show(); return l }
    fun put(l: List<Ready>) { files += l; show() }

    private fun show() {
        line.removeAllViews()
        for (r in files) { val f = r.file
            val face = ImageView(a).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; if (r.small != null) { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(r.small) } else { scaleType = ImageView.ScaleType.CENTER; setImageDrawable(a.icon(if (f.kind == "video" || f.kind == "image") R.drawable.i_photo else if (f.kind == "audio") R.drawable.i_vol else R.drawable.i_list, R.color.onsc).drawable); imageTintList = android.content.res.ColorStateList.valueOf(a.getColor(R.color.onsc)) }
                background = a.round(R.color.sc, 12); clipToOutline = true }.size(a.dp(44), a.dp(44))
            chip(face, a.column(a.text(f.name, 14f, R.color.on, true).apply { maxLines = 1; maxWidth = a.dp(140); ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, a.text(weight(f.bytes.size.toLong()), 13f)), a.iconButton(R.drawable.i_close, tr("Quitar %s", f.name), s = 48) { files -= r; show() }) }
        repeat(reading) { chip(a.text(tr("Un momento"), 14f).apply { setPadding(a.dp(12), a.dp(14), a.dp(12), a.dp(14)) }) }
        // Lo último que añades queda a la vista.
        val n = files.size + reading; if (n > shown) view.post { view.fullScroll(View.FOCUS_RIGHT) }; shown = n
        view.visibility = if (empty) View.GONE else View.VISIBLE; changed()
    }
    private fun chip(vararg v: View) = line.addView(a.row(*v, gap = 8).apply { background = a.round(R.color.highest, 16); setPadding(a.dp(8), a.dp(4), a.dp(if (v.size > 1) 0 else 8), a.dp(4)) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (line.childCount > 0) marginStart = a.dp(8) })

    private companion object {
        /** Lo que OpenClaw deja ver a un modelo. */
        const val EYES = 6 * 1024 * 1024 - 64 * 1024
        /** Lo más grande que se abre para reducirlo. */
        const val PHOTO = 40L * 1024 * 1024
        val PLAIN = setOf("image/jpeg", "image/png", "image/webp", "image/gif")
    }
}
