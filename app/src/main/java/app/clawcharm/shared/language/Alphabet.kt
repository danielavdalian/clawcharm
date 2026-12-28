package app.clawcharm.shared.language

import java.lang.Character.UnicodeScript

/** Con qué letras se escribe cada idioma. Sirve para notar que quien transcribe ha creído oír otro. */
object Alphabet {
    private val ANY = setOf(UnicodeScript.COMMON, UnicodeScript.INHERITED, UnicodeScript.UNKNOWN)
    private fun letters(s: String) = s.codePoints().toArray().filter(Character::isLetter).map(UnicodeScript::of)
    fun of(sample: String): Set<UnicodeScript> = letters(sample).toSet() - ANY
    /** Por su código de cuatro letras: «Latn», «Cyrl». Alguno junta varios alfabetos. */
    fun named(code: String): Set<UnicodeScript> = (MIXED[code] ?: listOf(code)).mapNotNull { runCatching { UnicodeScript.forName(it) }.getOrNull() }.toSet()
    /** Un nombre suelto en otras letras no cuenta: tienen que ser la mayoría. */
    fun fits(s: String, known: Set<UnicodeScript>): Boolean { val l = letters(s); return l.count { it !in known && it !in ANY } * 2 <= l.size }
    private val MIXED = mapOf("Hans" to listOf("Hani"), "Hant" to listOf("Hani"), "Jpan" to listOf("Hani", "Hira", "Kana"), "Kore" to listOf("Hang", "Hani"))
}
