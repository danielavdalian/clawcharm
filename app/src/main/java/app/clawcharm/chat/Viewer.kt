package app.clawcharm.chat

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import app.clawcharm.R
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import com.google.android.material.button.MaterialButton

/** Dónde se pinta una foto al ampliarla y moverla. [size]: 1 es entera. Si se sale por un lado, nunca deja hueco por el otro. */
class Zoom {
    private var w = 0f; private var h = 0f; private var iw = 0f; private var ih = 0f
    private var whole = 1f; private var fill = 1f
    var size = 1f; private set
    var x = 0f; private set
    var y = 0f; private set
    /** Cuántos puntos de la pantalla ocupa cada punto de la foto. */
    val scale get() = whole * size

    /** [keep]: es la misma foto con más detalle, así que se queda como la tenías. */
    fun fit(w: Int, h: Int, iw: Int, ih: Int, keep: Boolean = false) {
        this.w = w.toFloat(); this.h = h.toFloat(); this.iw = iw.toFloat(); this.ih = ih.toFloat()
        if (minOf(w, h, iw, ih) <= 0) return
        whole = minOf(this.w / iw, this.h / ih); fill = maxOf(this.w / iw, this.h / ih)
        if (!keep) size = 1f
        settle()
    }
    fun pinch(by: Float, fx: Float, fy: Float) {
        val s = (size * by).coerceIn(1f, maxOf(4f, 2 * fill / whole, 2 / whole)); val k = s / size
        x = fx - (fx - x) * k; y = fy - (fy - y) * k; size = s; settle()
    }
    fun drag(dx: Float, dy: Float) { x += dx; y += dy; settle() }
    /** Dos toques: acerca, o vuelve a verse entera. */
    fun toggle(fx: Float, fy: Float) = pinch(if (size > 1.05f) 1 / size else maxOf(2.5f, fill / whole), fx, fy)
    private fun settle() { x = place(x, iw * scale, w); y = place(y, ih * scale, h) }
    private fun place(at: Float, long: Float, room: Float) = if (long <= room) (room - long) / 2 else at.coerceIn(room - long, 0f)
}

/** Una foto que se amplía con dos dedos o con dos toques, y se mueve con uno. */
class ZoomView(c: Context) : ImageView(c) {
    private val zoom = Zoom(); private val at = Matrix(); private var photo: Bitmap? = null
    private var fx = 0f; private var fy = 0f
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { fx = d.focusX; fy = d.focusY; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean { zoom.drag(d.focusX - fx, d.focusY - fy); fx = d.focusX; fy = d.focusY; zoom.pinch(d.scaleFactor, fx, fy); place(); return true }
    })
    private val hand = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean { if (!pinch.isInProgress) { zoom.drag(-dx, -dy); place() }; return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoom.toggle(e.x, e.y); place(); return true }
    })
    init { scaleType = ScaleType.MATRIX; pinch.isQuickScaleEnabled = false }

    fun show(b: Bitmap) { val keep = photo != null; photo = b; setImageBitmap(b); zoom.fit(width, height, b.width, b.height, keep); place() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); photo?.let { zoom.fit(w, h, it.width, it.height); place() } }
    override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); hand.onTouchEvent(e); return true }
    private fun place() { at.setScale(zoom.scale, zoom.scale); at.postTranslate(zoom.x, zoom.y); imageMatrix = at }
}

/** Una foto de tu agente a toda la pantalla. [save]: descarga la original, dice por dónde va y avisa al acabar. */
class Viewer(private val c: Context, private val f: Attached, private val save: (Attached, (Int) -> Unit, () -> Unit) -> Unit) {
    private val d = Dialog(c, R.style.Whole)
    fun show() {
        val photo = ZoomView(c).apply { contentDescription = tr("Foto: %s", f.name); layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }
        lateinit var down: MaterialButton
        val label = tr("Descargar") + " · " + weight((f.original ?: f).size)
        down = c.main(label, R.drawable.i_save, h = 56) { down.isEnabled = false; save(f, { down.text = "$it %" }) { down.text = label; down.isEnabled = true } }
        down.layoutParams = LinearLayout.LayoutParams(MATCH, c.dp(56))
        val name = c.text(f.name, 16f, R.color.on, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
        val head = c.row(name.weight(), c.iconButton(R.drawable.i_close, tr("Cerrar la foto")) { close() }, gap = 8).apply { setPadding(c.dp(16), c.dp(10), c.dp(8), c.dp(10)) }
        val foot = c.column(down).apply { setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(16)) }
        d.setContentView(c.column(head, photo, foot).apply { fitsSystemWindows = true; setBackgroundColor(c.getColor(R.color.surface)) })
        // Es otra ventana: hay que protegerla de las capturas igual que el chat.
        if (c.resources.getBoolean(R.bool.secure)) d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        d.window?.setLayout(MATCH, MATCH); d.show()
        // Primero la que ya se ve en el chat, y encima la que tiene todo el detalle.
        Pictures.load(f) { if (it != null && d.isShowing) photo.show(it) }
        Pictures.whole(f) { if (it != null && d.isShowing) photo.show(it) }
    }
    fun close() = d.dismiss()
}
