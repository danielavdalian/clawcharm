package app.clawcharm.esp.adapters

import android.content.Context
import app.clawcharm.esp.domain.hex
import app.clawcharm.esp.domain.unhex
import java.security.SecureRandom

/**
 * Tu placa: su dirección y la clave con la que demuestra que es ella (`BoardHello`). Se crea al vincularla. Están en los datos
 * privados de la app, que no entran en copias de seguridad.
 */
class BoardKeys(c: Context) {
    private val p = c.applicationContext.getSharedPreferences("esp", Context.MODE_PRIVATE)
    val peer: String? get() = p.getString(MINE, null)
    fun key(address: String): ByteArray? = if (address == peer) p.getString(KEY, null)?.unhex()?.takeIf { it.size == 32 } else null
    /** Puede que la placa aún no tenga la clave: se cortó justo al vincularla. */
    val fresh get() = p.getBoolean(FRESH, false)

    fun make(address: String) { p.edit().putString(MINE, address).putString(KEY, random(32).hex()).putBoolean(FRESH, true).apply() }
    fun settled() { if (fresh) p.edit().remove(FRESH).apply() }
    fun forget() { p.edit().remove(MINE).remove(KEY).remove(FRESH).apply() }

    companion object {
        private const val MINE = "mine"; private const val KEY = "key"; private const val FRESH = "fresh"
        fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
    }
}
