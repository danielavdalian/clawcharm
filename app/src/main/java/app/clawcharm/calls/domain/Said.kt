package app.clawcharm.calls.domain

/** Qué parte de una respuesta ya se ha dicho, aunque llegue montada de otra manera. */
object Said {
    fun join(a: String, t: String) = a + Words.norm(t)
    /** Desde dónde seguir en [t], o null si aún hay poco texto para saberlo. */
    fun end(t: String, said: String, done: Boolean): Int? {
        val at = ArrayList<Int>(); val b = StringBuilder()
        t.forEachIndexed { i, c -> for (x in Words.norm(c.toString())) { b.append(x); at += i + 1 } }
        val n = b.toString(); if (said.isEmpty() || n.isEmpty()) return 0
        if (n.length < MIN) return if (!done) null else if (said.endsWith(n)) t.length else 0
        if (n in said) return t.length
        // Lo último dicho está dentro: se sigue detrás. Si lo de delante no se llegó a decir, ya es pasado.
        val tail = said.takeLast(60); if (tail.length >= MIN) { val i = n.lastIndexOf(tail); if (i >= 0) return at[i + tail.length - 1] }
        for (k in minOf(n.length, said.length) downTo MIN) if (said.regionMatches(said.length - k, n, 0, k)) return at[k - 1]
        return 0
    }
    private const val MIN = 12
}
