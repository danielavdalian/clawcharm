package app.clawcharm.calls.domain

import app.clawcharm.shared.language.Language
import java.text.Normalizer
import kotlin.math.abs

/** Comparar lo que se oye con lo que ella está diciendo. */
object Words {
    fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).filter { it.isLetterOrDigit() }
    fun split(s: String) = s.trim().split(Regex("\\s+")).filter { norm(it).isNotEmpty() }
    fun starts(all: List<String>, head: List<String>): Boolean {
        if (all.size <= head.size) return false
        return head.indices.count { norm(all[it]) == norm(head[it]) } >= head.size * 0.7
    }
    /** Parecidas: iguales, a medio decir o mal oídas por una letra o dos. */
    private fun like(a: String, b: String): Boolean {
        if (a == b) return true
        val n = minOf(a.length, b.length); if (n < 3) return false
        if (a.startsWith(b) || b.startsWith(a)) return true
        if (kotlin.math.abs(a.length - b.length) > 2) return false
        var p = IntArray(b.length + 1) { it }
        for (i in a.indices) { val q = IntArray(b.length + 1); q[0] = i + 1; for (j in b.indices) q[j + 1] = minOf(q[j] + 1, p[j + 1] + 1, p[j] + if (a[i] == b[j]) 0 else 1); p = q }
        return p[b.length] <= maxOf(a.length, b.length) / 3
    }
    /**
     * Quita del principio lo que sea su propia voz colada por el micrófono y deja lo tuyo.
     * sure: la voz siguió cuando ella se calló, así que hay alguien hablando. voiced: el micrófono acaba de notar una voz.
     * near: lo que sonaba justo entonces; una orden de callarse solo puede ser eco si estaba ahí. final: la frase ya está cerrada.
     */
    fun withoutEcho(w: List<String>, spoken: List<String>, sure: Boolean, voiced: Boolean, near: List<String> = spoken, final: Boolean = false): List<String> {
        if (isStop(w.joinToString(" "))) return if (sure || !echoes(w.map(::norm), near.flatMap(::split).map(::norm), final)) w else emptyList()
        val s = spoken.flatMap(::split).map(::norm); if (s.isEmpty()) return w
        val t = w.map(::norm)
        if (t.size < 3) { val last = spoken.takeLast(3).flatMap(::split).map(::norm)
            val hers = t.all { x -> last.any { like(x, it) } }
            return if (sure || !hers && t.any { it in Language.pack.stop }) w else if (hers || !voiced && t.size < 2) emptyList() else w }
        // Lo suyo acaba donde mejor encaja con lo que ella ha dicho: cada palabra que casa suma y cada una que no, resta.
        var cut = 0; var top = 0.0; val n = t.size
        for (st in s.indices) { if (!like(t[0], s[st]) && !like(t[1], s[st]) && !like(t[2], s[st])) continue
            val win = s.subList(st, minOf(s.size, st + n + 4)); var p = IntArray(win.size + 1)
            for (i in 0 until n) { val q = IntArray(win.size + 1)
                for (j in win.indices) q[j + 1] = if (like(t[i], win[j])) maxOf(p[j] + 1, q[j], p[j + 1]) else maxOf(q[j], p[j + 1])
                p = q; val hit = p[minOf(win.size, i + 5)]; val score = hit - 1.2 * (i + 1 - hit)
                if (score > top) { top = score; cut = i + 1 } } }
        if (cut == 0 || top < 1.5) return w
        val rest = w.drop(cut)
        return if (rest.size < 2 && !(sure && rest.isNotEmpty()) && rest.none { norm(it) in Language.pack.stop }) emptyList() else rest
    }
    /** Todas esas palabras las estaba diciendo ella, y tantas veces como se han oído. A medio transcribir, «para» aún puede ser su «paraguas». */
    private fun echoes(t: List<String>, near: List<String>, final: Boolean) =
        t.distinct().all { x -> t.count { it == x } <= near.count { it == x || !final && x.length >= 3 && it.startsWith(x) } }
    fun isStop(t: String): Boolean { val w = split(t).map(::norm); return w.size in 1..5 && w.any { it in Language.pack.stop } && w.all { it in Language.pack.stop || it in Language.pack.soft } }
}
