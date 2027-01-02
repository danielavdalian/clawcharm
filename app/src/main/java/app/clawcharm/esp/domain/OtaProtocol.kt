package app.clawcharm.esp.domain

import java.security.MessageDigest

/** Actualización del firmware de la placa. Lo mismo está en esp/src/ota_core.h y en docs/esp-voz.md §8: si cambia uno, cambian los tres. */
object OtaProtocol {
    const val DATA = 0x31
    /** Cabecera de un trozo: tipo y posición. */
    const val DATA_HEADER = 5
    const val SHA = 32
    /** Los primeros bytes de la huella del firmware: lo distinguen de otro. */
    const val ID = 8

    const val GO = 0; const val CHECKED = 1; const val BAD_SHA = 2; const val BAD_SIZE = 3; const val LOW_BATTERY = 4; const val IN_CALL = 5
    const val NOT_OURS = 6; const val FLASH_ERROR = 7; const val UNKNOWN = 8; const val ON_TRIAL = 9; const val RESTARTING = 10

    fun start(size: Int, sha: ByteArray): ByteArray { val b = ByteArray(5 + SHA); b[0] = 0x30; EchoProtocol.put(b, 1, size.toLong()); sha.copyInto(b, 5); return b }
    fun data(bytes: ByteArray, at: Int, n: Int): ByteArray { val b = ByteArray(DATA_HEADER + n); b[0] = DATA.toByte(); EchoProtocol.put(b, 1, at.toLong()); bytes.copyInto(b, DATA_HEADER, at, at + n); return b }
    fun apply() = byteArrayOf(0x32)
    fun cancel() = byteArrayOf(0x33)
    fun ask() = byteArrayOf(0x34)
    fun confirm(id: ByteArray) = byteArrayOf(0x35) + id
    fun goBack() = byteArrayOf(0x36)
}

/** Lo que cuenta la placa por el canal del firmware. */
sealed interface OtaNote {
    data class Ack(val status: Int, val next: Int) : OtaNote
    /**
     * [trial]: el firmware de ahora está a prueba y, si no se confirma en [left] segundos, vuelve al anterior. [battery]: null, no se sabe.
     * [id]: cuál lleva, en hexadecimal. [slot]: lo que cabe.
     */
    data class Info(val trial: Boolean, val left: Int, val battery: Int?, val usb: Boolean, val id: String, val slot: Int, val version: String) : OtaNote

    companion object {
        fun decode(b: ByteArray): OtaNote? {
            fun u8(i: Int) = b[i].toInt() and 255
            return when (if (b.isEmpty()) 0 else u8(0)) {
                0xB0 -> if (b.size >= 6) Ack(u8(1), EchoProtocol.get(b, 2).toInt()) else null
                0xB1 -> if (b.size >= 18) Info(u8(1) != 0, u8(2) or (u8(3) shl 8), u8(4).takeIf { it <= 100 }, u8(5) != 0, b.copyOfRange(6, 14).hex(), EchoProtocol.get(b, 14).toInt(), String(b, 18, b.size - 18, Charsets.US_ASCII)) else null
                else -> null
            }
        }
    }
}

fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
fun String.unhex(): ByteArray? = if (length % 2 != 0 || any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) null else ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() }

/** Una imagen de firmware (.bin de aplicación, no el «factory») ya mirada: es de esta placa y se sabe cuál es. */
class Firmware private constructor(val bytes: ByteArray, val version: String, val id: String, val sha: ByteArray) {
    val shaHex get() = sha.hex()

    companion object {
        /** El mismo que en esp/src/app_desc.c. */
        const val PROJECT = "clawcharm-sticks3"
        private const val DESC = 32
        /** Null si no es un firmware de esta placa. */
        fun of(b: ByteArray): Firmware? {
            if (b.size < 64 * 1024 || b[0] != 0xE9.toByte() || b[12].toInt() != 9 || b[13].toInt() != 0) return null
            if (EchoProtocol.get(b, DESC) != 0xABCD5432L || text(b, DESC + 48) != PROJECT) return null
            return Firmware(b, text(b, DESC + 16), b.copyOfRange(DESC + 144, DESC + 144 + OtaProtocol.ID).hex(), sha256(b))
        }
        private fun text(b: ByteArray, at: Int) = String(b, at, 32, Charsets.US_ASCII).substringBefore('\u0000')
        fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    }
}

/**
 * Un enlace para bajar el firmware: `http://equipo:puerto/…/firmware.bin#sha256=<64 cifras>`. El http de casa va sin cifrar, así que la suma
 * es obligatoria y viaja en el propio enlace (detrás de `#` no se manda al servidor): si alguien cambia el archivo por el camino, se nota.
 */
class FirmwareLink private constructor(val base: java.net.URI, val path: String, val sha: String) {
    companion object {
        fun of(s: String): FirmwareLink? {
            val u = runCatching { java.net.URI(s.trim()) }.getOrNull() ?: return null
            if (u.scheme?.lowercase() != "http" || u.host.isNullOrEmpty() || u.rawUserInfo != null) return null
            val sha = u.rawFragment?.lowercase()?.removePrefix("sha256=") ?: return null
            if (sha.length != 64 || sha.unhex() == null || u.rawPath.isNullOrEmpty()) return null
            return FirmwareLink(java.net.URI("http://${u.rawAuthority}"), u.rawPath + (u.rawQuery?.let { "?$it" } ?: ""), sha)
        }
    }
}
