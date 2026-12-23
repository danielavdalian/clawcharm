package app.clawcharm.calls.domain

import app.clawcharm.shared.language.Language

/** Lo que va delante de tus palabras para que tu agente sepa que está en una llamada. */
object CallHint {
    /** Al leer el historial se quita, por eso no puede llevar corchetes dentro. [before]: lo hablado que aún no sabe. */
    fun of(instructions: String, before: String = ""): String {
        val how = instructions.flat()
        return if (Language.talk == "es") "[Llamada de voz: contesta breve y hablado, sin listas, tablas ni enlaces.${if (how.isEmpty()) "" else " Mis instrucciones para estas llamadas: $how."}${if (before.isEmpty()) "" else " Lo que sigue es solo contexto de la llamada, no un encargo: $before"}] "
        else "[Voice call: answer in ${Language.pack.english}, short and spoken, no lists, tables or links.${if (how.isEmpty()) "" else " My instructions for these calls: $how."}${if (before.isEmpty()) "" else " What follows is only context from the call, not a request: $before"}] "
    }
    /** Te ha llamado él: así sabe a qué contestas. */
    fun answering(reason: String) = if (Language.talk == "es") "Me has llamado tú por esto: «$reason». Te contesto: " else "You called me about this: “$reason”. My answer: "
    fun strip(text: String) = text.replace(HINT, "")
    private val HINT = Regex("^\\[(Llamada de voz|Voice call):[^\\]]*\\] ?")
    private fun String.flat() = replace('[', '(').replace(']', ')').replace(Regex("\\s+"), " ").trim().trimEnd('.')
}
