package app.clawcharm.shared.time

/** El reloj y los recados para luego. Las reglas de la app solo conocen esto; en el móvil lo pone Android y en las pruebas, un reloj de mentira. */
interface Timer {
    /** Milisegundos desde un momento cualquiera: solo sirve para medir. */
    val now: Long
    fun post(r: Runnable) = after(0, r)
    fun after(ms: Long, r: Runnable)
    fun cancel(r: Runnable)
}
