package app.clawcharm.chat

import app.clawcharm.shared.openclaw.objects
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** Un botón. [url]: abre una dirección; si no, se contesta con él. [again]: se puede pulsar más de una vez. */
class Choice(val n: Int, val label: String, val style: String, val url: String, val again: Boolean)
/** Un trozo de un mensaje con botones. [type]: «text», «context», «divider» o «buttons». */
class Block(val type: String, val text: String, val buttons: List<Choice>)
/** Lo que se contestó. */
class Answer(val n: Int, val label: String)
/** Un archivo de tu agente, o uno tuyo. [kind]: «audio», «image», «video», «widget» (un gráfico) o «file». [original]: la foto sin reducir. [whole]: ya es la original. Una foto sin ninguno de los dos puede ser una copia reducida. [at]: dónde guarda tu OpenClaw uno que mandaste tú. */
class Attached(val id: String, val name: String, val kind: String, val mime: String, val size: Long, val original: Attached? = null, val whole: Boolean = false, val at: String = "") {
    /** Lo mandaste tú. */
    val mine get() = id.startsWith(SENT)
    companion object {
        private const val SENT = "sent:"
        /** El nombre sale del envío: así es el mismo antes y después de que lo cuente tu OpenClaw, y no hay que traerlo otra vez. */
        fun sent(key: String, n: Int) = "$SENT$key/$n"
        /** Los que van en un mensaje tuyo. */
        fun together(key: String, l: List<Attached>) = if (l.isEmpty()) emptyList() else listOf(Kept(SENT + key, "", 0, "", "", "", false, emptyList(), l, null))
    }
}

/**
 * Lo que el canal guarda de un mensaje porque OpenClaw no lo apunta en la conversación: sus botones, lo que has contestado y sus archivos.
 * [run]: la respuesta a la que pertenece. [said]: la orden con «/» a la que contesta. [own]: lo ha mandado tu agente por su cuenta.
 */
class Kept(val id: String, val key: String, val at: Long, val text: String, val run: String, val said: String, val own: Boolean, val blocks: List<Block>, val files: List<Attached>, var answer: Answer?) {
    val clips = files.filter { it.kind == "audio" }.map { Clip(Clip.kept(it.id), 0) }
    /** Solo trae texto: ya está en la conversación. */
    val plain get() = blocks.isEmpty() && files.isEmpty() && said.isEmpty()
    fun label(n: Int) = blocks.flatMap { it.buttons }.firstOrNull { it.n == n }?.label

    companion object {
        /** Lo que tarda OpenClaw, como mucho, en apuntar un mensaje que ha salido por el canal. */
        private const val NEAR = 60_000L
        private val AFRESH = Regex("^/(new|reset)\\b.*", RegexOption.IGNORE_CASE)

        fun read(o: JSONObject): Kept? {
            val id = o.optString("id"); if (id.isEmpty()) return null
            return Kept(id, o.optString("sessionKey"), o.optLong("at"), o.optString("text"), o.optString("runId"), o.optString("said"), o.optBoolean("own"),
                o.optJSONArray("blocks").objects().map { b -> Block(b.optString("type"), b.optString("text"), b.optJSONArray("buttons").objects().map { Choice(it.optInt("n"), it.optString("label"), it.optString("style"), it.optString("url"), it.optBoolean("reusable")) }) },
                o.optJSONArray("files").objects().map(::file), answerIn(o))
        }
        private fun file(o: JSONObject): Attached = Attached(o.optString("id"), o.optString("name"), o.optString("kind"), o.optString("mimeType"), o.optLong("size"), o.optJSONObject("original")?.let(::file), o.optBoolean("whole"))
        fun answerIn(o: JSONObject) = o.optJSONObject("answer")?.let { Answer(it.optInt("n"), it.optString("label")) }
        fun all(l: JSONArray?) = l.objects().mapNotNull(::read)

        /**
         * Junta la conversación con lo que guarda el canal. [whole]: están todos los mensajes, no solo los últimos. [since]: OpenClaw ha empezado una conversación nueva y esto es lo más antiguo que conserva.
         * Lo que no encuentra su sitio se pone por su hora: mejor un texto repetido que unos botones perdidos.
         */
        fun merge(rows: List<Msg>, kept: List<Kept>, whole: Boolean, since: Long = 0): List<Msg> {
            val out = rows.toMutableList(); val by = kept.associateBy { it.id }
            // Tras empezar de cero, lo anterior ya no es de esta conversación. Salvo que hayas subido a leerlo.
            val from = maxOf(kept.filter { k -> AFRESH.matches(k.said) && rows.none { it.at in 1 until k.at } }.maxOfOrNull { it.at } ?: 0, if (whole) 0 else (rows.firstOrNull { it.at > 0 }?.at ?: 0) - NEAR, since - NEAR)
            for (k in kept.sortedBy { it.at }) {
                if (k.at < from) continue
                val i = when {
                    // Sin texto, OpenClaw no deja ni rastro en la conversación.
                    k.said.isNotEmpty() || k.run.isEmpty() && k.text.isBlank() -> -1
                    k.run.isNotEmpty() -> out.indexOfLast { !it.mine && !it.mirror && it.of == k.run }
                    else -> out.indices.filter { out[it].mirror && out[it].kept.isEmpty() && abs(out[it].at - k.at) < NEAR && out[it].text == k.text.trim() }.minByOrNull { abs(out[it].at - k.at) } ?: -1
                }
                if (i >= 0) { out[i].let { it.kept += k; if (it.mirror) it.text = k.text }; continue }
                // Es de antes de la conversación nueva: OpenClaw ya no conserva su mensaje. «/new» se queda, porque es lo que la empieza.
                if (k.at < since && !AFRESH.matches(k.said)) continue
                val at = out.indexOfFirst { it.at > k.at }.let { if (it < 0) out.size else it }
                out.add(at, Msg(false, k.text, at = k.at, of = k.run, kept = listOf(k))); if (k.said.isNotEmpty()) out.add(at, Msg(true, k.said, at = k.at))
            }
            // Lo que has pulsado ya se ve en sus botones; solo se escribe si el botón se puede repetir o ya no se guarda.
            return out.mapNotNull { m ->
                if (m.press.isEmpty()) return@mapNotNull m
                val (id, n) = m.press.split(':').let { it[0] to it.getOrNull(1)?.toIntOrNull() }; val k = by[id]
                if (k != null && n == null) null else Msg(true, k?.label(n!!) ?: m.text.removePrefix("callback_data:").trim(), at = m.at, begins = m.begins)
            }
        }
    }
}
