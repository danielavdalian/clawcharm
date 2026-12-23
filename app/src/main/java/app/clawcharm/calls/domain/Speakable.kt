package app.clawcharm.calls.domain

import app.clawcharm.shared.language.Language

/** Convierte lo que se lee en lo que se dice. */
object Speakable {
    /** Hasta dónde se puede leer ya: frases completas, sin partir un bloque de código a medias. */
    fun cut(t: String, from: Int, done: Boolean, first: Int): Int {
        val rest = t.substring(from)
        if (Regex("```").findAll(rest).count() % 2 == 1 && !done) { val i = rest.indexOf("```"); return if (i > 0 && rest.substring(0, i).isNotBlank()) from + i else from }
        val min = if (first > 0) first else 30; var last = 0
        // Una frase larguísima tardaría en sonar: se parte por una coma.
        val stop = Regex("[.!?…:]+[\"»)*_]*(?=\\s)|\\n+").find(rest)?.range?.last ?: rest.length
        if (stop > 260) Regex("[,;](?=\\s)").findAll(rest.take(260)).lastOrNull { it.range.last >= 60 }?.let { return from + it.range.last + 1 }
        // Para empezar a hablar cuanto antes, el primer trozo puede acabar en una coma.
        if (first > 0) Regex("[.!?…:]+[\"»)*_]*(?=\\s)|[,;](?=\\s)|\\n+").findAll(rest).firstOrNull { it.range.last + 1 >= (if (it.value[0] in ",;") maxOf(30, min) else min) }?.let { return from + it.range.last + 1 }
        for (m in Regex("[.!?…:]+[\"»)*_]*(?=\\s)|\\n+").findAll(rest)) {
            if (m.range.last + 1 >= 600 && last > 0) break
            last = m.range.last + 1; if (last >= min) break
        }
        if (last >= min || last > 0 && done && last < rest.length) return from + last
        if (rest.length > 600) return from + rest.lastIndexOf(' ', 600).let { if (it <= 0) 600 else it }
        return if (done) t.length else from
    }
    fun clean(s: String) = s
        .replace(Regex("```[\\s\\S]*?(```|$)"), " ${Language.pack.written} ")
        .replace(Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)"), "$1").replace(Regex("https?://\\S+"), Language.pack.link)
        .replace(Regex("(?m)^\\s{0,3}(#{1,6}|[-*+>]|\\d+[.)])\\s+"), "").replace(Regex("[*_`~|]+"), "")
        .replace(Regex("\\p{So}|\\p{Cs}|\\uFE0F"), "").replace(Regex("\\s+"), " ").trim()
}
