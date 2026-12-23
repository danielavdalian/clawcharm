package app.clawcharm.calls.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsTest {
    private fun heard(said: String, spoken: String, sure: Boolean = false, voiced: Boolean = true) =
        Words.withoutEcho(Words.split(said), listOf(spoken), sure, voiced).joinToString(" ")

    @Test fun `una palabra de parar la calla, con o sin adornos`() {
        for (s in listOf("Para.", "¡Para, para!", "Vale, para ya", "Espera un momento", "Cállate")) assertTrue(s, Words.isStop(s))
        for (s in listOf("Para mañana tengo una reunión", "Vale", "Sí.", "Espera que te cuente lo de ayer")) assertFalse(s, Words.isStop(s))
    }
    @Test fun `su propia voz colada por el micrófono no cuenta`() {
        assertEquals("", heard("mañana tienes una reunión a las diez", "Mañana tienes una reunión a las diez con Ana."))
        assertEquals("", heard("reunión", "Mañana tienes una reunión."))
    }
    @Test fun `una orden de callarse solo es eco si lo estaba diciendo justo entonces`() {
        fun stop(said: String, near: String, final: Boolean = true, sure: Boolean = false) = Words.withoutEcho(Words.split(said), listOf("Un regalo para Ana, un paraguas."), sure, true, listOf(near), final).joinToString(" ")
        assertEquals("para", stop("para", "un paraguas")); assertEquals("", stop("para", "un paraguas", final = false)); assertEquals("", stop("para", "regalo para Ana"))
        assertEquals("para", stop("para", "un regalo")); assertEquals("para para", stop("para para", "regalo para Ana")); assertEquals("para", stop("para", "regalo para Ana", sure = true))
    }
    @Test fun `de su voz y la tuya juntas se queda la tuya`() =
        assertEquals("cámbiala a las once", heard("mañana tienes una reunión a las diez cámbiala a las once", "Mañana tienes una reunión a las diez."))
    @Test fun `lo que dices tú pasa entero`() =
        assertEquals("qué tiempo hace en Barcelona", heard("qué tiempo hace en Barcelona", "Mañana tienes una reunión a las diez."))
    @Test fun `sabe si una frase es otra que sigue`() {
        assertTrue(Words.starts(Words.split("Estás en línea ahora"), Words.split("estas en")))
        assertFalse(Words.starts(Words.split("Estás en"), Words.split("estás en")))
    }
}

class SaidTest {
    private fun next(text: String, said: String, done: Boolean = true) = Said.end(text, Said.join("", said), done)?.let { text.substring(it).trim(' ', '.', '\n') }

    @Test fun `si la respuesta llega dos veces no se repite`() = assertEquals("", next("Ya está enviado el correo.", "Ya está enviado el correo."))
    @Test fun `sigue por donde iba aunque cambie lo de delante`() =
        assertEquals("Queda enviado", next("Primero he mirado la agenda.\n\nVoy a mandarle el correo a Ana. Queda enviado.", "Voy a mandarle el correo a Ana."))
    @Test fun `una respuesta nueva se dice entera`() = assertEquals("Son las tres y cuarto de la tarde", next("Son las tres y cuarto de la tarde.", "Hola, ¿qué tal?"))
    @Test fun `con poco texto espera a saber más`() = assertEquals(null, next("Ya est", "Ya está enviado el correo.", done = false))
}

class SpeakableTest {
    @Test fun `quita lo que no se lee en voz alta`() {
        assertEquals("Mira esto: un enlace", Speakable.clean("**Mira** esto: https://ejemplo.com/a?b=1"))
        assertEquals("Leche Pan", Speakable.clean("- Leche\n- Pan"))
        assertEquals("Hola", Speakable.clean("# Hola 😀"))
        assertEquals("Te lo dejo escrito en el chat.", Speakable.clean("```\nls -la\n```"))
    }
    @Test fun `espera a tener una frase completa`() {
        val t = "Mañana tienes una reunión a las diez con Ana y otra"
        assertEquals(0, Speakable.cut(t, 0, false, 0)); assertEquals(t.length, Speakable.cut(t, 0, true, 0))
        val two = "Mañana tienes una reunión a las diez. Después nada"
        assertEquals("Mañana tienes una reunión a las diez.", two.substring(0, Speakable.cut(two, 0, false, 0)))
    }
    @Test fun `no parte un bloque de código a medias`() = assertEquals("Prueba esto: ".length, Speakable.cut("Prueba esto: ```ls", 0, false, 12))
}

class SoundFormatTest {
    @Test fun `reconoce el formato de cada servicio`() {
        val raw = ByteArray(8)
        assertEquals(24000, SoundFormat.read(raw, "pcm_24000").second); assertEquals(24000, SoundFormat.read(raw, "pcm").second)
        assertEquals(16000, SoundFormat.read(raw, "raw-16khz-16bit-mono-pcm").second); assertEquals(0, SoundFormat.read(raw, "mp3_44100_128").second)
        assertEquals(0, SoundFormat.read("RIFF1234".toByteArray(), "pcm").second)
        SoundFormat.read(raw, "ulaw_8000").let { assertEquals(8000, it.second); assertEquals(16, it.first.size) }
    }
}
