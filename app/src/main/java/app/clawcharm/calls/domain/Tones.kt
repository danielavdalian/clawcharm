package app.clawcharm.calls.domain

import app.clawcharm.calls.ports.Tone
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Los tonos de la llamada, hechos a mano: cada uno es una vuelta entera, que se repite sin que se note la junta. */
object Tones {
    /** Muestras por segundo. */
    const val RATE = 16_000
    private val made = HashMap<Tone, ShortArray>()
    fun of(t: Tone): ShortArray = made.getOrPut(t) { when (t) {
        // El de toda la vida al llamar a alguien: un pitido largo y un silencio.
        Tone.RING -> loop(RING).also { beep(it, 0, BEEP, 425.0, 0.16) }
        // Dos toques suaves: te ha oído. Son tan cortos y van tan separados para que el detector de voz no los tome por ti si se cuelan por el micrófono.
        Tone.THINK -> loop(2400).also { tap(it, 0, 587.3, 0.13); tap(it, 260, 880.0, 0.11) }
        Tone.WAIT -> loop(4500).also { tap(it, 0, 587.3, 0.09) }
    } }
    private const val RING = 4500; private const val BEEP = 1500
    /** A los [ms] de empezar el tono de llamada, está callado. Con margen, porque el altavoz va con retraso. */
    fun betweenRings(ms: Long) = ms % RING in BEEP + 400..RING - 100
    private fun loop(ms: Int) = ShortArray(RATE / 1000 * ms)
    /** Un pitido seguido, que entra y sale sin chasquido. */
    private fun beep(o: ShortArray, at: Int, ms: Int, hz: Double, loud: Double) { val n = RATE / 1000 * ms; val edge = RATE / 50
        for (i in 0 until n) o[at * RATE / 1000 + i] = (sin(2 * PI * hz * i / RATE) * loud * min(1.0, min(i, n - 1 - i).toDouble() / edge) * Short.MAX_VALUE).toInt().toShort() }
    /** Un toque de madera: suena y se apaga solo. */
    private fun tap(o: ShortArray, at: Int, hz: Double, loud: Double) { val n = RATE / 1000 * TAP; val edge = RATE / 250
        for (i in 0 until n) { val k = at * RATE / 1000 + i; val s = i.toDouble() / RATE
            o[k] = (o[k] + (sin(2 * PI * hz * s) + 0.25 * sin(2 * PI * hz * 3 * s) * exp(-s * 60)) * exp(-s * 28) * loud * min(1.0, min(i, n - 1 - i).toDouble() / edge) * Short.MAX_VALUE).toInt().toShort() } }
    private const val TAP = 100
}
