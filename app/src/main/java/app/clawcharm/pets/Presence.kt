package app.clawcharm.pets

import app.clawcharm.agentBook
import app.clawcharm.calls
import app.clawcharm.conversation
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw

/** Lo que enseña la mascota: su cara y la frase que la acompaña. */
object Presence {
    val mood: Mood get() = when {
        calls.on -> calls.now!!.phase
        !OpenClaw.paired -> Mood.OFF
        !OpenClaw.wanted -> conversation.mood
        !OpenClaw.limited.on && !OpenClaw.owner.on -> Mood.OFF
        else -> conversation.mood
    }
    /** Frase corta para la pantalla y el widget. */
    val status: String get() = when {
        !OpenClaw.paired -> tr("Falta conectarla")
        mood == Mood.OFF -> OpenClaw.limited.reason.ifEmpty { tr("Conectando con tu equipo") }
        mood == Mood.ERR && conversation.error.isNotEmpty() -> conversation.error
        else -> mood.detail
    }
    /** Lo que se lee bajo su nombre: en reposo, con quién está conectada. */
    val headline: String get() = if (!OpenClaw.paired || mood == Mood.OFF || mood == Mood.ERR) status
        else if (mood == Mood.IDLE && agentBook.all.isNotEmpty()) tr("Conectada con %s", agentBook.label) else mood.label
}
