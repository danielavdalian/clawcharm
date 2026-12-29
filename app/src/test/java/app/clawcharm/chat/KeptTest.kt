package app.clawcharm.chat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** La conversación de OpenClaw y lo que guarda el canal, juntos en un solo chat. Las filas son como las que devuelve OpenClaw. */
class KeptTest {
    private fun words(s: String) = JSONObject().put("type", "text").put("text", s)
    private fun agent(text: String, at: Long, run: String = "") = JSONObject().put("role", "assistant").put("content", JSONArray().put(words(text))).put("provider", "loro").put("model", "loro").put("timestamp", at).put("__openclaw", JSONObject().put("runId", run))
    private fun mirror(text: String, at: Long, vararg more: JSONObject) = JSONObject().put("role", "assistant").put("content", JSONArray(listOf(words(text)) + more)).put("provider", "openclaw").put("model", "delivery-mirror").put("timestamp", at)
    private fun you(text: String, at: Long, id: String) = JSONObject().put("role", "user").put("content", text).put("timestamp", at).put("__openclaw", JSONObject().put("idempotencyKey", "channel-user:v1:abc").put("transport", JSONObject().put("messageId", id)))
    private fun kept(id: String, at: Long, text: String) = JSONObject().put("id", id).put("sessionKey", "k").put("at", at).put("text", text)
    private fun JSONObject.buttons(vararg l: String) = put("blocks", JSONArray().put(JSONObject().put("type", "text").put("text", "**Luces**")).put(JSONObject().put("type", "buttons").put("buttons", JSONArray(l.mapIndexed { i, s -> JSONObject().put("n", i).put("label", s).put("style", "secondary") }))))
    private fun fresh(at: Long) = JSONObject().put("role", "system").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "Reset"))).put("timestamp", at).put("__openclaw", JSONObject().put("kind", "reset"))
    @Test fun `si OpenClaw empieza una conversación nueva, se quedan las fotos de los mensajes que conserva y se van las anteriores`() {
        val old = kept("m1", 1_000_000, "").file("f1", "image"); val last = kept("m2", 5_000_000, "").file("f2", "image")
        val l = merge(listOf(you("Mándame la foto", 4_990_000, "a"), agent("Ahí va", 5_001_000, "a"), fresh(20_000_000), you("Hola", 20_000_100, "b"), agent("Dime", 20_001_000, "b")), listOf(old, last))
        assertEquals(listOf("f2"), l.flatMap { it.kept }.flatMap { it.files }.map { it.id }); assertEquals(5, l.size)
        assertTrue(merge(listOf(fresh(20_000_000)), listOf(old, last)).isEmpty())
        // También si la anterior es de unos segundos antes; pero no lo que empieza la nueva, ni lo que sí conserva su mensaje.
        val near = kept("m3", 4_980_000, "Aquí va").put("runId", "z").file("f3", "image"); val same = kept("m4", 4_989_000, "Aquí va").put("runId", "y").file("f4", "image")
        assertEquals(listOf("f4"), merge(listOf(agent("Aquí va", 4_990_000, "y"), fresh(20_000_000)), listOf(near, same)).flatMap { it.kept }.flatMap { it.files }.map { it.id })
        assertEquals(listOf("/new", "Lista"), merge(listOf(fresh(20_000_000)), listOf(old, kept("m5", 19_999_000, "Lista").put("said", "/new"))).map { it.text })
        assertEquals(2, merge(listOf(you("Hola", 20_000_100, "b")), listOf(old, last)).count { it.kept.isNotEmpty() })
    }
    @Test fun `de una foto se sabe cuál es la original, y si ya lo es`() {
        val f = JSONObject().put("id", "f1").put("name", "a.jpg").put("kind", "image").put("mimeType", "image/jpeg").put("size", 90).put("original", JSONObject().put("id", "f2").put("name", "a.png").put("kind", "image").put("mimeType", "image/png").put("size", 900))
        val l = Kept.read(JSONObject().put("id", "m").put("sessionKey", "k").put("at", 5).put("files", JSONArray().put(f).put(JSONObject().put("id", "f3").put("kind", "image").put("whole", true))))!!.files
        assertEquals("f2", l[0].original!!.id); assertEquals("a.png", l[0].original!!.name); assertEquals(900L, l[0].original!!.size); assertEquals(false, l[0].whole); assertEquals(null, l[1].original); assertTrue(l[1].whole)
    }
    private fun JSONObject.file(id: String, kind: String) = put("files", JSONArray().put(JSONObject().put("id", id).put("name", "$id.x").put("kind", kind).put("mimeType", "$kind/x").put("size", 9)))
    private fun merge(rows: List<JSONObject>, kept: List<JSONObject>, whole: Boolean = true) = History.read(JSONArray(rows)).let { Kept.merge(it.messages, Kept.all(JSONArray(kept)), whole, it.from) }

    @Test fun `los botones vuelven a su mensaje, con lo que contestaste`() {
        val l = merge(listOf(you("Hola", 1000, "a"), mirror("Una pregunta", 5030), you("callback_data: luz:si", 9000, "press:m1"), agent("Hecho", 9500, "press:m1")), listOf(kept("m1", 5000, "Una pregunta").buttons("Sí", "No").put("answer", JSONObject().put("n", 0).put("label", "Sí"))))
        // Lo pulsado se ve en los botones: el valor que recibe tu agente no se enseña.
        assertEquals(listOf("Hola", "Una pregunta", "Hecho"), l.map { it.text }); val k = l[1].kept.single(); assertEquals("Sí", k.answer!!.label); assertEquals(listOf("Sí", "No"), k.blocks[1].buttons.map { it.label })
    }
    @Test fun `los botones sin texto y las órdenes van por su hora, porque OpenClaw no los apunta`() {
        val l = merge(listOf(you("Uno", 1000, "a"), mirror("Aviso", 2000), agent("Dos", 9000, "b")), listOf(kept("m1", 2500, "").buttons("Sí"), kept("m2", 5000, "Todo bien").put("runId", "c").put("said", "/status")))
        assertEquals(listOf("Uno", "Aviso", "", "/status", "Todo bien", "Dos"), l.map { it.text }); assertTrue(l[1].kept.isEmpty()); assertEquals("m1", l[2].kept.single().id); assertTrue(l[3].mine)
    }
    @Test fun `un audio y un archivo acompañan a su mensaje, sin la nota de OpenClaw`() {
        val note = words("Attachment sent to the channel. Preview unavailable in chat history.")
        val l = merge(listOf(mirror("Escucha", 1000, note), mirror("El informe", 5000, note)), listOf(kept("m1", 990, "Escucha").file("f1", "audio"), kept("m2", 4990, "El informe").file("f2", "file")))
        assertEquals(listOf("Escucha", "El informe"), l.map { it.text }); assertEquals("f1", l[0].sounds.single().file); assertTrue(l[1].sounds.isEmpty()); assertEquals("f2", l[1].kept.single().files.single().id)
        // Aunque el canal ya no lo guarde, no se enseña la nota.
        assertEquals("Escucha", merge(listOf(mirror("Escucha", 1000, note)), emptyList()).single().text)
    }
    @Test fun `la voz de una respuesta va con ella, y la ruta del archivo no se enseña`() {
        val l = merge(listOf(agent("Voy", 900, "r1"), agent("Aquí va\nMEDIA:C:/x/foto.png", 1000, "r1")), listOf(kept("m1", 1100, "Aquí va").put("runId", "r1").file("f1", "image")))
        assertEquals(listOf("Voy", "Aquí va"), l.map { it.text }); assertEquals("f1", l[1].kept.single().files.single().id)
    }
    @Test fun `dos preguntas iguales no se confunden`() {
        val l = merge(listOf(mirror("¿Sigo?", 1000), mirror("¿Sigo?", 30_000)), listOf(kept("m2", 29_990, "¿Sigo?").buttons("B"), kept("m1", 990, "¿Sigo?").buttons("A")))
        assertEquals(listOf("m1", "m2"), l.map { it.kept.single().id })
    }
    @Test fun `un botón que se repite, o que ya no se guarda, deja escrito lo que pulsaste`() {
        val l = merge(listOf(mirror("Mando", 1000), you("callback_data: vol:mas", 2000, "press:m1:0:k1"), you("callback_data: vol:mas", 3000, "press:m1:0:k2"), you("callback_data: viejo", 4000, "press:m9")), listOf(kept("m1", 1000, "Mando").buttons("Subir")))
        assertEquals(listOf("Mando", "Subir", "Subir", "viejo"), l.map { it.text }); assertTrue(l.drop(1).all { it.mine })
    }
    @Test fun `lo que queda fuera de lo que se ha pedido no se cuela arriba`() {
        val rows = listOf(you("Uno", 1_000_000, "a")); val old = listOf(kept("m1", 1000, "Vieja").buttons("Sí"))
        assertEquals(1, merge(rows, old, whole = false).size); assertEquals(2, merge(rows, old).size)
        // Tras empezar de cero tampoco vuelve lo anterior.
        assertEquals(listOf("/new", "Lista"), merge(emptyList(), old + kept("m2", 5000, "Lista").put("said", "/new")).map { it.text })
    }
    @Test fun `si has subido a leer lo de antes de empezar de cero, sus botones están ahí`() {
        val rows = listOf(you("Uno", 1_000_000, "a"), you("Dos", 9_000_000, "b")); val all = listOf(kept("m1", 1_100_000, "Vieja").buttons("Sí"), kept("m2", 5_000_000, "Lista").put("said", "/new"))
        assertEquals(listOf("Uno", "Vieja", "/new", "Lista", "Dos"), merge(rows, all).map { it.text })
    }
    @Test fun `lo que no se entiende se salta`() {
        assertNull(Kept.read(JSONObject().put("text", "x"))); assertTrue(Kept.all(null).isEmpty()); assertTrue(Kept.read(kept("a", 1, "Hola"))!!.plain)
    }
}
