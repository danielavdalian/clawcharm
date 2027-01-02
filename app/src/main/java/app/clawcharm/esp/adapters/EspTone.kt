package app.clawcharm.esp.adapters

import app.clawcharm.calls.domain.Tones
import app.clawcharm.calls.ports.Playing
import app.clawcharm.calls.ports.Tone
import app.clawcharm.esp.ports.EspLink

/** Los tonos de la llamada (llamando, pensando, esperando) por el altavoz de la placa, en bucle hasta [stop]. SIN PROBAR EN UN MÓVIL. */
class EspTone(link: EspLink, t: Tone) : Playing {
    private val line = EspLine(link, Tones.RATE, {}, {}, {}, skipSilence = true, flushOnKill = false).also { it.start() }
    @Volatile private var over = false
    init {
        val pcm = Tones.of(t); val b = ByteArray(pcm.size * 2) { (pcm[it / 2].toInt() shr (8 * (it % 2))).toByte() }
        kotlin.concurrent.thread(name = "esp-tono") { try { while (!over) { if (line.aheadMs < 400) line.say("", b); Thread.sleep(100) } } catch (_: InterruptedException) {} }
    }
    override fun stop() { if (over) return; over = true; line.kill() }
}
