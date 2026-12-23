package app.clawcharm.calls.domain

/**
 * Decide si has terminado de hablar: cuando callas y el texto ya no cambia. Si hay ruido de fondo, manda el texto.
 * Los tiempos van en milisegundos.
 */
class TurnEnd(
    /** Desde tu última voz. */
    val quiet: Long,
    /** Desde que cambió el texto. */
    val still: Long,
    /** Escucha el propio móvil. */
    val phone: Boolean,
    /** La frase sigue abierta: puede cambiar. */
    val open: Boolean,
    /** Va por la mitad: acaba sin punto o en puntos suspensivos. */
    val halfway: Boolean,
    /** No se ha notado tu voz en este turno, solo ha llegado texto. */
    val onlyText: Boolean,
    /** Ignorando el ruido. */
    val strict: Boolean,
    /** Lo que suele tardar el texto en llegar tras tu voz. */
    val lag: Long,
    /** Se está preparando una voz y la transcripción llega con retraso. */
    val slowed: Boolean,
) {
    /** El móvil suele dar la última palabra solo al cerrar la frase: ha habido voz después del último texto, así que falta por llegar. */
    private val owed get() = phone && !open && still > quiet + 300 && quiet in 600..1500

    val done: Boolean get() = when {
        owed || halfway && quiet < 1700 && still < 3000 -> false
        // Con la frase abierta no se envía, para no mandar una orden a medias.
        phone && open -> still >= 3000
        onlyText -> still >= if (open) 1300 else 700
        !open -> quiet >= 600 && still >= 60 || still >= if (quiet < 300 && !strict) 2200 else 1500
        else -> quiet >= (lag + 200).coerceIn(700, 2200) && still >= 300 && !slowed || still >= 2500
    }
}
