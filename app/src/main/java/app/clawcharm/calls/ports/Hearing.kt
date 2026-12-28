package app.clawcharm.calls.ports

/** Quien transcribe la llamada en directo desde tu OpenClaw. Lo que oye llega aparte, a quien lleva la llamada. */
interface Ears {
    /** El servicio que toca usar, o null si tiene que escuchar el propio móvil. */
    fun service(): String?
    /** Ese servicio pone punto al final de las frases: si falta, la frase va por la mitad. */
    fun punctuates(): Boolean
    /** Ese servicio espera a propósito un idioma que no es el de la llamada. */
    fun apart(): Boolean
    /** [language]: null para que lo adivine. */
    fun open(service: String, language: String?, done: (Opening) -> Unit)
    fun send(id: String, ulaw: ByteArray)
    fun close(id: String)
}
sealed interface Opening {
    class Ready(val id: String) : Opening
    /** Pide un formato de audio que la app no sabe dar. */
    object WrongFormat : Opening
    /** [cut]: se ha ido la conexión, no es culpa suya. */
    class Refused(val why: String, val cut: Boolean) : Opening
}

/** El reconocimiento de voz del propio móvil, para cuando tu OpenClaw no puede escuchar. */
interface PhoneEars {
    /** Este móvil tiene con qué reconocer la voz. */
    val able: Boolean
    /** Acepta el audio de la llamada en continuo; si no, solo escucha por turnos y con su propio micrófono. */
    val piped: Boolean
    /** Mira qué reconocedores hay y se prepara con el mejor. */
    fun choose(host: Host)
    /** Empieza a escuchar, si no lo estaba haciendo ya. */
    fun listen()
    fun stop()
    /** Has callado: que dé ya la frase entera. */
    fun flush()
    fun send(frame: ShortArray)
    fun clear()

    interface Host {
        val everHeard: Boolean
        /** Se nota tu voz ahora mismo. */
        val voiceNow: Boolean
        /** Nadie habla y el micro no está silenciado: se puede escuchar por turnos. */
        val free: Boolean
        fun hear(text: String, final: Boolean)
        /** Lo que quedaba a medias ya no va a llegar. */
        fun segmentLost()
        fun again(ms: Long)
        fun deaf(why: String)
        fun deafNoMore()
        fun engineChanged()
    }
}
