package app.clawcharm.calls.domain

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicTest {
    private fun voice(volume: Int, hz: Double = 140.0, at: Int = 0) = ShortArray(320) { (sin(2 * PI * hz * (at * 320 + it) / 16000) * volume).toInt().toShort() }
    private fun noise(volume: Int, r: Random) = ShortArray(320) { r.nextInt(-volume, volume + 1).toShort() }

    @Test fun `una voz tiene tono y un soplido no`() {
        val t = Pitch(); assertTrue((0 until 10).map { t.voiced(voice(4000, at = it)) }.drop(1).all { it })
        val r = Random(7); val n = Pitch(); assertFalse((0 until 10).any { n.voiced(noise(4000, r)) })
    }
    @Test fun `nota cuándo empiezas a hablar`() {
        val v = Vad { 0L }; val r = Random(1); repeat(50) { v.feed(noise(60, r), false) }; assertFalse(v.on)
        var on = 0; for (i in 0 until 15) { v.feed(voice(5000, at = i), false); if (v.on) on++ }
        assertTrue(v.on); assertTrue(v.near); assertEquals(8, on)
    }
    @Test fun `la puerta tapa lo flojo y no se come la primera sílaba`() {
        val p = NearGate(); val loud = voice(5000); val low = voice(50)
        repeat(30) { p.pass(low, near = false, soft = false).forEach { f -> assertTrue(f.all { it.toInt() == 0 }) } }
        var out = emptyList<ShortArray>(); for (i in 0 until 7) out = p.pass(loud, near = true, soft = true)
        assertTrue(p.open); assertTrue("salen también los tramos guardados", out.size > 7); assertTrue(out.last() === loud)
    }
    @Test fun `al callarte la puerta se cierra poco a poco`() {
        val p = NearGate(); repeat(8) { p.pass(voice(5000), near = true, soft = true) }
        repeat(20) { p.pass(voice(50), near = false, soft = false) }; assertTrue(p.open)
        repeat(10) { p.pass(voice(50), near = false, soft = false) }; assertFalse(p.open)
    }
    @Test fun `baja a la mitad de muestras y el silencio sigue siendo silencio`() {
        val b = UlawDown().ulaw(ShortArray(320)); assertEquals(160, b.size); assertTrue(b.all { it == 0xff.toByte() })
    }
    @Test fun `lo que sale en μ-law vuelve casi igual`() {
        val down = UlawDown(); down.ulaw(voice(8000)); val back = SoundFormat.read(down.ulaw(voice(8000, at = 1)), "ulaw_8000").first
        val top = (0 until back.size / 2).maxOf { (back[it * 2].toInt() and 255 or (back[it * 2 + 1].toInt() shl 8)) }
        assertTrue("$top", top in 7400..8600)
    }
}
