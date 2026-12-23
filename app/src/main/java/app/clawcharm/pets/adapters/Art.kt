package app.clawcharm.pets.adapters

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.widget.ImageView
import app.clawcharm.R
import app.clawcharm.notices.Widgets
import app.clawcharm.petLook
import app.clawcharm.petRoster
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.Changes
import java.io.File

/** El dibujo de la mascota en cada estado: el de serie, teñido, o el tuyo. */
object Art {
    /** Giro del color, en grados, sobre el rojo original. */
    val COLORS = listOf("" to 0f, "naranja" to 20f, "dorada" to 36f, "verde" to 125f, "azul" to 200f, "morada" to 265f, "rosa" to 322f)
    private val BASE = intArrayOf(R.drawable.pet_idle, R.drawable.pet_think, R.drawable.pet_work, R.drawable.pet_talk, R.drawable.pet_err, R.drawable.pet_off)
    private val cache = arrayOfNulls<Bitmap>(6); private val small = arrayOfNulls<Bitmap>(6)
    private var version = 0
    fun folder(c: Context, id: String) = File(File(c.filesDir, "mascotas"), id)
    fun file(c: Context, id: String, m: Mood) = File(folder(c, id), "${m.name.lowercase()}.png")
    /** Cambia cuando cambia el dibujo. */
    val stamp get() = version
    fun reset(c: Context) { cache.fill(null); small.fill(null); version++; Changes.tell(); Widgets.refresh(c) }
    fun color(c: Context, skin: String) { petLook.setSkin(skin); reset(c) }

    /** Para la lista: solo la imagen tranquila, en pequeño. */
    fun thumb(c: Context, id: String): Bitmap? = if (id.isEmpty()) stock(c, Mood.IDLE, petLook.skin()) else BitmapFactory.decodeFile(file(c, id, Mood.IDLE).path, BitmapFactory.Options().apply { inSampleSize = 2 })
    fun of(c: Context, m: Mood): Bitmap = cache[m.ordinal] ?: (own(c, m) ?: stock(c, m, petLook.skin())).also { cache[m.ordinal] = it }

    private fun own(c: Context, m: Mood): Bitmap? {
        val id = petRoster.current().ifEmpty { return null }
        BitmapFactory.decodeFile(file(c, id, m).path)?.let { return it }
        // Un estado que no has subido usa la imagen tranquila; sin conexión, en gris.
        val idle = BitmapFactory.decodeFile(file(c, id, Mood.IDLE).path) ?: return null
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
}
