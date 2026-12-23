package app.clawcharm.pets.adapters

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import app.clawcharm.petRoster
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetPrompt
import kotlin.math.abs

/** Convierte la imagen que subes en los dibujos de una mascota. */
object PetPhoto {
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

    fun looksLikeSheet(b: Bitmap) = abs(b.width / b.height.toFloat() - PetPrompt.W / PetPrompt.H.toFloat()) < .04f

    /** Parte la imagen en estados, le quita el fondo liso si no es transparente y recorta el aire que sobra, igual en todos para que no salte. */
    fun cut(b: Bitmap, sheet: Boolean, only: Mood? = null): Draft {
        val cells = if (sheet) Mood.entries.map { m -> val x = m.ordinal % PetPrompt.COLS; val y = m.ordinal / PetPrompt.COLS; val w = b.width / PetPrompt.COLS; val hh = b.height / PetPrompt.ROWS; m to fit(b, Rect(x * w, y * hh, x * w + w, y * hh + hh)) }
            else listOf((only ?: Mood.IDLE) to fit(b, Rect(0, 0, b.width, b.height)))
        // La parte de la casilla que ocupa la imagen: una vertical deja aire a los lados.
        val sw = if (sheet) b.width / PetPrompt.COLS else b.width; val sh = if (sheet) b.height / PetPrompt.ROWS else b.height; val zk = PetPrompt.SIDE / maxOf(sw, sh).toFloat()
        val zw = (sw * zk).toInt().coerceIn(16, PetPrompt.SIDE); val zh = (sh * zk).toInt().coerceIn(16, PetPrompt.SIDE); val z = Rect((PetPrompt.SIDE - zw + 1) / 2, (PetPrompt.SIDE - zh + 1) / 2, (PetPrompt.SIDE + zw) / 2, (PetPrompt.SIDE + zh) / 2)
        var solid = false
        val clean = cells.map { (m, x) -> val px = IntArray(PetPrompt.SIDE * PetPrompt.SIDE); x.getPixels(px, 0, PetPrompt.SIDE, 0, 0, PetPrompt.SIDE, PetPrompt.SIDE)
            if (!clear(px, z)) { wipe(px, z); if (!clear(px, z)) solid = true }; m to px }
        var box: Rect? = null
        for ((_, px) in clean) bounds(px)?.let { r -> box = box?.apply { union(r) } ?: r }
        val r = box ?: Rect(0, 0, PetPrompt.SIDE, PetPrompt.SIDE); r.inset(-8, -8); if (!r.intersect(0, 0, PetPrompt.SIDE, PetPrompt.SIDE)) r.set(0, 0, PetPrompt.SIDE, PetPrompt.SIDE)
        return Draft(clean.associate { (m, px) -> m to Bitmap.createBitmap(Bitmap.createBitmap(px, PetPrompt.SIDE, PetPrompt.SIDE, Bitmap.Config.ARGB_8888), r.left, r.top, r.width(), r.height()) }, original, sheet, solid)
    }

    private fun fit(b: Bitmap, from: Rect): Bitmap { val o = Bitmap.createBitmap(PetPrompt.SIDE, PetPrompt.SIDE, Bitmap.Config.ARGB_8888)
        val k = PetPrompt.SIDE / maxOf(from.width(), from.height()).toFloat(); val w = from.width() * k; val hh = from.height() * k
        Canvas(o).drawBitmap(b, from, RectF((PetPrompt.SIDE - w) / 2, (PetPrompt.SIDE - hh) / 2, (PetPrompt.SIDE + w) / 2, (PetPrompt.SIDE + hh) / 2), Paint(Paint.FILTER_BITMAP_FLAG)); return o }
    private fun clear(px: IntArray, z: Rect): Boolean { var n = 0; for (y in z.top until z.bottom) for (x in z.left until z.right) if (Color.alpha(px[y * PetPrompt.SIDE + x]) < 128) n++; return n > z.width() * z.height() / 12 }

    private fun bounds(px: IntArray): Rect? { val r = Rect(PetPrompt.SIDE, PetPrompt.SIDE, -1, -1)
        for (i in px.indices) if (Color.alpha(px[i]) > 24) { val x = i % PetPrompt.SIDE; val y = i / PetPrompt.SIDE; if (x < r.left) r.left = x; if (x >= r.right) r.right = x + 1; if (y < r.top) r.top = y; if (y >= r.bottom) r.bottom = y + 1 }
        return r.takeIf { it.right > it.left && it.bottom > it.top } }

    /** Borra desde los bordes hacia dentro todo lo que se parezca al color de las esquinas. */
    private fun wipe(px: IntArray, z: Rect) {
        val e = 6; val corners = listOf(z.left + e to z.top + e, z.right - 1 - e to z.top + e, z.left + e to z.bottom - 1 - e, z.right - 1 - e to z.bottom - 1 - e).map { (x, y) -> px[y * PetPrompt.SIDE + x] }.filter { Color.alpha(it) > 200 }
        if (corners.isEmpty()) return
        fun far(a: Int, b: Int) = abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
        // El color que más se repite en las esquinas: así una pose que toque una de ellas no engaña.
        val bg = corners.minBy { x -> corners.sumOf { minOf(far(x, it), 200) } }; if (corners.count { far(it, bg) < 60 } < 2) return
        val q = IntArray(px.size); var n = 0; val seen = BooleanArray(px.size)
        fun add(i: Int) { if (!seen[i] && (Color.alpha(px[i]) < 30 || far(px[i], bg) < 90)) { seen[i] = true; q[n++] = i } }
        for (k in 0 until PetPrompt.SIDE) { add(k); add(px.size - 1 - k); add(k * PetPrompt.SIDE); add(k * PetPrompt.SIDE + PetPrompt.SIDE - 1) }
        var i = 0
        while (i < n) { val p = q[i++]; val x = p % PetPrompt.SIDE; if (x > 0) add(p - 1); if (x < PetPrompt.SIDE - 1) add(p + 1); if (p >= PetPrompt.SIDE) add(p - PetPrompt.SIDE); if (p < px.size - PetPrompt.SIDE) add(p + PetPrompt.SIDE) }
        for (k in 0 until n) px[q[k]] = 0
    }

    /** Con una hoja se cambian los seis; con una sola imagen, o es la única o es la de un estado. [id]: a cuál, o null si es nueva. */
    fun save(c: Context, d: Draft, only: Mood?, id: String?, name: String) {
        val to = id ?: "p${System.currentTimeMillis()}"; Art.folder(c, to).mkdirs()
        if (only == null) Mood.entries.forEach { Art.file(c, to, it).delete() }
        d.faces.forEach { (m, b) -> write(c, to, m, b) }
        if (id == null) petRoster.add(to, name); PetKeeper.wear(c, to)
    }

    private fun write(c: Context, id: String, m: Mood, b: Bitmap) = Art.file(c, id, m).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
