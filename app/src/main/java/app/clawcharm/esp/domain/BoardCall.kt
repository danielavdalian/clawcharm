package app.clawcharm.esp.domain

/** Cómo va la llamada, para la pantalla de la placa. El orden es el de `CallState` en esp/src/frame.h. */
enum class BoardCall {
    NONE, CALLING, ON,
    /** Falta poner la huella en el móvil. */
    PHONE,
    FAILED, MOBILE;

    companion object {
        /** [ringing]: aún no ha contestado o se está conectando. [asking]: el móvil espera la huella. */
        fun of(on: Boolean, ringing: Boolean, asking: Boolean, failed: Boolean) = when {
            on && ringing -> CALLING
            on -> ON
            asking -> PHONE
            failed -> FAILED
            else -> NONE
        }
    }
}

/**
 * El botón A de la placa. La placa dice qué quiere según lo que enseña su pantalla y repite la pulsación hasta que se la confirman:
 * las repetidas no cuentan, y una que llega tarde no cuelga lo que no debía ni llama dos veces.
 */
class BoardButton {
    enum class Act { CALL, HANG, CANCEL, NOTHING }
    /** La última pulsación recibida, para confirmarla. */
    var seen = 0; private set

    /** Enlace nuevo: la placa puede haberse reiniciado. */
    fun fresh() { seen = 0 }
    fun pressed(n: Int, want: Boolean, on: Boolean, asking: Boolean): Act {
        if (n == seen) return Act.NOTHING
        seen = n
        return when {
            want -> if (on || asking) Act.NOTHING else Act.CALL
            on -> Act.HANG
            asking -> Act.CANCEL
            else -> Act.NOTHING
        }
    }
}
