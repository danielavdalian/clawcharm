package app.clawcharm.esp.domain

import java.security.MessageDigest

/** La cuenta con la que la placa demuestra que es la tuya. Igual en esp/src/ota_core.h (`proof`). */
object BoardProof {
    fun of(key: ByteArray, nonce: ByteArray): ByteArray = hmac(key, "clawcharm-placa".toByteArray() + nonce)
    private fun hmac(key: ByteArray, m: ByteArray): ByteArray {
        val k = key.copyOf(64)
        fun pad(x: Int) = ByteArray(64) { (k[it].toInt() xor x).toByte() }
        fun sha(vararg p: ByteArray) = MessageDigest.getInstance("SHA-256").run { p.forEach(::update); digest() }
        return sha(pad(0x5c), sha(pad(0x36), m))
    }
}

/**
 * El saludo al abrir el enlace: antes de darlo por bueno, la placa tiene que demostrar que tiene la clave que le dimos al vincularla.
 * Hace falta porque Android no cuenta a la app si el enlace va cifrado: una placa falsa con la misma dirección podría no pedirlo.
 * [fresh]: recién vinculada, puede que aún no tenga la clave y hay que dársela. [nonce]: 16 bytes nuevos cada vez.
 */
class BoardHello(private val key: ByteArray, private val fresh: Boolean, private val nonce: () -> ByteArray, private val send: (ByteArray) -> Unit) {
    enum class Result { WAIT, OK, IMPOSTOR }
    private var asked = ByteArray(0)
    private var gave = false

    fun start() { asked = nonce(); send(byteArrayOf(0x16) + asked) }

    fun heard(b: ByteArray): Result {
        when (if (b.isEmpty()) 0 else b[0].toInt() and 255) {
            0x94 -> {
                if (b.size == 1 && fresh && !gave) { gave = true; send(byteArrayOf(0x17) + key); return Result.WAIT }
                return if (b.size == 33 && asked.isNotEmpty() && MessageDigest.isEqual(b.copyOfRange(1, 33), BoardProof.of(key, asked))) Result.OK else Result.IMPOSTOR
            }
            0x95 -> { if (!gave || b.size < 2 || b[1].toInt() != 1) return Result.IMPOSTOR; start() }
        }
        return Result.WAIT
    }
}
