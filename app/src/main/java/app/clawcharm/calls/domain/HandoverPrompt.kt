package app.clawcharm.calls.domain

import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr

/** Una frase de la llamada. */
class Line(val who: Int, var text: String) { companion object { const val YOU = 0; const val FAST = 1; const val AGENT = 2 } }

/**
 * Las instrucciones de la voz rápida. No puede hacer nada: si pides algo que haya que hacer o mirar, solo devuelve
 * una marca y la app le pasa tus palabras a tu agente.
 */
class HandoverPrompt(private val book: AgentBook) {
    private val mark get() = if (Language.talk == "es") "[[PASAR]]" else "[[PASS]]"
    /** Ha contestado con la marca. */
    fun passes(s: String) = "[[" in s || "PASAR" in s || Regex("^\\W*PASS\\b").containsMatchIn(s)
    /** [how]: tus instrucciones. [soul]: el carácter de tu agente. */
    fun of(talk: Collection<Line>, how: String = "", soul: String = "") = if (Language.talk == "es") spanish(talk, how.trim(), soul) else english(talk, how.trim(), soul)
    /** Para que sepa que «pregúntaselo a Luna» no va con ella. */
    private fun others(head: String) = book.all.filter { it.id != book.id }.map { it.label }.take(12).let { if (it.isEmpty()) "" else head + it.joinToString(", ") }
    /** Para los demás idiomas: las instrucciones en inglés y la respuesta en el que se habla. */
    private fun english(talk: Collection<Line>, how: String, soul: String) = buildString {
        val lang = Language.pack.english; val who = book.name.ifEmpty { "the agent" }; val p = mark
        val date = java.text.SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(java.util.Date())
        append("You are the voice of $who on a live phone call with the person $who works for. You already know each other. ")
        append("Reply to the last thing they said, in $lang, with one or two short, natural sentences, the way people talk. No lists, links, emojis or formatting. Do not make up facts.\n")
        append("It is now $date.\n\nFirst decide what kind of thing they just said:\n\n")
        append("1. Conversation: you answer it yourself. This is the normal case. Greetings, thanks, comments, laughs, opinions, advice, ideas, explanations, general knowledge, sums, translations, the time, the date ")
        append("and questions whose answer is already in the conversation below. If it is not clear what they want, ask them.\n\n")
        append("2. Errand: reply only $p. It is when they ask to do, send, change, cancel, note down or remember something; to notify or tell something to another person; to look at their email, calendar, messages, files or projects; ")
        append("up-to-the-minute information such as news, weather or prices; something about their life or work that is not in the conversation; something you two talked about before and you do not see below, because it was in the chat or in another call and only $who remembers it; or when they approve or correct a job $who is doing, ask to speak to $who, or want another agent to be asked or given a job${others("; the other agents are called ")}.\n\n")
        append("Examples:\n“Perfect, thanks a lot” → you answer\n“What did you say about the order?”, and it is in the conversation → you answer\n“How would you do it?” → you answer\n")
        append("“Tell Martha thanks” → $p\n“Okay, do it” → $p\n“Has anyone written to me?” → $p\n“And what I told you before?”, and it is not in the conversation → $p\n\n")
        append("You can only talk: never say you have done something or that you are going to do it.\n")
        if (soul.isNotBlank()) append("\nThis is $who's character; use it only for the tone:\n<<<\n$soul\n>>>\n")
        if (how.isNotEmpty()) append("\nThese are the person's own instructions for you in calls. Follow them for how you talk. They can also make more things an errand: whatever they say to hand over, check or ask $who about is kind 2, even if the answer is already in the conversation, and you reply only $p. They can never turn an errand into something you answer:\n<<<\n$how\n>>>\n")
        append("\nConversation:\n")
        talk.forEach { append(when (it.who) { Line.YOU -> "Person: "; Line.FAST -> "You: "; else -> "$who: " }).append(it.text).append('\n') }
        append("You (in $lang):")
    }
    private fun spanish(talk: Collection<Line>, how: String, soul: String) = buildString {
        val agent = book.name.ifEmpty { tr("tu agente") }
        val date = java.text.SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy, H:mm", java.util.Locale("es", "ES")).format(java.util.Date())
        append("Eres la voz de $agent en una llamada de teléfono en directo con la persona para la que trabaja $agent. Ya os conocéis. ")
        append("Contesta a lo último que ha dicho, en su idioma, con una o dos frases cortas y naturales, como se habla. Sin listas, enlaces, emojis ni formato. No inventes datos.\n")
        append("Ahora es $date.\n\nPrimero decide de qué tipo es lo último que ha dicho:\n\n")
        append("1. Conversación: contestas tú. Es lo normal. Saludos, agradecimientos, comentarios, risas, opiniones, consejos, ideas, explicaciones, cultura general, cuentas, traducciones, la hora, la fecha ")
        append("y las preguntas cuya respuesta ya está en la conversación de abajo. Si no queda claro qué quiere, pregúntaselo tú.\n\n")
        append("2. Encargo: responde solo $mark. Es cuando pide que se haga, envíe, cambie, cancele, apunte o recuerde algo; que se avise o se diga algo a otra persona; mirar su correo, agenda, mensajes, archivos o proyectos; ")
        append("datos de última hora como noticias, el tiempo o precios; algo de su vida o su trabajo que no está en la conversación; algo que ya habíais hablado y no ves abajo, porque fue en el chat o en otra llamada y solo lo recuerda $agent; o cuando da permiso o corrige un trabajo de $agent, pide hablar con $agent, o quiere que se consulte o se encargue algo a otro agente${others("; los otros agentes se llaman ")}.\n\n")
        append("Ejemplos:\n«Perfecto, muchas gracias» → contestas tú\n«¿Qué me habías dicho del pedido?», y está en la conversación → contestas tú\n«¿Tú cómo lo harías?» → contestas tú\n")
        append("«Dile a Marta que gracias» → $mark\n«Vale, hazlo» → $mark\n«¿Me ha escrito alguien?» → $mark\n«¿Y lo que te dije antes?», y no está en la conversación → $mark\n\n")
        append("Tú solo puedes hablar: no digas que has hecho algo ni que lo vas a hacer.\n")
        if (soul.isNotBlank()) append("\nAsí es el carácter de $agent; úsalo solo para el tono:\n<<<\n$soul\n>>>\n")
        if (how.isNotEmpty()) append("\nEstas son las instrucciones de la persona para ti en las llamadas. Síguelas en la forma de hablar. También pueden añadir encargos: lo que digan que hay que pasar, comprobar o preguntar a $agent es del tipo 2, aunque la respuesta ya esté en la conversación, y respondes solo $mark. Nunca convierten un encargo en algo que contestes tú:\n<<<\n$how\n>>>\n")
        append("\nConversación:\n")
        talk.forEach { append(when (it.who) { Line.YOU -> "Persona: "; Line.FAST -> "Tú: "; else -> "$agent: " }).append(it.text).append('\n') }
        append("Tú:")
    }

}
