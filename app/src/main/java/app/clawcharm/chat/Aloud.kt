package app.clawcharm.chat

/**
 * Lo que tu agente escribe para que se oiga. Con «[[tts:…]]» le dice a OpenClaw qué leer en voz alta y cómo; OpenClaw lo quita de lo que guarda, pero mientras contesta llega tal cual.
 * Se leen como las lee él: lo que va entre «[[tts:text]]» y «[[/tts:text]]» solo se oye, de lo demás se quitan las marcas, y dentro de un trozo de código no son marcas.
 * [shown]: lo que se lee. [spoken]: lo que solo se oye.
 */
class Aloud private constructor(val shown: String, val spoken: String, private val first: Boolean) {
    /** Lo que se dice en una llamada, donde no hay nada que leer. Manda lo primero que haya escrito: así, lo que ya se está diciendo no cambia al llegar lo demás. */
    val voice get() = if (first) spoken else shown

    companion object {
        /** Un trozo de código, o una marca: si es de cierre y qué lleva dentro. */
        private val PIECE = Regex("```[\\s\\S]*?(?:```|$)|`[^`\\n]+`|\\[\\[\\s*(/?)\\s*tts\\s*(?::([^\\]]*))?]]", RegexOption.IGNORE_CASE)
        private val CLOSE = Regex("\\[\\[\\s*/\\s*tts\\s*:\\s*text\\s*]]", RegexOption.IGNORE_CASE)
        /** Una marca a medio llegar. */
        private val PART = Regex("\\[(\\[\\s*(/\\s*)?(t(t(s(\\s*(:[^\\]]*)?]?)?)?)?)?)?$", RegexOption.IGNORE_CASE)

        /** [live]: el texto aún está llegando, y puede acabar en mitad de una marca o de lo que solo se oye. */
        fun of(text: String, live: Boolean = false): Aloud {
            val t = if (live) text.replace(PART, "") else text
            if ("[[" !in t) return Aloud(t, "", false)
            val shown = StringBuilder(); val spoken = StringBuilder(); var first = false; var at = 0
            while (true) {
                val m = PIECE.find(t, at) ?: break; shown.append(t, at, m.range.first); at = m.range.last + 1
                if (!m.value.startsWith("[[")) { shown.append(m.value); continue }
                val body = m.groupValues[2].trim(); if (m.groupValues[1].isNotEmpty()) continue
                if (!body.equals("text", true)) { if ('=' !in body) shown.append(body); continue }
                // Sin cerrar, OpenClaw no lo da por algo que solo se oye.
                val end = CLOSE.find(t, at); if (end == null && !live) continue
                if (spoken.isEmpty() && shown.isBlank()) first = true
                spoken.append(t, at, end?.range?.first ?: t.length).append(' '); at = end?.let { it.range.last + 1 } ?: t.length
            }
            return Aloud(shown.append(t, at, t.length).toString(), spoken.toString().trim(), first)
        }
    }
}
