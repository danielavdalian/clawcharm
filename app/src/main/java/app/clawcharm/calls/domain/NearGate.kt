package app.clawcharm.calls.domain

import kotlin.math.sqrt

/**
 * Lo que sale hacia quien transcribe: solo las voces cercanas; el resto va en silencio. Sin esto, una tele floja que el
 * detector ni nota se transcribe igual, y sus palabras cuentan como tuyas.
 */
class NearGate {
    private var bits = 0; private var hang = 0
    private val before = ArrayDeque<ShortArray>()
    /** Tramos que no han pasado y lo fuertes que eran, para poder ajustarla. */
    var shut = 0; private set
    private val levels = ArrayList<Int>()
    fun forget() { bits = 0; hang = 0; before.clear() }
    val open get() = hang > 0
    fun pass(f: ShortArray, near: Boolean, soft: Boolean): List<ShortArray> {
        bits = (bits shl 1 or (if (near) 1 else 0)) and 0xfff
        val was = hang > 0
        if (Integer.bitCount(bits) >= 7) hang = 20 else if (hang > 0 && !soft) hang--
        if (hang > 0) { if (was) return listOf(if (hang <= 5) fade(f, hang) else f); val l = before.toList() + f; before.clear(); return l }
        // Se guarda lo último para no comerse tu primera sílaba.
        before.addLast(f); if (before.size > 20) before.removeFirst()
        if (shut++ % 10 == 0 && levels.size < 9000) { var s = 0.0; for (v in f) s += v.toDouble() * v; levels += sqrt(s / f.size).toInt() }
        return listOf(ShortArray(f.size))
    }
    /** Se apaga poco a poco: un corte en seco suena a golpe y a veces se transcribe como una palabra. */
    private fun fade(f: ShortArray, left: Int) = ShortArray(f.size) { (f[it] * (left - it / f.size.toFloat()) / 5f).toInt().toShort() }
    fun numbers() = levels.sorted().let { if (it.isEmpty()) "tapado 0 s" else "tapado ${shut / 50} s, a ${it[it.size / 2]} y ${it[it.size * 9 / 10]}" }
}
