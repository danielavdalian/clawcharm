package app.clawcharm.esp.domain

import kotlin.math.abs

/**
 * Lleva las cuentas de una prueba de eco: qué se mandó, qué volvió y cuánto tardó.
 * No sabe nada de Bluetooth: [nowUs] es un reloj en µs y las tramas entran y salen como bytes.
 * Los relojes de la app y la placa no están sincronizados, así que nada aquí resta uno con otro:
 * el viaje de ida y vuelta se mide con el reloj de la app y la variación con diferencias del mismo reloj.
 */
class EchoMeter(private val nowUs: () -> Long) {
    private var seq = 0L
    private var sent = 0; private var sentBytes = 0L
    private var firstSend = -1L; private var lastEvent = 0L
    private val seen = HashSet<Long>()
    private val rtt = ArrayList<Long>()
    private var duplicates = 0; private var malformed = 0; private var recvBytes = 0L
    private var prevApp = -1L; private var prevEsp = -1L; private var upJitterSum = 0.0; private var upJitterN = 0
    private var flowGot = 0; private var flowLost = 0L; private var flowNext = -1L; private var flowBytes = 0L
    private var prevFlowAt = -1L; private var prevFlowEsp = -1L; private var flowJitterSum = 0.0; private var flowJitterN = 0
    private var lateFlow = 0
    // Caudal del flujo: del primero al último que llega (no depende de que la app haya mandado ecos).
    private var firstFlowAt = -1L; private var lastFlowAt = -1L; private var firstFlowBytes = 0L

    @Synchronized fun reset() {
        seq = 0; sent = 0; sentBytes = 0; firstSend = -1; lastEvent = 0; seen.clear(); rtt.clear(); duplicates = 0; malformed = 0; recvBytes = 0
        prevApp = -1; prevEsp = -1; upJitterSum = 0.0; upJitterN = 0
        flowGot = 0; flowLost = 0; flowNext = -1; flowBytes = 0; prevFlowAt = -1; prevFlowEsp = -1; flowJitterSum = 0.0; flowJitterN = 0; lateFlow = 0
        firstFlowAt = -1; lastFlowAt = -1; firstFlowBytes = 0
    }

    /** La siguiente trama de eco, con [size] bytes de audio (relleno reconocible: el contador repetido). */
    @Synchronized fun nextEco(size: Int = EchoProtocol.ULAW_FRAME): ByteArray {
        val t = nowUs()
        if (firstSend < 0) firstSend = t
        val n = seq++
        val f = EchoFrame(EchoProtocol.ECO, n and EchoProtocol.MASK, t and EchoProtocol.MASK, 0, ByteArray(size) { (n + it).toByte() }).encode()
        sent++; sentBytes += f.size; lastEvent = t
        return f
    }

    /** Llegó una trama de la placa. [at] es el momento de llegada; por omisión, ahora. */
    @Synchronized fun onFrame(raw: ByteArray, at: Long = nowUs()) {
        val f = EchoFrame.decode(raw)
        if (f == null) { malformed++; return }
        lastEvent = at; recvBytes += raw.size
        when (f.kind) {
            // En eco puro la placa devuelve los bytes tal cual (tipo ECO, sin sello de la placa): vale para el viaje de ida y vuelta, no para la variación de subida.
            EchoProtocol.ECO_RESP, EchoProtocol.ECO -> {
                if (!seen.add(f.seq)) { duplicates++; return }
                rtt += (at - f.tApp) and EchoProtocol.MASK
                if (f.kind != EchoProtocol.ECO_RESP) return
                // Variación en la subida: cuánto se separan en la placa dos tramas respecto a cuánto se separaron al enviarlas.
                if (prevApp >= 0) { upJitterSum += abs(step(f.tEsp, prevEsp) - step(f.tApp, prevApp)).toDouble(); upJitterN++ }
                prevApp = f.tApp; prevEsp = f.tEsp
            }
            EchoProtocol.FLUJO -> {
                flowBytes += raw.size
                if (firstFlowAt < 0) { firstFlowAt = at; firstFlowBytes = raw.size.toLong() }
                lastFlowAt = at
                if (flowNext >= 0) { val d = ((f.seq - flowNext) and EchoProtocol.MASK).toInt(); if (d == 0) flowNext = (f.seq + 1) and EchoProtocol.MASK else if (d > 0) { flowLost += d; flowNext = (f.seq + 1) and EchoProtocol.MASK } else lateFlow++ }
                else flowNext = (f.seq + 1) and EchoProtocol.MASK
                flowGot++
                if (prevFlowAt >= 0) { flowJitterSum += abs((at - prevFlowAt) - step(f.tEsp, prevFlowEsp)).toDouble(); flowJitterN++ }
                prevFlowAt = at; prevFlowEsp = f.tEsp
            }
            else -> malformed++
        }
    }

    /** Diferencia de dos tiempos de 32 bits, con signo y aguantando que den la vuelta. */
    private fun step(a: Long, b: Long): Long = ((a - b) and EchoProtocol.MASK).toInt().toLong()

    @Synchronized fun report(link: Int = 0): EchoReport {
        val s = rtt.sorted()
        fun pct(p: Int) = if (s.isEmpty()) 0L else s[((s.size * p + 99) / 100 - 1).coerceIn(0, s.size - 1)]
        val span = if (firstSend < 0) 0L else maxOf(0L, lastEvent - firstSend)
        return EchoReport(sent, rtt.size, (sent - rtt.size).coerceAtLeast(0), duplicates, malformed, link,
            s.firstOrNull() ?: 0, if (s.isEmpty()) 0 else s.sum() / s.size, pct(50), pct(95), s.lastOrNull() ?: 0,
            if (upJitterN == 0) 0.0 else upJitterSum / upJitterN, span, sentBytes, recvBytes,
            flowGot, flowLost, if (flowJitterN == 0) 0.0 else flowJitterSum / flowJitterN, flowBytes,
            flowSpanUs = if (firstFlowAt < 0) 0 else maxOf(0L, lastFlowAt - firstFlowAt), flowFirstBytes = firstFlowBytes)
    }
}

/** El resultado de una prueba. Tiempos en µs. [appDrops]: tramas que el móvil no llegó a mandar. */
data class EchoReport(
    val sent: Int, val received: Int, val lost: Int, val duplicates: Int, val malformed: Int, val appDrops: Int,
    val rttMin: Long, val rttAvg: Long, val rttP50: Long, val rttP95: Long, val rttMax: Long,
    val upJitter: Double, val spanUs: Long, val sentBytes: Long, val recvBytes: Long,
    val flowReceived: Int, val flowLost: Long, val flowJitter: Double, val flowBytes: Long,
    /** Del primer flujo al último, en µs, y los bytes del primero (que no cuentan: el reloj empieza con él). */
    val flowSpanUs: Long = 0, val flowFirstBytes: Long = 0,
) {
    private fun kbps(bytes: Long) = if (spanUs <= 0) 0.0 else bytes * 8.0 * 1000 / spanUs
    val upKbps get() = kbps(sentBytes)
    val downKbps get() = kbps(recvBytes)
    /** Bajada del flujo que genera la placa: bytes tras el primero entre el primero y el último. 0 si llegó uno solo. */
    val flowKbps get() = if (flowSpanUs <= 0) 0.0 else (flowBytes - flowFirstBytes) * 8.0 * 1000 / flowSpanUs
    /** Porcentaje de tramas de eco que no volvieron. */
    val lossPercent get() = if (sent == 0) 0.0 else lost * 100.0 / sent

    fun text(stats: EspStats? = null): String = buildString {
        fun ms(us: Long) = "%.1f".format(us / 1000.0)
        appendLine("Eco: enviadas $sent, vueltas $received, perdidas $lost (%.1f %%), repetidas $duplicates, mal formadas $malformed".format(lossPercent))
        if (appDrops > 0) appendLine("El móvil tiró $appDrops tramas antes de enviarlas")
        if (received > 0) {
            appendLine("Ida y vuelta (ms): mín ${ms(rttMin)}, media ${ms(rttAvg)}, p50 ${ms(rttP50)}, p95 ${ms(rttP95)}, máx ${ms(rttMax)}")
            appendLine("Variación de subida: %.2f ms".format(upJitter / 1000))
        }
        if (sent > 0) appendLine("Caudal (con cabecera): subida %.1f kb/s, bajada %.1f kb/s en %.1f s".format(upKbps, downKbps, spanUs / 1e6))
        if (flowReceived > 0) appendLine("Flujo de la placa: recibidas $flowReceived, perdidas $flowLost, variación %.2f ms, %.1f kb/s en %.1f s".format(flowJitter / 1000, flowKbps, flowSpanUs / 1e6))
        if (stats != null) appendLine("Placa: recibió ${stats.rxFrames} tramas (${stats.rxBytes} B), saltos de contador ${stats.seqLost}, envió ${stats.txFrames}, fallos al enviar ${stats.txFail}, cola llena ${stats.qDrops}, MTU ${stats.mtu}, intervalo %.2f ms".format(stats.intervalMs))
    }.trimEnd()
}
