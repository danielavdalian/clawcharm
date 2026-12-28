package app.clawcharm.shared.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackTest {
    @Test fun `prometer algo es un encargo y ofrecerse no`() {
        val es = PACKS.getValue("es"); val en = PACKS.getValue("en")
        for (s in listOf("Vale, se lo digo ahora.", "Claro, lo miro.", "Voy a buscarlo.")) assertTrue(s, es.promises(s))
        for (s in listOf("Si quieres, lo miro.", "¿Se lo digo?", "Muy bien, ¿y tú?")) assertFalse(s, es.promises(s))
        assertTrue(en.promises("Sure, I'll send it.")); assertFalse(en.promises("I can explain it if you like, I'll keep it short."))
    }
    @Test fun `hay los mismos seis idiomas en todas partes`() = assertEquals(Language.CODES.toSet(), PACKS.keys)
    @Test fun `todos los idiomas tienen los mismos saludos`() { for ((c, p) in PACKS) { assertEquals(c, 4, p.greet.size); assertEquals(c, 3, p.heard.size); assertEquals(c, 1, p.greet.count { "{agente}" in it }) } }
    @Test fun `todos saben pedir que lo repitas, cada uno en lo suyo`() { assertEquals(6, PACKS.values.map { it.again }.distinct().size); assertTrue(PACKS.values.all { it.again.endsWith("?") }) }
    private fun phone(vararg tags: String, talk: String = "", scripts: Set<String> = setOf("Latn")) = Language.use("", talk, tags.map(java.util.Locale::forLanguageTag), scripts) { emptyMap() }
    @Test fun `solo se rechaza el alfabeto que no usa nadie en este móvil`() { try {
        phone("es-ES"); assertTrue(Language.sure); assertTrue(Language.writes("Mañana a las 8, ¿vale?")); assertTrue(Language.writes("12:30")); assertTrue(Language.writes("")); assertFalse(Language.writes("Привет")); assertFalse(Language.writes("Γεια σου")); assertTrue(Language.writes("Llama a Иван"))
        // Con el móvil también en ruso, puede estar hablando ruso; si ha elegido español para las llamadas, no.
        phone("es-ES", "ru-RU", scripts = setOf("Latn", "Cyrl")); assertTrue(Language.sure); assertTrue(Language.writes("Привет")); phone("es-ES", "ru-RU", talk = "es", scripts = setOf("Latn", "Cyrl")); assertFalse(Language.writes("Привет"))
        // Su idioma no está en la app: no se sabe cuál habla, y se le entiende igual.
        phone("ja-JP", scripts = setOf("Jpan")); assertFalse(Language.sure); assertEquals("en", Language.talk); assertTrue(Language.writes("こんにちは、元気ですか")); assertTrue(Language.writes("東京")); assertTrue(Language.writes("Hello")); assertFalse(Language.writes("Привет"))
        phone("ru-RU", "en-US", scripts = setOf("Cyrl", "Latn")); assertFalse(Language.sure); assertTrue(Language.writes("Привет"))
    } finally { Language.use("es", "", emptyList()) { emptyMap() } } }
}
