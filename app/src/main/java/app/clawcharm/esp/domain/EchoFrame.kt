package app.clawcharm.esp.domain

/**
 * Protocolo del eco BLE con la placa (StickS3). Lo mismo está en esp/src/frame.h y en docs/esp-voz.md §4:
 * si cambia uno, cambian los tres. Todo en little-endian; los tiempos son µs de 32 bits que dan la vuelta.
 */
object EchoProtocol {
    const val DEVICE_NAME = "Clawcharm-ESP"
    const val SERVICE = "6f1c0001-3b5a-4c8e-9d27-c1a4e5b0a001"
    /** app → placa (Write sin respuesta). */
    const val RX = "6f1c0002-3b5a-4c8e-9d27-c1a4e5b0a001"
    /** placa → app (Notify). */
    const val TX = "6f1c0003-3b5a-4c8e-9d27-c1a4e5b0a001"
    /** Órdenes (Write) e informes (Notify). */
    const val CTL = "6f1c0004-3b5a-4c8e-9d27-c1a4e5b0a001"
    /** Firmware nuevo ([OtaProtocol]): Write, Write sin respuesta y Notify. Una placa que no la tiene lleva un firmware sin emparejado seguro. */
    const val OTA = "6f1c0005-3b5a-4c8e-9d27-c1a4e5b0a001"

    const val WANT_MTU = 247
    const val HEADER = 13
    /** 20 ms de μ-law a 8 kHz: lo que saldría de [UlawDown] por cada trama del micro. */
    const val ULAW_FRAME = 160
    const val MASK = 0xFFFFFFFFL

    const val ECO = 1
    const val ECO_RESP = 2
    const val FLUJO = 3
    /** Voz: micro de la placa → app (con 160 B de μ-law) y app → altavoz de la placa. */
    const val MIC = 4
    const val SPK = 5
    /** Un trozo de la imagen de la mascota, con cabecera propia ([image]). */
    const val IMG = 6

    private const val MODO = 1
    private const val RESET = 2
    private const val FLUJO_ON = 3
    private const val FLUJO_OFF = 4
    private const val STATS = 5
    const val STATS_REPLY = 0x85

    // Hito 3 (voz). Los mismos números están en esp/src/frame.h.
    private const val PTT_SESSION = 0x18
    private const val PET = 0x11
    private const val FLUSH = 0x12
    private const val PAUSA = 0x13
    private const val VOLUMEN = 0x14
    private const val LLAMADA = 0x15
    private const val MASCOTA = 0x20
    private const val IMG_INI = 0x21
    /** Cabecera de un trozo de imagen: tipo, id y posición. */
    const val IMG_HEADER = 6
    /** Flags de la orden PET. */
    const val PET_MUTED = 1
    const val PET_RINGING = 2

    fun mode(measure: Boolean) = byteArrayOf(MODO.toByte(), if (measure) 1 else 0)
    fun reset() = byteArrayOf(RESET.toByte())
    fun flowOn(len: Int, periodMs: Int) = byteArrayOf(FLUJO_ON.toByte(), len.coerceIn(1, 231).toByte(), periodMs.toByte(), (periodMs shr 8).toByte())
    fun flowOff() = byteArrayOf(FLUJO_OFF.toByte())
    fun stats() = byteArrayOf(STATS.toByte())
    /** Solo el firmware PTT entiende esta orden; nunca pedir al firmware anterior que abra el micro. */
    fun session(on: Boolean, token: Int) = byteArrayOf(PTT_SESSION.toByte(), if (on) 1 else 0, token.toByte())
    /** [mood]: el ordinal de `Mood` en la app (IDLE 0, THINK 1, WORK 2, TALK 3, ERR 4, OFF 5). */
    fun pet(mood: Int, flags: Int) = byteArrayOf(PET.toByte(), mood.coerceIn(0, 5).toByte(), flags.toByte())
    fun flush() = byteArrayOf(FLUSH.toByte())
    fun pause(on: Boolean) = byteArrayOf(PAUSA.toByte(), if (on) 1 else 0)
    fun volume(v: Int) = byteArrayOf(VOLUMEN.toByte(), v.coerceIn(0, 255).toByte())
    /** Pregunta el volumen sin cambiarlo. */
    fun askVolume() = byteArrayOf(VOLUMEN.toByte())
    /** Cómo va la llamada en el móvil; [seen]: la última pulsación del botón recibida (0, ninguna), para que la placa no la repita. */
    fun call(state: BoardCall, seen: Int) = byteArrayOf(LLAMADA.toByte(), state.ordinal.toByte(), seen.toByte())
    /** Qué imagen usa cada `Mood`, por su CRC-32; 0, ninguna. */
    fun pet(crcs: List<Long>): ByteArray { val b = ByteArray(1 + 4 * crcs.size); b[0] = MASCOTA.toByte(); crcs.forEachIndexed { i, c -> put(b, 1 + 4 * i, c) }; return b }
    fun imageStart(id: Int, w: Int, h: Int, crc: Long): ByteArray { val b = ByteArray(8); b[0] = IMG_INI.toByte(); b[1] = id.toByte(); b[2] = w.toByte(); b[3] = h.toByte(); put(b, 4, crc); return b }
    fun image(id: Int, bytes: ByteArray, at: Int, n: Int): ByteArray { val b = ByteArray(IMG_HEADER + n); b[0] = IMG.toByte(); b[1] = id.toByte(); put(b, 2, at.toLong()); bytes.copyInto(b, IMG_HEADER, at, at + n); return b }

    internal fun put(b: ByteArray, at: Int, v: Long) { for (i in 0..3) b[at + i] = (v shr (8 * i)).toByte() }
    internal fun get(b: ByteArray, at: Int): Long { var v = 0L; for (i in 0..3) v = v or ((b[at + i].toLong() and 255) shl (8 * i)); return v }
}

/** Lo que la placa cuenta por control, aparte del informe de medida ([EspStats]). */
sealed interface BoardNote {
    /** Botón A. [n] cambia en cada pulsación y se repite si la placa la reenvía; [want]: quiere llamar (si no, colgar). */
    data class Button(val n: Int, val want: Boolean) : BoardNote
    /** Por dónde va una imagen. */
    data class Image(val id: Int, val status: Int, val next: Int) : BoardNote
    /** Las imágenes que le faltan: bit m, la del `Mood` m. */
    data class Missing(val mask: Int) : BoardNote
    data class Volume(val v: Int) : BoardNote
    data class PttReady(val token: Int) : BoardNote

    companion object {
        const val GO = 0; const val DONE = 1; const val BAD_CRC = 2; const val REFUSED = 3; const val UNKNOWN = 4
        fun decode(b: ByteArray): BoardNote? {
            fun u8(i: Int) = b[i].toInt() and 255
            return when (if (b.isEmpty()) 0 else u8(0)) {
                0x96 -> if (b.size == 2 && u8(1) != 0) PttReady(u8(1)) else null
                0x90 -> if (b.size >= 3) Button(u8(1), u8(2) != 0) else null
                0x91 -> if (b.size >= 7) Image(u8(1), u8(2), EchoProtocol.get(b, 3).toInt()) else null
                0x92 -> if (b.size >= 2) Missing(u8(1)) else null
                0x93 -> if (b.size >= 2) Volume(u8(1)) else null
                else -> null
            }
        }
    }
}

/** Una trama: cabecera de 13 bytes y el audio (o relleno) detrás. */
class EchoFrame(val kind: Int, val seq: Long, val tApp: Long, val tEsp: Long, val payload: ByteArray) {
    fun encode(): ByteArray {
        val b = ByteArray(EchoProtocol.HEADER + payload.size)
        b[0] = kind.toByte(); EchoProtocol.put(b, 1, seq); EchoProtocol.put(b, 5, tApp); EchoProtocol.put(b, 9, tEsp)
        payload.copyInto(b, EchoProtocol.HEADER)
        return b
    }

    companion object {
        fun decode(b: ByteArray): EchoFrame? {
            if (b.size < EchoProtocol.HEADER) return null
            return EchoFrame(b[0].toInt() and 255, EchoProtocol.get(b, 1), EchoProtocol.get(b, 5), EchoProtocol.get(b, 9), b.copyOfRange(EchoProtocol.HEADER, b.size))
        }
    }
}

/** Lo que cuenta la propia placa (informe de la orden STATS). */
data class EspStats(val rxFrames: Long, val rxBytes: Long, val seqLost: Long, val txFrames: Long, val txFail: Long, val qDrops: Long, val mtu: Int, val intervalUnits: Int) {
    /** Intervalo de conexión en ms (la unidad del protocolo es 1,25 ms). */
    val intervalMs get() = intervalUnits * 1.25

    companion object {
        const val SIZE = 29
        fun decode(b: ByteArray): EspStats? {
            if (b.size < SIZE || (b[0].toInt() and 255) != EchoProtocol.STATS_REPLY) return null
            fun u32(at: Int): Long { var v = 0L; for (i in 0..3) v = v or ((b[at + i].toLong() and 255) shl (8 * i)); return v }
            fun u16(at: Int) = (b[at].toInt() and 255) or ((b[at + 1].toInt() and 255) shl 8)
            return EspStats(u32(1), u32(5), u32(9), u32(13), u32(17), u32(21), u16(25), u16(27))
        }
    }
}
