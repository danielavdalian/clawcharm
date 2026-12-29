package app.clawcharm.chat

import org.json.JSONObject

/**
 * Lo que se ha leído de una conversación, de lo más antiguo a lo más nuevo y tal como lo cuenta tu OpenClaw.
 * Lo último se pide entero cada vez. Lo de antes se va poniendo encima, y ahí se queda aunque OpenClaw empiece una conversación nueva.
 */
class Past {
    var rows = emptyList<JSONObject>(); private set
    /** Por dónde sigue hacia atrás, o vacío si hay que preguntarlo. */
    var cursor = ""; private set
    /** No hay nada antes. */
    var end = false
    /** Hay algo encima de lo último. */
    var deep = false; private set
    private var full = false; private var loose = false
    /** Lo más antiguo que se ve es el principio de una conversación, y hay otra antes. OpenClaw solo pone la marca al final de la anterior, que aún no se ha leído. */
    var starts = false; private set
    private var opened = false

    /** El nombre de lo más antiguo que se ve. */
    val first get() = rows.firstOrNull { !mark(it) && name(it).isNotEmpty() }?.let(::name).orEmpty()
    /** Desde cuándo. */
    val since get() = rows.map { it.optLong("timestamp") }.filter { it > 0 }.minOrNull() ?: 0
    /** OpenClaw ha empezado en algún punto una conversación nueva: puede haber más de lo que enseña. */
    val cut get() = rows.any(::mark)
    /** Se ha empezado de cero, sin conservar nada de antes. */
    val clean get() = rows.isEmpty() || !deep && mark(rows[0])
    /** Está todo, no solo lo último. */
    val whole get() = cursor.isEmpty() && (end || !cut && !loose && (deep || !full))

    /** Llega lo último, hasta [most] mensajes. Si enlaza con lo que ya había, lo de encima se conserva; si no, se empieza otra vez, y lo dice. */
    fun tail(l: List<JSONObject>, older: String, most: Int): Boolean {
        val link = l.firstOrNull { name(it).isNotEmpty() }?.let { o -> rows.indexOfFirst { name(it) == name(o) } } ?: -1
        // Lo que no tiene nombre viene de más, y sale otra vez en lo nuevo.
        val above = rows.take(maxOf(link, 0)).dropLastWhile { name(it).isEmpty() }
        rows = above + l; full = l.size >= most
        if (above.isEmpty()) { starts = false; cursor = older; if (link < 0) { end = false; deep = false; loose = false } }
        return link >= 0
    }
    /** Llega un trozo de antes, que puede repetir algo de lo que ya había; con [other], de otra conversación. Devuelve cuánto trae de nuevo. */
    fun above(l: List<JSONObject>, older: String, other: Boolean = false): Int {
        if (other) opened = false
        if ((if (other) l.dropLastWhile(::mark) else l).any(::mark)) opened = true
        val had = rows.mapTo(HashSet(), ::name); val out = rows.toMutableList(); var at = 0; var n = 0
        // Sin nombre no se puede saber si ya estaba.
        for (o in l) { val id = name(o); if (id.isEmpty()) continue; if (id in had) at = out.indexOfLast { name(it) == id } + 1 else { out.add(at++, o); n++ } }
        rows = out; cursor = if (older == cursor) "" else older; deep = true; starts = older.isEmpty() && !opened && rows.isNotEmpty(); return n
    }
    /** Se queda con lo último, unos [n] mensajes. Lo demás se puede volver a pedir. */
    fun trim(n: Int) {
        if (rows.size <= n) return
        val from = (rows.size - n until rows.size).firstOrNull { !mark(rows[it]) && name(rows[it]).isNotEmpty() && name(rows[it]) != name(rows[it - 1]) } ?: return
        rows = rows.drop(from); cursor = ""; end = false; loose = true; starts = false; opened = false
    }
    fun clear() { rows = emptyList(); cursor = ""; end = false; deep = false; full = false; loose = false; starts = false; opened = false }

    companion object {
        fun name(o: JSONObject) = o.optJSONObject("__openclaw")?.optString("id").orEmpty()
        /** Aquí empieza una conversación nueva. */
        fun mark(o: JSONObject) = o.optJSONObject("__openclaw")?.optString("kind") == "reset"
    }
}
