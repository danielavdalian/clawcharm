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
}
