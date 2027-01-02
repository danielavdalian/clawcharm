package app.clawcharm.esp.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** μ-law G.711, igual que esp/src/voice_core.h (`ulawEnc`/`ulawDec`) y que UlawDown/SoundFormat. Los vectores de prueba son los mismos. */
object Ulaw {
    const val SILENCE: Byte = -1   // 0xFF
    fun encode(pcm: Int): Byte {
        var s = pcm; val sign = if (s < 0) { s = -s; 0x80 } else 0
        s = minOf(s, 32635) + 0x84
        var e = 7; var m = 0x4000
        while (e > 0 && s and m == 0) { e--; m = m shr 1 }
        return (sign or (e shl 4) or ((s shr (e + 3)) and 0x0f)).inv().toByte()
    }
    fun decode(b: Byte): Int {
        val u = b.toInt().inv() and 255
        val t = (((u and 15) shl 3) + 0x84) shl ((u and 0x70) shr 4)
        return if (u and 0x80 != 0) 0x84 - t else t - 0x84
    }
}

/**
 * De PCM 16 bit little-endian a cualquier velocidad (24 kHz en OpenAI, 16 kHz...) a μ-law 8 kHz, que es lo que cabe por BLE.
 * Filtro paso bajo (seno cardinal con ventana de Hann, corte a 3,7 kHz) evaluado en cada muestra de salida, así vale para
 * razones no enteras. Recuerda el final de cada trozo: se le pueden dar frases seguidas sin que se note la unión.
 */
class Down8k(private val rate: Int) {
    private val ratio = rate / 8000.0
    private val half = ceil(ratio * 4).toInt()
    private val fc = 3700.0 / rate
    private var buf = ShortArray(half)
    private var pos = half.toDouble()

    fun run(pcm: ByteArray): ByteArray {
        val n = pcm.size / 2
        val x = buf.copyOf(buf.size + n)
        for (i in 0 until n) x[buf.size + i] = ((pcm[2 * i].toInt() and 255) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
        val out = ByteArray(((x.size - pos) / ratio).toInt().coerceAtLeast(0) + 1); var k = 0
        var p = pos
        while (p + half < x.size) {
            val c = floor(p).toInt(); var acc = 0.0; var sum = 0.0
            for (i in c - half + 1..c + half) {
                val d = i - p
                val w = (if (d == 0.0) 2 * fc else sin(2 * PI * fc * d) / (PI * d)) * (0.5 + 0.5 * cos(PI * d / half))
                acc += w * x[i]; sum += w
            }
            out[k++] = Ulaw.encode((acc / sum).toInt().coerceIn(-32767, 32767))
            p += ratio
        }
        val keep = (floor(p).toInt() - half).coerceAtLeast(0)
        buf = x.copyOfRange(keep, x.size); pos = p - keep
        return out.copyOf(k)
    }
}

/** De μ-law 8 kHz a PCM 16 kHz (el formato del micrófono de la app, [app.clawcharm.calls.domain.MicFormat]): interpola entre muestras. */
class Up16k {
    private var prev = 0
    fun run(ulaw: ByteArray): ShortArray {
        val o = ShortArray(ulaw.size * 2)
        for (i in ulaw.indices) { val s = Ulaw.decode(ulaw[i]); o[2 * i] = ((prev + s) / 2).toShort(); o[2 * i + 1] = s.toShort(); prev = s }
        return o
    }
}

/**
 * Lo que llega del micrófono de la placa (tramas MIC de 160 B de μ-law = 20 ms) convertido en tramas de 320 muestras a 16 kHz,
 * que es lo que el motor de llamadas espera de `CallSound.mic`. Si faltan tramas (saltos de contador) rellena con silencio para que el tiempo no se encoja.
 */
class MicFeed(private val each: (ShortArray) -> Unit) {
    private val up = Up16k()
    private var pending = ShortArray(0)
    private var next = -1L
    @Volatile var frames = 0; private set
    @Volatile var lost = 0L; private set
    @Volatile var silent = 0; private set

    @Synchronized fun onFrame(raw: ByteArray) {
        val f = EchoFrame.decode(raw) ?: return
        if (f.kind != EchoProtocol.MIC) return
        if (next >= 0) {
            val d = ((f.seq - next) and EchoProtocol.MASK).toInt()
            if (d < 0 || d > 1_000_000) return                  // repetida o atrasada
            if (d > 0) { lost += d; if (d <= GAP_FILL) repeat(d) { emit(ByteArray(EchoProtocol.ULAW_FRAME) { Ulaw.SILENCE }) } }
        }
        next = (f.seq + 1) and EchoProtocol.MASK
        frames++
        // Nada que oír: la placa manda silencio puro mientras suena su altavoz.
        if (f.payload.all { it == Ulaw.SILENCE }) silent++
        emit(f.payload)
    }

    private fun emit(ulaw: ByteArray) {
        pending += up.run(ulaw)
        var at = 0
        while (pending.size - at >= FRAME) { each(pending.copyOfRange(at, at + FRAME)); at += FRAME }
        if (at > 0) pending = pending.copyOfRange(at, pending.size)
    }

    private companion object { const val FRAME = 320; const val GAP_FILL = 5 }
}

/**
 * El ritmo con que se manda la voz a la placa: una trama de 160 B (20 ms) cada 20 ms, con 100 ms de adelanto para que el
 * búfer de jitter de la placa tenga colchón. Sin dependencias de Android ni de hilos: el hilo que lo use pide [poll] y hace lo que diga.
 * Si el altavoz de la placa se queda sin audio en mitad de una frase, suena entrecortado; si se le manda de golpe, se llena: por eso el reloj.
 */
class LinePacer(private val seq: () -> Long) {
    sealed interface Step {
        /** Manda [frame]. [started]: la frase empieza (si no es null). [written]: era la última trama de la frase. */
        class Send(val frame: ByteArray, val started: String?, val written: Boolean) : Step
        class Sleep(val ms: Long) : Step
        /** Todo lo mandado ya ha sonado. */
        object Drained : Step
        object Idle : Step
    }

    private class Item(val text: String, val frames: List<ByteArray?>) { var at = 0 }
    private val items = ArrayDeque<Item>()
    private var active = false
    private var t0 = 0L
    private var sent = 0
    var held = false; private set

    /** [skipSilence]: las tramas que son todo silencio no se mandan (el tiempo sí pasa); para tonos, que así no tienen callada la placa. */
    @Synchronized fun add(text: String, ulaw: ByteArray, skipSilence: Boolean = false) {
        val n = (ulaw.size + FRAME - 1) / FRAME
        val frames = List(n) { i ->
            val f = ByteArray(FRAME) { Ulaw.SILENCE }; val len = minOf(FRAME, ulaw.size - i * FRAME); System.arraycopy(ulaw, i * FRAME, f, 0, len)
            if (skipSilence && f.all { it == Ulaw.SILENCE }) null else f
        }
        if (n > 0) items.addLast(Item(text, frames))
    }

    @Synchronized fun hold(on: Boolean) { held = on; if (!on) active = false }
    @Synchronized fun kill() { items.clear(); active = false; sent = 0 }

    /** Milisegundos de voz mandados o pendientes que aún no han sonado. */
    @Synchronized fun aheadMs(now: Long): Long {
        val queued = items.sumOf { it.frames.size - it.at } * FRAME_MS
        val playing = if (active) maxOf(0L, end(now)) else 0L
        return queued + playing
    }
    private fun end(now: Long) = t0 + sent * FRAME_MS + LATENCY - now

    @Synchronized fun poll(now: Long): Step {
        if (held) return Step.Sleep(FRAME_MS)
        if (items.isEmpty()) {
            if (!active) return Step.Idle
            val left = end(now)
            if (left <= 0) { active = false; sent = 0; return Step.Drained }
            return Step.Sleep(minOf(left, FRAME_MS))
        }
        if (!active) { active = true; t0 = now; sent = 0 }
        while (true) {
            val cur = items.firstOrNull() ?: return Step.Sleep(0)
            val due = t0 + maxOf(0, sent - LEAD_FRAMES + 1) * FRAME_MS   // las primeras LEAD_FRAMES salen de golpe
            if (now < due) return Step.Sleep(due - now)
            val i = cur.at++
            val frame = cur.frames[i]
            val first = i == 0; val last = cur.at >= cur.frames.size
            sent++
            if (last) items.removeFirst()
            val text = if (first) cur.text else null
            if (frame != null) return Step.Send(EchoFrame(EchoProtocol.SPK, seq() and EchoProtocol.MASK, 0, 0, frame).encode(), text, last)
            // Trama en silencio de un tono: no se manda, pero el tiempo pasa y la frase empieza y acaba igual.
            if (first || last) return Step.Send(ByteArray(0), text, last)
        }
    }

    companion object {
        const val FRAME = 160
        const val FRAME_MS = 20L
        /** Tramas que se mandan sin esperar: el colchón de 100 ms de la placa. */
        const val LEAD_FRAMES = 5
        /** Lo que tarda en sonar lo último que se manda (cola de la placa). */
        const val LATENCY = 80L
    }
}
