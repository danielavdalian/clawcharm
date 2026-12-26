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
    /** Lo que escribe OpenClaw en el sitio del texto cuando la respuesta es solo un audio. */
    private val EMPTY = setOf("Audio reply", "Media reply")
    /** Con estos nombres apunta OpenClaw lo que tu agente ha mandado por un canal, en lugar del modelo. */
    private val MIRRORS = setOf("delivery-mirror", "automation-result")
    /** Un archivo que acompaña a la respuesta: su ruta no dice nada a quien la lee. */
    /** La nota con la que apunta un archivo que salió por un canal. */
    private const val ELSEWHERE = "Attachment sent to the channel. Preview unavailable in chat history."
    private val MEDIA = Regex("(?m)^\\s*MEDIA:\\S.*$")

    /** [model]: el que firmó la última respuesta. [from]: si OpenClaw ha empezado una conversación nueva, la hora de lo más antiguo que conserva; si no, 0. */
    class Read(val messages: List<Msg>, val model: String, val from: Long = 0)
    fun read(all: JSONArray?): Read {
        val out = mutableListOf<Msg>(); var model = ""
        for (m in all.objects()) {
            val role = m.optString("role"); if (role != "user" && role != "assistant") continue
            val mine = role == "user"
            var clips = if (mine) sentIn(m) else clipsIn(m)
            val own = m.optJSONObject("__openclaw"); val at = m.optLong("timestamp"); val mirror = !mine && m.optString("provider") == "openclaw" && m.optString("model") in MIRRORS
            val t = (if (mirror) clean(firstOf(m)) else said(m, clips).let { if (mine) it else it.replace(MEDIA, "").trim() }).ifEmpty { if (mine && clips.isEmpty()) noteIn(m) else "" }; if (t.isEmpty() && clips.isEmpty()) continue
            if (!mine && m.optString("provider") != "openclaw") m.optString("model").takeIf { it.isNotEmpty() && it != "null" }?.let { model = it }
            val note = if (mine) HEARD.find(t) else null
            if (note == null) { out += Msg(mine, t, clips = clips, at = at, of = own?.optString("runId").orEmpty(), mirror = mirror, press = if (mine) sentAs(own).let { if (it.startsWith("press:")) it.removePrefix("press:") else "" } else ""); continue }
            // De un audio, OpenClaw guarda dos mensajes: el archivo y lo que ha entendido. Se enseña uno.
            val file = out.lastOrNull()?.takeIf { it.mine && (it.text.startsWith(MIC) || it.text.isEmpty()) }
            if (file != null && (clips.isEmpty() || file.clips.isEmpty() || clips.map { it.at } == file.clips.map { it.at })) { out.removeAt(out.lastIndex); clips = clips.ifEmpty { file.clips } }
            out += Msg(true, listOf(note.groupValues[1].replace(ATTACHED, "").trim(), "$MIC " + note.groupValues[2].trim()).filter { it.isNotEmpty() }.joinToString("\n"), clips = clips, at = at)
        }
        // Conserva los últimos mensajes de antes: por eso no vale la hora de la marca.
        val rows = all.objects(); val from = if (rows.any { it.optJSONObject("__openclaw")?.optString("kind") == "reset" }) rows.map { it.optLong("timestamp") }.filter { it > 0 }.minOrNull() ?: 0 else 0
        return Read(out, model, from)
    }
    fun textOf(m: JSONObject?): String = when (val c = m?.opt("content")) {
        is String -> c
        is JSONArray -> c.objects().filter { it.optString("type") == "text" }.joinToString("\n") { it.optString("text") }
        else -> m?.optString("text").orEmpty()
    }
    /** Lo que mandó tu agente. Detrás, OpenClaw añade una nota si llevaba un archivo. */
    private fun firstOf(m: JSONObject) = (m.opt("content") as? JSONArray).objects().firstOrNull { it.optString("type") == "text" }?.optString("text")?.takeIf { it != ELSEWHERE }.orEmpty()
    /** El nombre con el que salió un mensaje tuyo. Por el canal, OpenClaw le pone otro delante. */
    private fun sentAs(own: JSONObject?) = own?.optJSONObject("transport")?.optString("messageId").orEmpty().ifEmpty { own?.optString("idempotencyKey").orEmpty().removeSuffix(":user") }
    fun clean(t: String) = CallHint.strip(t).trim().let { if (it in SILENT) "" else it }
    /** El texto de un mensaje que quizá trae audios. */
    fun said(m: JSONObject?, clips: List<Clip>) = clean(textOf(m)).let { if (clips.isNotEmpty() && it in EMPTY) "" else it }
    /** Los audios que trae un mensaje de tu agente. */
    fun clipsIn(m: JSONObject?): List<Clip> = (m?.opt("content") as? JSONArray).objects().mapNotNull { b ->
        val a = b.optJSONObject("attachment") ?: b
        val id = a.optString("artifactId").ifEmpty { b.optString("artifactId") }
        if (id.isEmpty() || b.optString("type") != "audio" && a.optString("kind") != "audio") null else Clip(id, a.optLong("durationMs"))
    }
    /** Los audios que acompañan a un mensaje tuyo: OpenClaw los apunta aparte del texto. */
    private fun filesIn(m: JSONObject): List<JSONObject> {
        val x = m.optJSONObject("__openclaw")?.opt("media")
        return (x as? JSONArray ?: JSONArray().put(x)).objects().filter { "audio" in it.optString("contentType") + it.optString("mimeType") + it.optString("kind") + it.optString("type") }
    }
    /** De esos, los que se le pueden volver a pedir. */
    private fun sentIn(m: JSONObject): List<Clip> {
        val key = sentAs(m.optJSONObject("__openclaw"))
        return filesIn(m).mapNotNull { a -> listOf(a.optString("url"), a.optString("path")).firstOrNull { it.startsWith("media://inbound/") }?.let { it to a.optLong("durationMs") } }
            .mapIndexed { i, (at, ms) -> Clip(if (key.isEmpty()) Clip.sent(at) else Clip.sent(key, i), ms, at) }
    }
    /** Una nota de voz se guarda sin texto. Si no se puede pedir, al menos se dice que está. */
    private fun noteIn(m: JSONObject) = filesIn(m).firstOrNull()?.let { a -> noteLabel(a.optLong("durationMs").takeIf { it > 0 }) }.orEmpty()
    fun noteLabel(ms: Long?) = "$MIC " + tr("Audio") + (ms?.let { " · %d:%02d".format(it / 60_000, it / 1000 % 60) } ?: "")
}
