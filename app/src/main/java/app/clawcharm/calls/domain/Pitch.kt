package app.clawcharm.calls.domain

import kotlin.math.sqrt

/** Distingue una voz de un ruido. */
class Pitch {
    private var last = FloatArray(160)
    private fun half(f: ShortArray) = FloatArray(f.size / 2) { (f[it * 2] + f[it * 2 + 1]) / 2f }
    fun skip(f: ShortArray) { last = half(f) }
    /** Una voz se repite entre 75 y 400 veces por segundo; un golpe, un roce o un soplido no. */
    fun voiced(f: ShortArray): Boolean { val h = half(f); val y = last + h; last = h; val m = y.average().toFloat(); for (i in y.indices) y[i] -= m
        for (lag in 20..106) { var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (i in 0 until y.size - lag) { val a = y[i]; val b = y[i + lag]; ab += a * b; aa += a * a; bb += b * b }
            if (ab > 0.6 * (sqrt(aa * bb) + 1)) return true }
        return false }
}
