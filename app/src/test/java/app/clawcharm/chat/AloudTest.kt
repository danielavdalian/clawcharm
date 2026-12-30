package app.clawcharm.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Las marcas de voz se leen como las lee OpenClaw. Lo esperado está sacado de lo que él guarda con cada una. */
class AloudTest {
    private fun shown(t: String, live: Boolean = false) = Aloud.of(t, live).shown.trim()

    @Test fun `lo que solo se oye no se lee`() {
        val a = Aloud.of("[[tts:text]]¡Hola, Ana! ¿Qué necesitas?[[/tts:text]]"); assertEquals("", a.shown.trim()); assertEquals("¡Hola, Ana! ¿Qué necesitas?", a.spoken); assertEquals(a.spoken, a.voice)
        val b = Aloud.of("Aquí va.\n\n[[TTS : text]](ríe) Lo leo.[[/ tts:text ]]"); assertEquals("Aquí va.", b.shown.trim()); assertEquals("(ríe) Lo leo.", b.spoken)
    }
    @Test fun `de lo demás solo se quitan las marcas`() {
        assertEquals("Esto se ve y se oye.", shown("[[tts]]Esto se ve y se oye.[[/tts]]")); assertEquals("Con velocidad.", shown("[[tts:speed=1.1 voice=nova]] Con velocidad.")); assertEquals("Hola", shown("[[tts:Hola]]"))
        assertEquals("Sin cerrar", shown("[[tts:text]]Sin cerrar"))
    }
    @Test fun `lo que no es una marca se queda como está`() {
        for (t in listOf("Una lista [[1, 2], [3]]", "Mira [[Página]] y [esto](https://x.es)", "Se escribe `[[tts:text]]hola[[/tts:text]]` así.", "```\n[[tts:speed=1]]\n```", "a[0]")) { assertEquals(t, Aloud.of(t).shown); assertEquals("", Aloud.of(t).spoken) }
    }
    @Test fun `mientras llega, letra a letra, nunca asoma una marca`() {
        for (t in listOf("[[tts:text]]Hola, Ana[[/tts:text]]", "Aquí va.\n[[tts:speed=1.1]]\n[[tts:text]]Y esto se oye[[/tts:text]] Fin", "[[tts]]Se ve[[/tts]]"))
            for (n in 1..t.length) { val s = shown(t.take(n), true); assertFalse("$n: $s", '[' in s || ']' in s || "tts" in s || "oye" in s || "Ana" in s) }
    }
    @Test fun `lo que se dice en una llamada solo crece`() {
        for ((t, all) in listOf("[[tts:text]]Hola, Ana[[/tts:text]] Escrito" to "Hola, Ana", "Escrito. [[tts:text]]Hablado[[/tts:text]]" to "Escrito.", "Hola [[tts:speed=2]]a todos" to "Hola a todos")) {
            var was = ""; for (n in 1..t.length) { val v = Aloud.of(t.take(n), true).voice.trim(); assertEquals(was, v.take(was.length)); was = v }
            assertEquals(all, was); assertEquals(all, Aloud.of(t).voice.trim())
        }
    }
}
