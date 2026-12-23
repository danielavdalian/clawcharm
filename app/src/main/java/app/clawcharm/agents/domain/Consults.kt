package app.clawcharm.agents.domain

import app.clawcharm.shared.language.tr

/** A qué otros agentes puede pedir ayuda uno, y las normas que se le dejan escritas para que sepa hacerlo. */
class Consults(private val book: AgentBook) {
    fun name(who: String): String = when (who) {
        ALL -> tr("A cualquiera")
        NOBODY -> tr("A nadie")
        else -> list(who).joinToString(", ") { book.find(it)?.label ?: it }
    }
    /** Sin esto, un modelo sencillo no sabe esperar la respuesta del otro. */
    fun rules(who: String): String {
        if (who == NOBODY) return ""
        val l = if (who == ALL) emptyList() else list(who)
        return buildString {
            append(OPEN).append("\n## Consulting other agents\n\nThe person may ask you, in a chat or in a phone call, to check something with another agent or to hand a job to one (\"ask X\", \"check it with X\").\n\n")
            append(if (l.isEmpty()) "- You may contact any agent here. Use `agents_list` to see their ids.\n" else "- You may contact only these agents: ${l.joinToString(", ") { "`$it` (${name(it)})" }}.\n")
            append("- To get an answer, use `sessions_send` with its `agentId` and `timeoutSeconds` of at least 120. Without `timeoutSeconds` the answer never reaches you.\n")
            append("- It cannot see this conversation: put everything it needs in `message`.\n")
            append("- For a long job, use `sessions_spawn` with its `agentId` and tell the person you will report back.\n")
            append("- Before you ask, say so in one short sentence. Then give the answer in your own words and say who it comes from. If there is no answer, say that. Never make one up.\n")
            append("- Answer yourself whatever you can. Ask another agent when the person wants it or when the job is clearly theirs.\n").append(CLOSE).append('\n')
        }
    }
    /** Cambia esas normas dentro de un texto y deja lo demás como estaba. */
    fun merge(old: String, who: String): String {
        val i = old.indexOf(OPEN); val j = old.indexOf(CLOSE)
        val rest = if (i >= 0 && j > i) old.substring(0, i) + old.substring(j + CLOSE.length) else old
        return listOf(rest.trim(), rules(who).trim()).filter { it.isNotEmpty() }.joinToString("\n\n") + "\n"
    }
    fun writtenIn(text: String) = OPEN in text
    /** Un agente ha cambiado de nombre: también en esas normas, y solo en ellas. */
    fun renamed(text: String, id: String, old: String, new: String): String {
        val i = text.indexOf(OPEN); val j = text.indexOf(CLOSE)
        return if (i < 0 || j < i) text else text.substring(0, i) + text.substring(i, j).replace("`$id` ($old)", "`$id` ($new)") + text.substring(j)
    }

    companion object {
        const val ALL = "*"; const val NOBODY = "-"
        /** Los identificadores van separados por comas. */
        fun list(who: String) = if (who == NOBODY) emptyList() else who.split(',')
        private const val OPEN = "<!-- clawcharm:agents -->"; private const val CLOSE = "<!-- /clawcharm:agents -->"
    }
}
