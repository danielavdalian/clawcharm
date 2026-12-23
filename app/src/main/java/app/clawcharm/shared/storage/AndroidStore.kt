package app.clawcharm.shared.storage

import android.content.Context
import android.content.SharedPreferences

class AndroidStore(c: Context, name: String) : Store {
    private val p: SharedPreferences = c.getSharedPreferences(name, 0)
    override val all: Map<String, Any?> get() = p.all
    override fun contains(key: String) = p.contains(key)
    override fun text(key: String) = p.getString(key, "").orEmpty()
    override fun yes(key: String, usual: Boolean) = p.getBoolean(key, usual)
    override fun number(key: String, usual: Int) = p.getInt(key, usual)
    override fun put(vararg values: Pair<String, Any?>) {
        val e = p.edit()
        for ((k, v) in values) when (v) {
            null -> e.remove(k)
            is String -> e.putString(k, v)
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
            is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
            else -> error("No sé guardar $k")
        }
        e.apply()
    }
}
