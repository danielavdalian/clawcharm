package app.clawcharm.lock

import app.clawcharm.shared.language.tr

/** En qué momentos puedes querer, o no, que se pida la huella. */
enum class Sit(val key: String, private val name0: String) {
    CHAT("chat", "Abrir el chat"), CALL("call", "Llamar"), ANSWER("answer", "Contestar una llamada"),
    NOTE("note", "Enviar un audio desde la mascota"), SET("set", "Cambiar ajustes y hacer encargos desde la app");
    val label get() = tr(name0)
}
