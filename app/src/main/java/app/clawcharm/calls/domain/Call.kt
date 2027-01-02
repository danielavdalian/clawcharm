package app.clawcharm.calls.domain

import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.language.tr

/** Una llamada en curso: lo que se ve en la pantalla. */
class Call(val reason: String?, private val startedAt: Long, val allowPhoneEars: Boolean = true) {
    var phase = Mood.IDLE
        set(v) { if (field != v) { field = v; moved() } }
    /** Ha cambiado lo que hace. */
    var moved: () -> Unit = {}
    /** Está dando tono: aún no te ha contestado. */
    @Volatile var ringing = false
    var muted = false
    var ready = false
    /** El móvil no puede oírte: que no diga que escucha. */
    var deaf = false
    var caption = tr("Conectando con tu agente.")
    /** Algo que conviene saber sin cortar la llamada, por ejemplo que escucha el propio móvil. */
    var note = ""
    /** Quién puso la nota, para que la quite solo quien la puso. */
    var noteBy = ""
    val label get() = when {
        ringing -> tr("Llamando")
        !ready -> tr("Conectando")
        muted && phase == Mood.IDLE -> tr("Silenciada")
        deaf && phase == Mood.IDLE -> tr("No te oigo")
        phase == Mood.IDLE -> tr("Escuchando")
        phase == Mood.THINK -> tr("Pensando")
        phase == Mood.WORK -> tr("Trabajando")
        else -> tr("Hablando")
    }
    fun clock(now: Long): String {
        val s = (now - startedAt) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }
}
