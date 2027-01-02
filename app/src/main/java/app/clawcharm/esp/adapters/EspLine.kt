package app.clawcharm.esp.adapters

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.clawcharm.calls.ports.VoiceLine
import app.clawcharm.esp.domain.Down8k
import app.clawcharm.esp.domain.EchoProtocol
import app.clawcharm.esp.domain.LinePacer
import app.clawcharm.esp.ports.EspLink
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * La voz de tu agente, por el altavoz de la placa. Remuestrea a μ-law 8 kHz ([Down8k]) y la manda a 1 trama de 20 ms cada 20 ms
 * con 100 ms de adelanto ([LinePacer]); la placa tiene el colchón de jitter y el semidúplex. Hace lo mismo que el `Speaker` del móvil
 * con los tres avisos de `VoiceLine`: `started` al empezar cada frase, `written` al acabar de mandarla, `drained` cuando ya ha sonado todo.
 * [flushOnKill]: al cortarla, vaciar también el búfer de la placa (no para los tonos, que no deben llevarse la voz que viene detrás).
 * SIN PROBAR EN UN MÓVIL.
 */
class EspLine(
    private val link: EspLink, private val rate: Int,
    private val started: (String) -> Unit, private val written: () -> Unit, private val drained: () -> Unit,
    private val skipSilence: Boolean = false, private val flushOnKill: Boolean = true,
) : Thread("esp-voz"), VoiceLine {
    private val h = Handler(Looper.getMainLooper())
    private val pacer = LinePacer { EspCall.seq.getAndIncrement() }
    private val down = Down8k(rate)
    private val inbox = LinkedBlockingQueue<Pair<String, ByteArray>>()
    private val converting = AtomicLong()
    private val lock = Object()
    @Volatile private var dead = false
    private fun now() = SystemClock.elapsedRealtime()
    private fun wake() = synchronized(lock) { lock.notifyAll() }

    override val aheadMs get() = converting.get() + pacer.aheadMs(now())
    override fun say(text: String, pcm: ByteArray) { converting.addAndGet(pcm.size / 2 * 1000L / rate); inbox += text to pcm; wake() }
    override fun hold(on: Boolean) { if (dead) return; pacer.hold(on); link.control(EchoProtocol.pause(on)); wake() }
    override fun kill() {
        if (dead) return
        dead = true; pacer.kill(); inbox.clear()
        if (flushOnKill) link.control(EchoProtocol.flush())
        wake()
    }

    override fun run() {
        try {
            while (!dead) {
                while (true) {
                    val k = inbox.poll() ?: break
                    val ms = k.second.size / 2 * 1000L / rate
                    pacer.add(k.first, down.run(k.second), skipSilence); converting.addAndGet(-ms)
                }
                when (val s = pacer.poll(now())) {
                    is LinePacer.Step.Send -> {
                        if (s.frame.isNotEmpty()) link.send(s.frame)
                        s.started?.let { t -> h.post { if (!dead) started(t) } }
                        if (s.written) h.post { if (!dead) written() }
                    }
                    is LinePacer.Step.Sleep -> if (s.ms > 0) synchronized(lock) { if (!dead && inbox.isEmpty()) lock.wait(s.ms) }
                    LinePacer.Step.Drained -> h.post { if (!dead) drained() }
                    LinePacer.Step.Idle -> synchronized(lock) { if (!dead && inbox.isEmpty()) lock.wait(500) }
                }
            }
        } catch (_: InterruptedException) {}
    }
}
