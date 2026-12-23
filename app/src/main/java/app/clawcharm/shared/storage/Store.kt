package app.clawcharm.shared.storage

/** Donde se guardan los ajustes: pares de nombre y valor. */
interface Store {
    val all: Map<String, Any?>
    operator fun contains(key: String): Boolean = key in all
    /** Varios cambios a la vez; un valor nulo borra esa clave. */
    fun put(vararg values: Pair<String, Any?>)
    /** Vacío si no está. */
    fun text(key: String): String = all[key] as? String ?: ""
    fun yes(key: String, usual: Boolean = false): Boolean = all[key] as? Boolean ?: usual
    fun number(key: String, usual: Int): Int = all[key] as? Int ?: usual
    @Suppress("UNCHECKED_CAST")
    fun set(key: String): Set<String> = (all[key] as? Set<String>).orEmpty().toSet()
}
