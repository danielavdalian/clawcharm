package app.clawcharm.calls.domain

/** Lo que devuelve cada servicio de voz: en crudo suena al momento; en archivo, entero. */
object SoundFormat {
    /** El audio y su velocidad, o 0 si es un archivo que tiene que abrir el móvil. */
    fun read(b: ByteArray, format: String): Pair<ByteArray, Int> {
        val f = format.lowercase(); fun at(i: Int) = b.getOrElse(i) { 0 }.toInt() and 255
        val file = at(0) == 'R'.code && at(1) == 'I'.code || at(0) == 'O'.code && at(1) == 'g'.code || at(0) == 'I'.code && at(1) == 'D'.code || at(0) == 'f'.code && at(1) == 'L'.code || at(4) == 'f'.code && at(5) == 't'.code && at(6) == 'y'.code || at(0) == 0x1a && at(1) == 0x45
        if (file) return b to 0
        val n = Regex("(\\d{4,6})").find(f)?.value?.toInt() ?: Regex("(\\d+)khz").find(f)?.groupValues?.get(1)?.toInt()?.times(1000)
        if ("ulaw" in f || "mulaw" in f) return wide(b) to (n ?: 8000)
        // «pcm» a secas es a 24 kHz en OpenAI y en los que lo imitan.
        if ("pcm" in f) return b to (n ?: 24000)
        return b to 0
    }
    private fun wide(b: ByteArray) = ByteArray(b.size * 2).also { o -> for (i in b.indices) { val u = b[i].toInt().inv() and 255
        var v = ((u and 15 shl 3) + 0x84 shl (u shr 4 and 7)) - 0x84; if (u and 128 != 0) v = -v; o[i * 2] = v.toByte(); o[i * 2 + 1] = (v shr 8).toByte() } }
}
