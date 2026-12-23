package app.clawcharm.chat

import app.clawcharm.calls.domain.CallHint
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.objects
import org.json.JSONArray
import org.json.JSONObject

/** Traduce los mensajes que guarda tu OpenClaw a los que se enseñan. */
object History {
    private const val MIC = "\uD83C\uDFA4"
    private val HEARD = Regex("^\\[Audio]\\s*(?:User text:)?([\\s\\S]*?)\\nTranscript:\\s*([\\s\\S]+)$")
    private val ATTACHED = Regex("\\[media attached[^\\]]*]")
    private val SILENT = setOf("NO_REPLY", "HEARTBEAT_OK")

    /** [model]: el que firmó la última respuesta. */
    class Read(val messages: List<Msg>, val model: String)
    fun read(all: JSONArray?): Read {
        val out = mutableListOf<Msg>(); var model = ""
        for (m in all.objects()) {
            val role = m.optString("role"); if (role != "user" && role != "assistant") continue
            val mine = role == "user"
            val t = clean(textOf(m)).ifEmpty { if (mine) noteIn(m) else "" }; if (t.isEmpty()) continue
            if (!mine && m.optString("provider") != "openclaw") m.optString("model").takeIf { it.isNotEmpty() && it != "null" }?.let { model = it }
            val note = if (mine) HEARD.find(t) else null
            if (note == null) { out += Msg(mine, t); continue }
            // De un audio, OpenClaw guarda dos mensajes: el archivo y lo que ha entendido. Se enseña uno.
            if (out.lastOrNull()?.let { it.mine && it.text.startsWith(MIC) } == true) out.removeAt(out.lastIndex)
            out += Msg(true, listOf(note.groupValues[1].replace(ATTACHED, "").trim(), "$MIC " + note.groupValues[2].trim()).filter { it.isNotEmpty() }.joinToString("\n"))
        }
        return Read(out, model)
    }
    fun textOf(m: JSONObject?): String = when (val c = m?.opt("content")) {
        is String -> c
        is JSONArray -> c.objects().filter { it.optString("type") == "text" }.joinToString("\n") { it.optString("text") }
        else -> m?.optString("text").orEmpty()
    }
    fun clean(t: String) = CallHint.strip(t).trim().let { if (it in SILENT) "" else it }
    /** Una nota de voz se guarda sin texto, solo con el archivo. */
    private fun noteIn(m: JSONObject): String {
        val x = m.optJSONObject("__openclaw")?.opt("media")
        val a = (x as? JSONArray ?: JSONArray().put(x)).objects().firstOrNull { "audio" in it.optString("contentType") + it.optString("mimeType") + it.optString("kind") + it.optString("type") } ?: return ""
        return noteLabel(a.optLong("durationMs").takeIf { it > 0 })
    }
    fun noteLabel(ms: Long?) = "$MIC " + tr("Audio") + (ms?.let { " · %d:%02d".format(it / 60_000, it / 1000 % 60) } ?: "")
}
