package app.clawcharm.calls.domain

import kotlin.math.cos
import kotlin.math.sin

/** De 16 kHz a la mitad de velocidad y en μ-law, que es lo que pide OpenClaw. Recuerda el final de cada tramo para que no se note la unión. */
class UlawDown {
    private var tail = ShortArray(TAPS - 1)
    fun ulaw(f: ShortArray): ByteArray { val x = tail + f; tail = x.copyOfRange(x.size - tail.size, x.size); return ByteArray(f.size / 2) {
        var y = 0.0; val i = it * 2 + 1; for (k in 0 until TAPS) y += LOW[k] * x[i + k]
        var s = y.toInt().coerceIn(-32767, 32767); val sign = if (s < 0) { s = -s; 0x80 } else 0
        s = minOf(s, 32635) + 0x84; var e = 7; var m = 0x4000
        while (e > 0 && s and m == 0) { e--; m = m shr 1 }
        (sign or (e shl 4) or ((s shr (e + 3)) and 0x0f)).inv().toByte() } }

    private companion object {
        private const val TAPS = 47
        /** Filtro que deja la voz entera hasta 3,6 kHz y quita lo que, al bajar a 8 kHz, se colaría como un siseo encima. */
        private val LOW = DoubleArray(TAPS) { val k = it - TAPS / 2; val x = 2 * 3700.0 / MicFormat.RATE; (if (k == 0) x else kotlin.math.sin(Math.PI * x * k) / (Math.PI * k)) * (0.54 - 0.46 * kotlin.math.cos(2 * Math.PI * it / (TAPS - 1))) }.let { l -> val s = l.sum(); DoubleArray(TAPS) { l[it] / s } }
    }
}

/** Cómo llega el sonido del micrófono. */
object MicFormat {
    const val RATE = 16000
    /** 20 ms. */
    const val FRAME = 320
}
