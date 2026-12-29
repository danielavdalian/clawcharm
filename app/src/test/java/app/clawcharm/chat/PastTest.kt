package app.clawcharm.chat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cómo se junta lo último con lo que se va leyendo hacia atrás. */
class PastTest {
    private fun row(id: String, at: Int = 0) = JSONObject().put("role", if (id == "R") "system" else "user").put("content", id).put("timestamp", at).put("__openclaw", JSONObject().put("id", id).apply { if (id.startsWith("R")) put("kind", "reset") })
    private fun rows(vararg id: String) = id.map { row(it) }
    private val Past.ids get() = rows.joinToString("") { Past.name(it).ifEmpty { "?" } }
    private fun past(vararg id: String, older: String = "", most: Int = 40) = Past().apply { tail(rows(*id), older, most) }

    @Test fun `lo de antes se pone encima y lo repetido no sale dos veces`() {
        val p = past("d", "e", "R", "f"); assertEquals("d", p.first); assertFalse(p.whole); assertFalse(p.clean)
        // Lo que OpenClaw conserva al empezar una nueva es también el final de la anterior.
        assertEquals(2, p.above(rows("b", "c", "d", "e"), "x")); assertEquals("bcdeRf", p.ids); assertEquals("x", p.cursor)
        assertEquals(1, p.above(rows("a"), "")); assertEquals("abcdeRf", p.ids); assertEquals("", p.cursor); assertFalse(p.whole); p.end = true; assertTrue(p.whole)
    }
    @Test fun `lo que no enseñaba queda en su sitio, y sin nombre no entra`() {
        val p = past("d", "f"); assertEquals(3, p.above(rows("c", "d", "e", "f", "g") + JSONObject().put("role", "user"), "")); assertEquals("cdefg", p.ids)
        // Un mensaje puede salir en dos partes con el mismo nombre.
        val q = past("d"); assertEquals(2, q.above(rows("c", "c", "d"), "")); assertEquals("ccd", q.ids)
    }
    @Test fun `al llegar algo nuevo, lo leído se queda`() {
        val p = past("d", "e", "f"); p.above(rows("a", "b", "c"), "x"); p.tail(rows("e", "f", "g"), "y", 3); assertEquals("abcdefg", p.ids); assertEquals("x", p.cursor)
        // OpenClaw empieza una nueva con el chat abierto: lo que estabas leyendo no desaparece.
        p.tail(rows("f", "g", "R", "h"), "", 40); assertEquals("abcdefgRh", p.ids); assertTrue(p.deep)
        // De cero, a mano: se empieza en limpio.
        p.tail(rows("R2"), "", 40); assertEquals("R2", p.ids); assertTrue(p.clean); assertFalse(p.deep); assertEquals("", p.first)
        p.above(rows("a", "b"), ""); assertEquals("abR2", p.ids); assertFalse(p.clean); p.tail(rows("R2", "c"), "", 40); assertEquals("abR2c", p.ids)
    }
    @Test fun `si ya se sabe que no hay más, no se vuelve a preguntar con cada mensaje`() {
        val p = past("a", "b"); p.end = true; p.tail(rows("a", "b", "c"), "", 40); assertTrue(p.end); p.tail(rows("x"), "", 40); assertFalse(p.end)
    }
    @Test fun `se sabe que empieza una conversación antes de leer la anterior`() {
        // Abierta por el final: OpenClaw la da sin marca al principio.
        val p = past("e", "R2", "f"); p.above(rows("d", "e", "R2"), "x", true); assertFalse(p.starts); p.above(rows("c"), ""); assertTrue(p.starts); assertTrue(History.read(p.rows, p.starts).messages.first().begins)
        p.tail(rows("e", "R2", "f", "g"), "", 40); assertTrue(p.starts)
        p.above(rows("a", "b", "R1"), "", true); assertEquals("abR1cdeR2fg", p.ids); assertTrue(p.starts); p.trim(3); assertFalse(p.starts)
        // Si conserva algo de la de antes, lo primero no es el principio.
        val q = past("d"); q.above(rows("a", "R1", "b", "c", "R2"), "", true); assertFalse(q.starts)
    }
    @Test fun `está todo si cabe en lo pedido`() { assertTrue(past("a", "b").whole); assertFalse(past("a", "b", most = 2).whole); assertFalse(past("a", "b", older = "x").whole) }
    @Test fun `con el chat cerrado se queda con lo último, y sabe que falta el resto`() {
        val p = past("d", "e", "f"); p.above(rows("a", "b", "c"), ""); p.end = true; p.trim(6); assertEquals("abcdef", p.ids); p.trim(3); assertEquals("def", p.ids); assertFalse(p.end); assertFalse(p.whole)
        val q = past("a", "b", "b", "R", "c"); q.trim(3); assertEquals("c", q.ids)
    }
    @Test fun `se sabe dónde empieza cada conversación, aunque sea con un audio`() {
        fun said(s: String, at: Int) = JSONObject().put("role", "user").put("content", s).put("timestamp", at)
        assertEquals(listOf(false, true, false), History.read(listOf(said("a", 1), row("R", 2), said("b", 3), said("c", 4))).messages.map { it.begins })
        val voice = History.read(listOf(said("a", 1), row("R", 2), JSONObject().put("role", "user").put("content", "").put("timestamp", 3).put("__openclaw", JSONObject().put("media", JSONArray().put(JSONObject().put("url", "media://inbound/n.ogg").put("contentType", "audio/ogg")))), said("[Audio]\nTranscript: hola", 4), said("b", 5)))
        assertEquals(listOf(false, true, false), voice.messages.map { it.begins })
    }
}
