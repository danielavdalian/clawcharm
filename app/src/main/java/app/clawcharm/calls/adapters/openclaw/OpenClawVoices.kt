package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.domain.OwnVoice
import app.clawcharm.calls.domain.VoiceService
import app.clawcharm.calls.domain.Voices
import app.clawcharm.calls.ports.OwnVoices
import app.clawcharm.models
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.pets.domain.To
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.agentEntry
import app.clawcharm.shared.openclaw.config
import app.clawcharm.shared.openclaw.objects
import app.clawcharm.shared.openclaw.strings
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/** Pregunta a tu OpenClaw qué voces y quién escucha tiene, y las cambia allí cuando lo aceptas. */
class OpenClawVoices(
    private val voices: Voices, private val saved: OwnVoices, private val pets: PetSettings, private val timer: Timer,
    /** Los agentes de los que interesa saber la voz. */
    private val agents: () -> List<String>,
    /** Se ha leído la configuración: por si a alguien más le sirve. */
    private val read: (JSONObject) -> Unit,
    private val changed: () -> Unit,
) {
    // ---- El catálogo ----
    fun load(g: Gw = OpenClaw.best) = load(g, 8) {}
    /** Recién arrancado, OpenClaw tarda en saber qué voces tiene: se le vuelve a preguntar. */
    fun load(g: Gw, left: Int, then: () -> Unit) { g.request("talk.catalog") { r, e ->
        when {
            r != null -> { arrived(r); services(g); then() }
            left > 0 && e!!.code != "CLOSED" -> timer.after(e.retryAfter ?: 1500) { load(g, left - 1, then) }
            else -> then()
        }
    } }
    private var readAt = 0L; private var fixed = ""; private var fixedUntil = 0L
    private fun arrived(r: JSONObject) {
        readAt = timer.now
        val speech = r.optJSONObject("speech"); val hear = r.optJSONObject("transcription")
        voices.known = true
        voices.talk = if (readAt < fixedUntil && speech != null) fixed else speech?.optString("activeProvider").orEmpty()
        voices.talkServices = parse(speech, "providers")
        voices.models = speech?.optJSONArray("providers").objects().firstOrNull { it.optString("id") == voices.talk }?.optJSONArray("models").strings()
        // Si OpenClaw separa quién escucha en directo, solo vale esa lista: la otra es de quien transcribe archivos.
        voices.listeners = parse(hear, if (hear?.has("streamingProviders") == true) "streamingProviders" else "providers")
        voices.readsFiles = hear == null || hear.optBoolean("ready") && hear.optString("source") == FILES || parse(hear, "mediaProviders").isNotEmpty()
        changed()
    }
    private fun parse(part: JSONObject?, key: String) = part?.optJSONArray(key).objects().filter { it.optBoolean("configured") && it.optString("id") !in listOf("", FILES) }.map { p ->
        val label = p.optString("label").replace(Regex("\\s*(Real-?time)?\\s*Transcription$", RegexOption.IGNORE_CASE), "")
        VoiceService(p.optString("id"), label.ifEmpty { p.optString("id") }, p.optJSONArray("voices").strings(), p.optString("defaultModel")) }
    private fun services(g: Gw) {
        g.request("tts.status") { t, _ -> if (t != null) voices.tts = t.optString("provider"); changed() }
        g.request("tts.providers") { t, _ ->
            if (t?.optJSONArray("providers") != null) voices.ttsServices = t.optJSONArray("providers").objects().filter { it.optBoolean("configured") }.map { VoiceService(it.optString("id"), it.optString("name").ifEmpty { it.optString("id") }, emptyList()) }
            changed()
        }
    }
    /** La voz también se cambia desde otros sitios: se vuelve a mirar al abrir la app, el menú de voz o una llamada. OpenClaw tarda un poco en contarlo: por eso dos veces. */
    fun refresh(also: () -> Unit = {}) {
        if (!voices.known || timer.now - readAt < 3000) return
        readAt = timer.now; again.run(); also(); timer.cancel(again); timer.after(6000, again)
    }
    private val again = Runnable { val g = OpenClaw.best; if (g.on) load(g, 0) {}; if (OpenClaw.owner.on) readOwn() }

    // ---- La voz de cada agente ----
    private var hash = ""
    /** Solo la conexión de propietario puede verlo. */
    fun readOwn(then: () -> Unit = {}) = OpenClaw.owner.request("config.get") { r, _ ->
        r?.config()?.let { cfg -> agents().forEach { saved.save(it, find(cfg, it)) }; read(cfg); hash = r.optString("hash"); changed() }
        then()
    }
    private fun find(cfg: JSONObject, agent: String): OwnVoice? {
        val all = cfg.optJSONObject("tts") ?: cfg.optJSONObject("messages")?.optJSONObject("tts"); val mine = cfg.agentEntry(agent)?.optJSONObject("tts")
        val who = mine?.optString("persona").orEmpty().ifEmpty { all?.optString("persona").orEmpty() }
        val persona = if (who.isEmpty()) null else mine?.optJSONObject("personas")?.optJSONObject(who) ?: all?.optJSONObject("personas")?.optJSONObject(who)
        val first = listOf(mine?.optString("provider"), persona?.optString("provider"), voices.tts, all?.optString("provider")).mapNotNull { it?.takeIf(String::isNotEmpty) }
        for (layer in listOf(mine, persona, all)) {
            val services = layer?.optJSONObject("providers") ?: continue
            // Lo que está puesto en el agente vale siempre; de lo general, solo el servicio en uso.
            for (p in if (layer === mine) (first + services.keys().asSequence()).distinct() else first.take(1)) {
                val o = services.optJSONObject(p) ?: continue
                val id = KEYS.firstNotNullOfOrNull { k -> (o.opt(k) as? String)?.takeIf { it.isNotBlank() && !it.startsWith("__") && '$' !in it } } ?: continue
                val s = o.optJSONObject("voiceSettings"); val shape = LinkedHashMap<String, Any>()
                for ((from, to) in SHAPE) s?.opt(from)?.takeIf { it is Number || it is Boolean }?.let { shape[to] = it }
                val talk = cfg.optJSONObject("talk")?.optJSONObject("providers")?.optJSONObject(p)?.let { t -> KEYS.map { t.optString(it) }.firstOrNull { it.isNotEmpty() } }
                return OwnVoice(agent, p, id, shape, if (layer !== all) OwnVoice.AGENT else if (talk == null || talk == id) OwnVoice.ALL else OwnVoice.OTHER)
            }
        }
        return null
    }

    // ---- Cambiarla allí. Solo se llama si lo has aceptado ----
    /** Pone esa voz en las llamadas de tu OpenClaw. [pick]: la has elegido tú para esta app y manda sobre la general y la de tu agente. */
    fun use(service: String, id: String, pick: Boolean = false, to: To = To.HERE, done: (String?) -> Unit) = readOwn {
        val raw = JSONObject().put("talk", JSONObject().put("provider", service).put("providers", JSONObject().put(service, JSONObject().put("voiceId", id))))
        OpenClaw.owner.request("config.patch", JSONObject().put("raw", raw.toString()).put("baseHash", hash), 60_000) { r, e ->
            if (r == null) return@request done(e?.message.orEmpty())
            // OpenClaw tarda medio minuto en contar el cambio en su catálogo.
            fixed = service; fixedUntil = timer.now + 35_000; voices.talk = service
            pets.setVoice(if (pick) Voices.TALK else "", if (pick) id else "", to); readOwn(); timer.after(40_000) { load() }; done(null)
        }
    }
    /** Cambia el servicio general de voz de todo tu OpenClaw. */
    fun setService(id: String, done: (String?) -> Unit) = OpenClaw.owner.request("tts.setProvider", JSONObject().put("provider", id)) { r, e ->
        if (r == null) return@request done(e?.message.orEmpty())
        voices.tts = id; pets.setVoice(if (voices.talk == id) "" else Voices.TTS, ""); done(null)
    }

    private companion object {
        /** Quien transcribe archivos sueltos: no sirve para una llamada. */
        const val FILES = "media-understanding"
        val KEYS = listOf("speakerVoiceId", "speakerVoice", "voiceId", "voice", "voiceName")
        val SHAPE = listOf("stability" to "stability", "similarityBoost" to "similarity", "style" to "style", "useSpeakerBoost" to "speakerBoost", "speed" to "speed")
    }
}
