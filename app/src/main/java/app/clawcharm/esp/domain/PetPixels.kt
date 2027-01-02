package app.clawcharm.esp.domain

import java.util.zip.CRC32

/** Una imagen de la mascota lista para la placa: RGB565 little-endian. [crc] la identifica: si no cambia, no se vuelve a mandar. */
class PetPicture(val w: Int, val h: Int, val bytes: ByteArray) {
    val crc: Long = CRC32().run { update(bytes); value }
}

/** Reduce los dibujos de la mascota a lo que cabe en la pantalla de la placa (135 × 240, menos la barra y el pie). */
object PetPixels {
    const val MAX_W = 135; const val MAX_H = 150
    /** El fondo de la pantalla de la placa (esp/src/pet.cpp, BG): RGB565 no tiene transparencia, así que va ya puesto detrás. */
    const val BACK = 0x18141E

    /** [argb]: los píxeles como los da Android. Cada punto de la placa es la media de los que tapa, así no salen dientes de sierra. */
    fun shrink(argb: IntArray, w: Int, h: Int, maxW: Int = MAX_W, maxH: Int = MAX_H): PetPicture {
        require(w > 0 && h > 0 && argb.size >= w * h)
        val k = minOf(maxW / w.toDouble(), maxH / h.toDouble())
        val ow = (w * k + 1e-6).toInt().coerceIn(1, maxW); val oh = (h * k + 1e-6).toInt().coerceIn(1, maxH)
        val sx = w / ow.toDouble(); val sy = h / oh.toDouble(); val out = ByteArray(ow * oh * 2)
        val back = doubleArrayOf((BACK shr 16 and 255).toDouble(), (BACK shr 8 and 255).toDouble(), (BACK and 255).toDouble())
        for (y in 0 until oh) for (x in 0 until ow) {
            val x0 = x * sx; val x1 = minOf(w.toDouble(), x0 + sx); val y0 = y * sy; val y1 = minOf(h.toDouble(), y0 + sy)
            var r = 0.0; var g = 0.0; var b = 0.0; var a = 0.0; var area = 0.0
            var j = y0.toInt()
            while (j < y1 && j < h) { val wy = minOf(y1, j + 1.0) - maxOf(y0, j.toDouble()); var i = x0.toInt()
                while (i < x1 && i < w) { val q = wy * (minOf(x1, i + 1.0) - maxOf(x0, i.toDouble()))
                    if (q > 0) { val p = argb[j * w + i]; val al = (p ushr 24) / 255.0 * q; r += (p shr 16 and 255) * al; g += (p shr 8 and 255) * al; b += (p and 255) * al; a += al; area += q }
                    i++ }
                j++ }
            val clear = 1 - a / area
            fun c(v: Double, i: Int) = (v / area + back[i] * clear + .5).toInt().coerceIn(0, 255)
            val v = (c(r, 0) shr 3 shl 11) or (c(g, 1) shr 2 shl 5) or (c(b, 2) shr 3); val at = (y * ow + x) * 2
            out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte()
        }
        return PetPicture(ow, oh, out)
    }
}
