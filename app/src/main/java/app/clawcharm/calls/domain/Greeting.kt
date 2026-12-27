package app.clawcharm.calls.domain

import app.clawcharm.shared.language.Language

/** El saludo con el que contesta a tus llamadas. Los de la app se guardan por su número, para que cambien con el idioma. */
object Greeting {
    const val NONE = "-"
    /** Los que se pueden elegir. */
    val all get() = Language.pack.greet.indices.map { if (it == 0) "" else "#$it" }
    /** Uno tuyo. */
    fun isOwn(saved: String) = saved != NONE && saved !in all
    fun of(saved: String): String { val i = all.indexOf(saved); return if (saved == NONE) "" else if (i >= 0) Language.pack.greet[i] else saved }
}
