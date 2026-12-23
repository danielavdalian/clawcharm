package app.clawcharm.shared

/** Avisa a las pantallas de que algo ha cambiado. Cada una mira lo que le interesa. */
object Changes {
    private val listeners = LinkedHashSet<() -> Unit>()
    /** Lo que hay que hacer siempre, esté abierta la pantalla que esté. */
    var always: () -> Unit = {}
    fun listen(l: () -> Unit) { listeners += l; l() }
    fun unlisten(l: () -> Unit) { listeners -= l }
    fun tell() { listeners.toList().forEach { it() }; always() }
}
