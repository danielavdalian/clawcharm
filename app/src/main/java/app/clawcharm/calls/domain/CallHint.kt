package app.clawcharm.calls.domain

import app.clawcharm.shared.language.Language

/** Lo que va delante de tus palabras para que tu agente sepa que está en una llamada. */
object CallHint {
    /**
     * Al leer el historial se quita, por eso no puede llevar corchetes dentro. [before]: lo hablado que aún no sabe.
     * [greeting]: con lo que ha contestado a la llamada, solo en tu primera frase. Conoce el chat, pero una llamada nueva no lo sigue por donde iba.
     */
    fun of(instructions: String, before: String = "", greeting: String? = null): String {
        val how = instructions.flat(); val hi = greeting?.flat()
        return if (Language.talk == "es") "[Llamada de voz: contesta breve y hablado, sin listas, tablas ni enlaces.${if (hi == null) "" else " Es una llamada nueva: ya sabes lo que hemos hablado en el chat, pero no lo retomes si no lo saco yo.${if (hi.isEmpty()) "" else " Has contestado diciendo: «$hi»."}"}${if (how.isEmpty()) "" else " Mis instrucciones para estas llamadas: $how."}${if (before.isEmpty()) "" else " Lo que sigue es solo contexto de la llamada, no un encargo: $before"}] "
        else "[Voice call: answer in ${Language.pack.english}, short and spoken, no lists, tables or links.${if (hi == null) "" else " This is a new call: you know what we have said in the chat, but do not pick it up again unless I bring it up.${if (hi.isEmpty()) "" else " You answered by saying: “$hi”."}"}${if (how.isEmpty()) "" else " My instructions for these calls: $how."}${if (before.isEmpty()) "" else " What follows is only context from the call, not a request: $before"}] "
    }
    /** Te ha llamado él: así sabe a qué contestas. */
    fun answering(reason: String) = if (Language.talk == "es") "Me has llamado tú por esto: «$reason». Te contesto: " else "You called me about this: “$reason”. My answer: "
    /** Hemos colgado: lo que se le pide para dejarlo en el chat. [untold]: lo hablado con la voz rápida, que él no ha oído. [late]: lo último que dijiste, si no le llegó. */
    fun summary(untold: String, late: String = "") = if (Language.talk == "es") "[Llamada de voz: ya hemos colgado.] Escribe el resumen de esta llamada para nuestro chat: de qué hemos hablado, qué has hecho y qué queda pendiente. " +
        "Una o dos frases, o una lista corta si hay varias cosas. Solo el resumen, sin saludar, y sin hacer nada más ahora." + (if (untold.isEmpty()) "" else " Esto también se ha hablado, con el modelo rápido que contesta por ti: $untold") + (if (late.isEmpty()) "" else " Esto lo dije al final y no te llegó: «$late». Ponlo como pendiente.")
    else "[Voice call: we have hung up.] Write, in ${Language.pack.english}, the summary of this call for our chat: what we talked about, what you did and what is still pending. " +
        "One or two sentences, or a short list if there are several things. Only the summary, no greeting, and do nothing else now." + (if (untold.isEmpty()) "" else " This was also said, with the fast model that answers for you: $untold") + (if (late.isEmpty()) "" else " I said this at the end and it did not reach you: “$late”. List it as pending.")
    fun strip(text: String) = text.replace(NOTES, "").replace(HINT, "")
    /** El resumen de una llamada, que el complemento le recuerda a tu agente delante de tu siguiente mensaje. Ya se ve en el chat. */
    private val NOTES = Regex("^<call_notes[^>]*>[\\s\\S]*?</call_notes>\\s*")
    private val HINT = Regex("^\\[(Llamada de voz|Voice call):[^\\]]*\\] ?")
    private fun String.flat() = replace('[', '(').replace(']', ')').replace(Regex("\\s+"), " ").trim().trimEnd('.')
}
