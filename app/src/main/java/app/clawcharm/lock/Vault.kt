package app.clawcharm.lock

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/**
 * Las llaves, cifradas con el almacén seguro del móvil. La de propietario usa una clave que Android
 * solo deja usar justo después de poner la huella o el PIN, así que sin eso no se puede ni leer.
 */
object Vault {
    private const val OPEN = "clawcharm.normal"; private const val LOCKED = "clawcharm.huella"; private const val FREE = "clawcharm.libre"
    private const val BOARD = "clawcharm.placa"
    const val AUTH_SECONDS = 30
    private fun p(c: Context) = c.getSharedPreferences("vault", 0)

    private fun key(alias: String): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val s = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
        if (alias == LOCKED) {
            s.setUserAuthenticationRequired(true)
            if (Build.VERSION.SDK_INT >= 30) s.setUserAuthenticationParameters(AUTH_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") s.setUserAuthenticationValidityDurationSeconds(AUTH_SECONDS)
        }
        // La copia que no pide huella solo se puede leer con el móvil desbloqueado.
        if (alias == FREE) s.setUnlockedDeviceRequired(true)
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(s.build()) }.generateKey()
    }
    private fun put(c: Context, name: String, alias: String, data: ByteArray, binding: ByteArray? = null) {
        val x = Cipher.getInstance("AES/GCM/NoPadding"); x.init(Cipher.ENCRYPT_MODE, key(alias))
        binding?.let(x::updateAAD)
        val saved = p(c).edit().putString(name, Base64.encodeToString(x.iv + x.doFinal(data), Base64.NO_WRAP)).commit()
        if (alias == BOARD) check(saved)
    }
    private fun get(c: Context, name: String, alias: String, binding: ByteArray? = null): ByteArray? {
        val b = Base64.decode(p(c).getString(name, null) ?: return null, Base64.NO_WRAP)
        val x = Cipher.getInstance("AES/GCM/NoPadding"); x.init(Cipher.DECRYPT_MODE, key(alias), GCMParameterSpec(128, b, 0, 12))
        binding?.let(x::updateAAD)
        return x.doFinal(b, 12, b.size - 12)
    }

    fun saveOwner(c: Context, i: Ident) = put(c, "owner", LOCKED, i.export())
    /** Lanza una excepción si no se acaba de poner la huella o si se quitó el bloqueo del móvil. */
    fun owner(c: Context): Ident? = get(c, "owner", LOCKED)?.let(::Ident)
    /** Copia sin huella: solo existe si la has quitado de alguna situación. */
    fun saveFree(c: Context, i: Ident) = put(c, "free", FREE, i.export())
    fun free(c: Context): Ident? = runCatching { get(c, "free", FREE)?.let(::Ident) }.getOrNull()
    fun dropFree(c: Context) { p(c).edit().remove("free").commit(); runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(FREE) } } }
    /** Solo para el botón A de la placa que autorizaste. No forma parte de [Lock.ident]. */
    internal fun saveBoard(c: Context, i: Ident, binding: ByteArray) = put(c, "board", BOARD, i.export(), binding)
    internal fun hasBoard(c: Context) = p(c).contains("board")
    internal fun board(c: Context, binding: ByteArray): Ident? = runCatching { get(c, "board", BOARD, binding)?.let(::Ident) }.getOrNull()
    internal fun dropBoard(c: Context): Boolean {
        val removed = p(c).edit().remove("board").commit()
        val keyRemoved = runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(BOARD) } }.isSuccess
        return removed || keyRemoved
    }

    fun saveLimited(c: Context, i: Ident) = put(c, "limited", OPEN, i.export())
    fun limited(c: Context): Ident? = runCatching { get(c, "limited", OPEN)?.let(::Ident) }.getOrNull()

    fun token(c: Context, slot: String): JSONObject? = runCatching { get(c, "t.$slot", OPEN)?.let { JSONObject(String(it)) } }.getOrNull()
    fun saveToken(c: Context, slot: String, token: String) = put(c, "t.$slot", OPEN, JSONObject().put("token", token).toString().toByteArray())

    fun clear(c: Context) {
        dropBoard(c)
        p(c).edit().clear().commit()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(OPEN); deleteEntry(LOCKED); deleteEntry(FREE) } }
    }
}
