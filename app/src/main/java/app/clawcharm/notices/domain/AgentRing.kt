package app.clawcharm.notices.domain

import app.clawcharm.shared.time.Timer

/**
 * Una llamada de tu agente que espera saber qué haces con ella. Se lo cuenta una sola vez, pase lo que pase.
 * [awake]: que el móvil no se duerma antes de contárselo.
 */
class AgentRing(private val timer: Timer, private val awake: (ms: Long) -> Unit) {
    private class Asked(val call: String, val tell: (String) -> Unit)
    private var asked: Asked? = null
    val open get() = asked != null
    private var turn = 0
    /** La llamada que acabas de contestar, hasta que se abre su rama. */
    private var picked = ""

    /** Suena. [call]: el nombre de la llamada, con el que tu agente recupera lo que apuntó para ella. */
    fun began(call: String, tell: (String) -> Unit) { over(NO_ANSWER); asked = Asked(call, tell); limit(RINGS) }
    /** Has tocado «Contestar»: falta la huella, y puede que el permiso del micrófono. */
    fun picking() { if (open) limit(LOCK) }
    private fun limit(ms: Long) { val n = ++turn; awake(ms); timer.after(ms) { if (n == turn) over(NO_ANSWER) } }

    fun answered() { picked = asked?.call.orEmpty(); over(ANSWERED) }
    fun over(how: String) { val o = asked ?: return; asked = null; turn++; o.tell(how) }
    /** Tu agente ya no espera: has parado su respuesta, o has contestado en otro móvil. True si es la que está sonando. */
    fun dropped(call: String): Boolean { if (asked?.call != call) return false; asked = null; turn++; return true }
    /** Solo la primera vez: la siguiente llamada ya es otra. */
    fun taken() = picked.also { picked = "" }

    companion object {
        const val ANSWERED = "answered"; const val DECLINED = "declined"; const val NO_ANSWER = "no-answer"; const val FAILED = "not-started"; const val IN_CALL = "already-in-call"
        /** Un poco más de lo que dura el tono, y lo que se puede tardar con la huella. */
        private const val RINGS = 45_000L; private const val LOCK = 40_000L
    }
}
