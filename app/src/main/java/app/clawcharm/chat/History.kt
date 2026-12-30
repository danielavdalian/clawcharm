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
    /** Detrás de lo que escribiste, OpenClaw copia lo que dice cada documento, para tu agente. Puede venir cortado. */
    private val INSIDE = Regex("\\s*<file name=\"[^\"\\n]*\" mime=\"[^\"\\n]*\">")
    private val NUMBER = Regex("---[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}(?=\\.[^.]*$|$)")
    private val SILENT = setOf("NO_REPLY", "HEARTBEAT_OK")
    /** Lo que escribe OpenClaw en el sitio del texto cuando la respuesta es solo un audio. */
    private val EMPTY = setOf("Audio reply", "Media reply")
    /** Con estos nombres apunta OpenClaw lo que tu agente ha mandado por un canal, en lugar del modelo. */
    private val MIRRORS = setOf("delivery-mirror", "automation-result")
    /** La nota con la que apunta un archivo que salió por un canal. */
    private const val ELSEWHERE = "Attachment sent to the channel. Preview unavailable in chat history."
    /** Un archivo que acompaña a la respuesta: su ruta no dice nada a quien la lee. */
    private val MEDIA = Regex("(?m)^\\s*MEDIA:\\S.*$")

    /** [model]: el que firmó la última respuesta. [from]: si OpenClaw ha empezado una conversación nueva, la hora de lo más antiguo que conserva; si no, 0. */
    class Read(val messages: List<Msg>, val model: String, val from: Long = 0)
    fun read(all: JSONArray?) = read(all.objects())
    /** [starts]: lo primero es el principio de una conversación. */
    fun read(all: List<JSONObject>, starts: Boolean = false): Read {
        val out = mutableListOf<Msg>(); var model = ""; var begins = starts
        for (m in all) {
            if (Past.mark(m)) begins = true
            val role = m.optString("role"); if (role != "user" && role != "assistant") continue
            val mine = role == "user"
            var clips = if (mine) sentIn(m) else clipsIn(m); val files = if (mine) othersIn(m) else emptyList()
            val own = m.optJSONObject("__openclaw"); val at = m.optLong("timestamp"); val mirror = !mine && m.optString("provider") == "openclaw" && m.optString("model") in MIRRORS
            val t = (if (mirror) clean(firstOf(m)) else if (!mine) answer(m, clips) else said(m, clips).let { if (files.isEmpty()) it else it.split(INSIDE, 2)[0].trim() }).ifEmpty { if (mine && clips.isEmpty()) noteIn(m) else "" }; if (t.isEmpty() && clips.isEmpty() && files.isEmpty()) continue
            if (!mine && m.optString("provider") != "openclaw") m.optString("model").takeIf { it.isNotEmpty() && it != "null" }?.let { model = it }
            val note = if (mine) HEARD.find(t) else null
            if (note == null) { out += Msg(mine, t, clips = clips, at = at, of = runOf(own), mirror = mirror, press = if (mine) sentAs(own).let { if (it.startsWith("press:")) it.removePrefix("press:") else "" } else "", kept = Attached.together(sentAs(own).ifEmpty { "$at" }, files), begins = begins, id = if (mine) sentAs(own) else ""); begins = false; continue }
            // De un audio, OpenClaw guarda dos mensajes: el archivo y lo que ha entendido. Se enseña uno.
            val file = out.lastOrNull()?.takeIf { it.mine && (it.text.startsWith(MIC) || it.text.isEmpty()) }
            if (file != null && (clips.isEmpty() || file.clips.isEmpty() || clips.map { it.at } == file.clips.map { it.at })) { out.removeAt(out.lastIndex); clips = clips.ifEmpty { file.clips }; begins = begins || file.begins }
            out += Msg(true, listOf(note.groupValues[1].replace(ATTACHED, "").trim(), "$MIC " + note.groupValues[2].trim()).filter { it.isNotEmpty() }.joinToString("\n"), clips = clips, at = at, kept = Attached.together(sentAs(own).ifEmpty { "$at" }, files), begins = begins, id = file?.id.orEmpty().ifEmpty { sentAs(own) }); begins = false
        }
        // Conserva los últimos mensajes de antes: por eso no vale la hora de la marca.
        val from = if (all.any(Past::mark)) all.map { it.optLong("timestamp") }.filter { it > 0 }.minOrNull() ?: 0 else 0
        return Read(out, model, from)
    }
    fun textOf(m: JSONObject?): String = when (val c = m?.opt("content")) {
        is String -> c
        is JSONArray -> c.objects().filter { it.optString("type") == "text" }.joinToString("\n") { it.optString("text") }
        else -> m?.optString("text").orEmpty()
    }
    /** Lo que mandó tu agente. Detrás, OpenClaw añade una nota si llevaba un archivo. */
    private fun firstOf(m: JSONObject) = (m.opt("content") as? JSONArray).objects().firstOrNull { it.optString("type") == "text" }?.optString("text")?.takeIf { it != ELSEWHERE }.orEmpty()
    /** De qué respuesta es. Un audio que OpenClaw añade después solo lo dice en su clave. */
    private fun runOf(own: JSONObject?) = own?.optString("runId").orEmpty().ifEmpty { own?.optString("idempotencyKey").orEmpty().substringBefore(":assistant-media:", "") }
    /** El nombre con el que salió un mensaje tuyo. Por el canal, OpenClaw le pone otro delante. */
    private fun sentAs(own: JSONObject?) = own?.optJSONObject("transport")?.optString("messageId").orEmpty().ifEmpty { own?.optString("idempotencyKey").orEmpty().removeSuffix(":user") }
    fun clean(t: String) = CallHint.strip(t).trim().let { if (it in SILENT) "" else it }
    /** Una respuesta de tu agente, sin las rutas de lo que la acompaña. */
    fun answer(m: JSONObject?, clips: List<Clip>) = bare(said(m, clips))
    /** Lo que se lee de una respuesta. [live]: aún está llegando. */
    fun bare(t: String, live: Boolean = false) = aloud(t, live).shown.trim()
    /** Lo que se dice de ella en una llamada. */
    fun voice(t: String, live: Boolean = false) = aloud(t, live).voice.trim()
    fun aloud(t: String, live: Boolean = false) = Aloud.of(t.replace(MEDIA, ""), live)
    /** OpenClaw avisa de que no ha salido ninguna respuesta. */
    fun nothing(m: JSONObject?) = (m?.opt("content") as? JSONArray).objects().any { it.optBoolean("openclawStatusNotice") }
    /** El texto de un mensaje que quizá trae audios. */
    fun said(m: JSONObject?, clips: List<Clip>) = clean(textOf(m)).let { if (clips.isNotEmpty() && it in EMPTY) "" else it }
    /** Los audios que trae un mensaje de tu agente. */
    fun clipsIn(m: JSONObject?): List<Clip> = (m?.opt("content") as? JSONArray).objects().mapNotNull { b ->
        val a = b.optJSONObject("attachment") ?: b
        val id = a.optString("artifactId").ifEmpty { b.optString("artifactId") }
        if (id.isEmpty() || b.optString("type") != "audio" && a.optString("kind") != "audio") null else Clip(id, a.optLong("durationMs"))
    }
    /** Lo que acompaña a un mensaje tuyo: OpenClaw lo apunta aparte del texto. */
    private fun allIn(m: JSONObject): List<JSONObject> { val x = m.optJSONObject("__openclaw")?.opt("media"); return (x as? JSONArray ?: JSONArray().put(x)).objects() }
    private fun heard(a: JSONObject) = "audio" in a.optString("contentType") + a.optString("mimeType") + a.optString("kind") + a.optString("type")
    /** Los audios. */
    private fun filesIn(m: JSONObject) = allIn(m).filter(::heard)
    /** Lo demás que mandaste, si se puede volver a pedir. OpenClaw le añade al nombre un número suyo. */
    private fun othersIn(m: JSONObject): List<Attached> {
        val key = sentAs(m.optJSONObject("__openclaw")).ifEmpty { "${m.optLong("timestamp")}" }
        return allIn(m).filter { !heard(it) }.mapNotNull { a -> listOf(a.optString("url"), a.optString("path")).firstOrNull { it.startsWith("media://inbound/") }?.let { it to a.optString("contentType").ifEmpty { a.optString("mimeType") } } }
            .mapIndexed { i, (at, mime) -> Attached(Attached.sent(key, i), at.substringAfterLast('/').replace(NUMBER, ""), Picked.kindOf(mime), mime.ifEmpty { "application/octet-stream" }, 0, whole = true, at = at) }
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
