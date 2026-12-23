package app.clawcharm.lock

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/** Identidad de un dispositivo ante OpenClaw. */
class Ident(private val seed: ByteArray) {
    private val priv = Ed25519PrivateKeyParameters(seed, 0)
    private val raw = priv.generatePublicKey().encoded
    val id = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
    val pub: String = url64(raw)
    fun sign(s: String): String {
        val b = s.toByteArray(); val e = Ed25519Signer(); e.init(true, priv); e.update(b, 0, b.size); return url64(e.generateSignature())
    }
    fun export() = seed.copyOf()
    companion object {
        fun new() = Ident(ByteArray(32).also { SecureRandom().nextBytes(it) })
        private fun url64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
