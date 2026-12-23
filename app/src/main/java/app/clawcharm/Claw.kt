package app.clawcharm

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class Mood(private val name0: String, private val detail0: String) {
    IDLE("Tranquila", "Sin nada pendiente"),
    THINK("Pensando", "Tu mensaje ha llegado"),
    WORK("Trabajando", "Está usando una herramienta"),
    TALK("Respondiendo", "La respuesta está llegando"),
    ERR("Algo falló", "Tócala para ver el motivo"),
    OFF("Sin conexión", "Tu equipo no responde");
    val label get() = tr(name0)
    val detail get() = tr(detail0)
}

class Msg(val mine: Boolean, var text: String, val run: String? = null, val local: Boolean = false)

class Call(val reason: String?, val startedAt: Long = SystemClock.elapsedRealtime()) {
    var phase = Mood.IDLE
    var muted = false
    var ready = false
    /** El móvil no puede oírte: que no diga que escucha. */
    var deaf = false
    var caption = tr("Conectando con tu agente.")
    /** Algo que conviene saber sin cortar la llamada, por ejemplo que escucha el propio móvil. */
    var note = ""
    /** Quién puso la nota, para que la quite solo quien la puso. */
    var noteBy = ""
    val label get() = when {
        !ready -> tr("Conectando")
        muted && phase == Mood.IDLE -> tr("Silenciada")
        deaf && phase == Mood.IDLE -> tr("No te oigo")
        phase == Mood.IDLE -> tr("Escuchando")
        phase == Mood.THINK -> tr("Pensando")
        phase == Mood.WORK -> tr("Trabajando")
        else -> tr("Hablando")
    }
    val clock: String get() {
        val s = (SystemClock.elapsedRealtime() - startedAt) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }
}

/**
 * La langosta conectada de verdad. Usa tres conexiones con el mismo OpenClaw:
 * - owner: con permiso de propietario, solo abierta mientras el chat o la llamada están abiertos tras la huella.
 * - limited: leer y escribir, sin huella. Estado, widget y botón de resumen.
 * - node: por aquí llegan los avisos y las llamadas que lanza el agente.
 */
object Claw {
    private lateinit var app: Context
    val context get() = app
    private val h = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    private val CAPS = listOf("model-run-output", "tool-events", "no-question-input")

    lateinit var owner: Gw; private set
    lateinit var limited: Gw; private set
    lateinit var node: Gw; private set

    val messages = mutableListOf<Msg>()
    var unread = false; private set
    var chatOpen = false
        set(v) { field = v; if (v) { unread = false; loadHistory() } else { if (chatMood == Mood.ERR) chatMood = Mood.IDLE; Lock.touch() }; tidy(); changed() }
    /** Con la llamada en pantalla no hace falta la mascota flotante. */
    var callOpen = false
        set(v) { field = v; changed() }
    var screenOpen = false
        set(v) { field = v; tidy(); changed() }
    var call: Call? = null; private set
    private var chatMood = Mood.IDLE
    private var lastError = ""
    private var activeRun: String? = null
    private var quick = 0
    private var sessionKey = "main"
    val mainKey get() = sessionKey
    /** La conversación principal que ofrece tu OpenClaw, antes de aplicar el agente que hayas elegido. */
    private var baseKey = ""
    private val AGENT = Regex("^agent:([^:]+):(.+)$")
    /** Hay instalaciones con una sola conversación para todo: ahí no se puede elegir agente. */
    val canPick get() = AGENT.matches(baseKey)
    private fun keyFor(c: Context): String { val m = AGENT.find(baseKey) ?: return baseKey; val a = Prefs.agent(c); return if (a.isEmpty()) baseKey else "agent:$a:${m.groupValues[2]}" }
    /** Cambia de agente: para la mascota que llevas o para la general. */
    fun pickAgent(id: String, to: To = To.HERE) { if (call != null) return; Prefs.setAgent(app, id, to); follow() }
    /** Se pone con el agente que toca ahora: su conversación, su nombre y su modelo son otros. En una llamada espera a que acabe. */
    fun follow() {
        if (call != null || baseKey.isEmpty()) return
        val k = keyFor(app); if (k == sessionKey) return changed()
        sessionKey = k; Ligera.be(agentId); messages.clear(); pending.clear(); activeRun = null; agentModel = ""; unread = false; chatMood = Mood.IDLE; lastError = ""
        val g = if (owner.on) owner else limited
        session = null; loadSession(g); loadHistory(); Ligera.load(app, g, sessionKey); changed()
    }
    var catalog: JSONObject? = null; private set

    val paired get() = Prefs.paired(app)
    private val wantLink get() = Prefs.pet(app) || Prefs.alerts(app) || chatOpen || call != null || screenOpen || quick > 0 || Ligera.racing || holding || noting.isNotEmpty() || pending.isNotEmpty()
    /** Los ajustes necesitan la conexión de propietario un momento más. */
    var holding = false
    val mood: Mood get() = when {
        call != null -> call!!.phase
        !paired -> Mood.OFF
        !wantLink -> chatMood
        !limited.on && !owner.on -> Mood.OFF
        else -> chatMood
    }
    /** Está usando herramientas ahora mismo. */
    val working get() = chatMood == Mood.WORK
    val run get() = activeRun
    /** Lo que hace tu agente, aunque en la llamada esté hablando la voz rápida. */
    val mood2 get() = chatMood
    val busy get() = activeRun != null || chatMood == Mood.THINK || chatMood == Mood.WORK || chatMood == Mood.TALK
    /** Frase corta para la pantalla y el widget. */
    /** Lo que se lee bajo su nombre: en reposo, con quién está conectada. */
    val headline: String get() = if (!paired || mood == Mood.OFF || mood == Mood.ERR) status else if (mood == Mood.IDLE && Ligera.agents.isNotEmpty()) tr("Conectada con %s", Ligera.agent) else mood.label
    val status: String get() = when {
        !paired -> tr("Falta conectarla")
        mood == Mood.OFF -> limited.reason.ifEmpty { tr("Conectando con tu equipo") }
        mood == Mood.ERR && lastError.isNotEmpty() -> lastError
        else -> mood.detail
    }

    fun init(c: Context) {
        app = c; Ligera.init(c)
        owner = Gw(c, "owner", "operator", listOf("operator.admin", "operator.read", "operator.write"), CAPS, onState = ::linked, onEvent = ::event)
        limited = Gw(c, "limited", "operator", listOf("operator.read", "operator.write"), CAPS, onState = ::linked, onEvent = ::event)
        node = Gw(c, "node", "node", emptyList(), listOf("device"), listOf("system.notify"), onState = ::linked, onEvent = ::event)
        c.getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: android.net.Network) { h.post { poke() } }
        })
        tidy()
    }
    fun listen(l: () -> Unit) { listeners += l; l() }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private var lastWidget = ""
    fun changed() {
        listeners.toList().forEach { it() }
        val key = "$mood$status$unread${call != null}${if (busy) "" else messages.lastOrNull()?.text}"
        if (key != lastWidget) { lastWidget = key; Widgets.refresh(app) }
    }

    fun poke() { if (Pairing.active) return; limited.poke(); node.poke(); owner.poke() }

    /** Abre o cierra conexiones según lo que haga falta en este momento. */
    fun tidy() {
        if (!::node.isInitialized || Pairing.active) return
        if (!paired) { owner.stop(); limited.stop(); node.stop(); return }
        if (wantLink) { if (limited.ident == null) limited.ident = Vault.limited(app); limited.start() } else limited.stop()
        if (Prefs.alerts(app)) { if (node.ident == null) node.ident = Vault.limited(app); node.start() } else node.stop()
        h.removeCallbacks(lock)
        if (idle) h.postDelayed(lock, 4000)
    }
    /** La llave de propietario no se queda en memoria: al cerrar chat y llamada, se olvida. */
    private val lock = Runnable { if (idle && !Pairing.active) { owner.stop(); owner.ident = null } }
    /** Nada usa ya la conexión de propietario, tampoco un mensaje o un audio que esté saliendo. */
    private val idle get() = !chatOpen && call == null && !Ligera.racing && !holding && noting.isEmpty() && pending.none { !it.limited }

    /** Llamar justo después de pasar por la puerta. */
    fun unlock(): String? {
        if (!paired) return tr("Primero conéctala con tu OpenClaw.")
        h.removeCallbacks(lock)
        if (owner.ident == null) owner.ident = Lock.ident()
            ?: return tr("No puedo abrir la llave de propietario. Vuelve a conectar la app con tu OpenClaw.")
        owner.start(); h.postDelayed(lock, 8000)
        return null
    }

    private fun linked(g: Gw) {
        if (g.role() == "operator" && g.on) {
            g.hello?.optJSONObject("snapshot")?.optJSONObject("sessionDefaults")?.optString("mainSessionKey")?.takeIf { it.isNotEmpty() }?.let { baseKey = it; sessionKey = keyFor(app) }
            loadHistory(); flush()
            loadCatalog(g); loadSession(g); if (Ligera.models.isEmpty()) Ligera.load(app, g, sessionKey)
            if (g === owner) { Ligera.ready(); readVoice() }
        }
        if (Pairing.active) Pairing.step()
        if (g === owner) Voice.linkChanged()
        if (g === limited && g.link == Link.FAILED || g === owner && g.link == Link.FAILED) { lastError = g.reason }
        changed()
    }
    private fun Gw.role() = if (this === node) "node" else "operator"
    fun loadCatalog(g: Gw = if (owner.on) owner else limited) = loadCatalog(g, 8) {}
    /** Recién arrancado, OpenClaw tarda en saber qué voces tiene: se le vuelve a preguntar. */
    fun loadCatalog(g: Gw, left: Int, then: () -> Unit) { g.request("talk.catalog") { r, e ->
        if (r != null) { read = SystemClock.elapsedRealtime(); if (read < fixedUntil) r.optJSONObject("speech")?.put("activeProvider", fixed); catalog = r; changed()
            g.request("tts.status") { t, _ -> if (t != null) ttsProvider = t.optString("provider"); changed() }
            g.request("tts.providers") { t, _ -> val l = t?.optJSONArray("providers"); if (l != null) ttsServices = (0 until l.length()).mapNotNull { l.optJSONObject(it) }.filter { it.optBoolean("configured") }.map { Service(it.optString("id"), it.optString("name").ifEmpty { it.optString("id") }, emptyList()) }; changed() }; then() }
        else if (left > 0 && e!!.code != "CLOSED") h.postDelayed({ loadCatalog(g, left - 1, then) }, e.retryAfter ?: 1500)
        else then() } }
    private var read = 0L; private var fixed = ""; private var fixedUntil = 0L
    /** La voz también se cambia desde otros sitios: se vuelve a mirar al abrir la app, el menú de voz o una llamada. OpenClaw tarda un poco en contarlo: por eso dos veces. */
    fun refresh() { val now = SystemClock.elapsedRealtime(); if (catalog == null || now - read < 3000) return
        read = now; again.run(); loadSession(if (owner.on) owner else limited); h.removeCallbacks(again); h.postDelayed(again, 6000) }
    private val again = Runnable { val g = if (owner.on) owner else limited; if (g.on) loadCatalog(g, 0) {}; if (owner.on) readVoice() }
    fun voiceReady(part: String) = catalog?.optJSONObject(part)?.optBoolean("ready") == true
    /** Quién puede transcribir en directo en tu OpenClaw: ElevenLabs si está puesto; si no, el que haya. */
    fun speechIs(id: String): Boolean = catalog?.optJSONObject("speech")?.optString("activeProvider") == id
    /** OpenClaw tiene dos ajustes de voz. Si ElevenLabs está en el general y no en «Talk», manda el general. */
    private var ttsProvider = ""
    /**
     * La voz que tiene puesta tu agente. Al pedir voz, OpenClaw usa la general y no mira la de cada agente:
     * por eso la app la busca en la configuración y la pide ella. De la configuración solo se queda con esto.
     */
    /** [from]: «agent», puesta en el agente; «all», la general; «other», la general cuando las llamadas tienen ya otra. */
    class Own(val agent: String, val service: String, val id: String, val shape: JSONObject, val from: String)
    val own: Own? get() = Prefs.voiceOf(app, agentId)
    val knowsOwn get() = Prefs.knowsVoice(app, agentId)
    /** A quién puede consultar tu agente, según la última vez que se miró; vacío si no se sabe. */
    val asks get() = Prefs.asks(app, agentId)
    fun knowAsks(id: String, who: String) = Prefs.setAsks(app, id, who)
    val agentId get() = Prefs.agent(app).ifEmpty { baseKey.ifEmpty { sessionKey }.split(':').getOrNull(1).orEmpty() }.ifEmpty { Ligera.agentId }
    /** Por dónde se pide la voz. Si el servicio general y el de las llamadas ya son el mismo, manda el de las llamadas, que lleva la voz puesta. */
    val via get() = Prefs.voiceVia(app).let { if (it == "talk" && foreign) "" else if (it == "tts" && speechNow.isNotEmpty() && speechNow == ttsProvider) "" else it }
    /** El identificador de voz que elegiste solo sirve para el servicio en el que lo elegiste. */
    private val foreign get() = Prefs.voiceFor(app).let { it.isNotEmpty() && speechNow.isNotEmpty() && it != speechNow }
    val voiceId get() = if (foreign) "" else Prefs.voiceId(app)
    /** El que la pondría si no eliges nada. */
    val voiceBase get() = if (ttsProvider == "elevenlabs" && !speechIs("elevenlabs")) ttsProvider else speechNow
    /** El servicio que pone la voz ahora mismo. */
    val voiceBy get() = if (voiceIsTts) ttsProvider else speechNow
    private val speechNow get() = catalog?.optJSONObject("speech")?.optString("activeProvider").orEmpty()
    /** Solo la conexión de propietario puede verlo. */
    fun readVoice(then: () -> Unit = {}) = owner.request("config.get") { r, _ ->
        val cfg = r?.let { it.optJSONObject("config") ?: it.optJSONObject("resolved") }
        if (cfg != null) { (Ligera.agents.map { it.id } + agentId).distinct().filter { it.isNotEmpty() }.forEach { Prefs.setVoiceOf(app, findVoice(cfg, it), it); Prefs.setAsks(app, it, Agentes.read(cfg, it)) }; cfgHash = r.optString("hash"); changed() }; then() }
    private var cfgHash = ""
    private val KEYS = listOf("speakerVoiceId", "speakerVoice", "voiceId", "voice", "voiceName")
    private fun findVoice(cfg: JSONObject, agent: String): Own? {
        val all = cfg.optJSONObject("tts") ?: cfg.optJSONObject("messages")?.optJSONObject("tts"); val a = cfg.optJSONObject("agents")
        val mine = (a?.optJSONObject("entries")?.optJSONObject(agent) ?: a?.optJSONArray("list")?.let { l -> (0 until l.length()).mapNotNull { l.optJSONObject(it) }.firstOrNull { it.optString("id") == agent } })?.optJSONObject("tts")
        val who = mine?.optString("persona").orEmpty().ifEmpty { all?.optString("persona").orEmpty() }
        val persona = if (who.isEmpty()) null else mine?.optJSONObject("personas")?.optJSONObject(who) ?: all?.optJSONObject("personas")?.optJSONObject(who)
        val first = listOf(mine?.optString("provider"), persona?.optString("provider"), ttsProvider, all?.optString("provider")).mapNotNull { it?.takeIf(String::isNotEmpty) }
        for (layer in listOf(mine, persona, all)) { val ps = layer?.optJSONObject("providers") ?: continue
            // Lo que está puesto en el agente vale siempre; de lo general, solo el servicio en uso.
            for (p in if (layer === mine) (first + ps.keys().asSequence()).distinct() else first.take(1)) { val o = ps.optJSONObject(p) ?: continue
                val id = KEYS.firstNotNullOfOrNull { k -> (o.opt(k) as? String)?.takeIf { it.isNotBlank() && !it.startsWith("__") && '$' !in it } } ?: continue
                val s = o.optJSONObject("voiceSettings"); val shape = JSONObject()
                for ((k, v) in listOf("stability" to "stability", "similarityBoost" to "similarity", "style" to "style", "useSpeakerBoost" to "speakerBoost", "speed" to "speed")) s?.opt(k)?.takeIf { it is Number || it is Boolean }?.let { shape.put(v, it) }
                val talk = cfg.optJSONObject("talk")?.optJSONObject("providers")?.optJSONObject(p)?.let { t -> KEYS.map { t.optString(it) }.firstOrNull { it.isNotEmpty() } }
                return Own(agent, p, id, shape, if (layer !== all) "agent" else if (talk == null || talk == id) "all" else "other") } }
        return null
    }
    /** La voz de tu agente, si es la que toca y las llamadas de tu OpenClaw usan su mismo servicio. */
    val ownVoice get() = own?.takeIf { it.from != "other" && it.agent == agentId && it.service == speechNow && (via.isEmpty() || via == "tts" && it.service == ttsProvider) }
    /** Tu agente tiene voz, pero las llamadas de tu OpenClaw van por otro servicio y no se le puede pedir. */
    val ownBlocked get() = own?.takeIf { it.from == "agent" && it.agent == agentId && catalog != null && it.service != speechNow && (via.isEmpty() || via == "tts" && it.service == ttsProvider) }
    /** Hay una voz general y otra distinta para las llamadas, del mismo servicio: se usa la de las llamadas, pero se puede elegir la otra. */
    val ownOther get() = own?.takeIf { it.from == "other" && it.agent == agentId && it.service == speechNow }
    /** Pone la voz de tu agente en las llamadas de tu OpenClaw. Solo se llama si lo has aceptado. */
    /** [pick]: la has elegido tú para esta app y manda sobre la general y la de tu agente. */
    fun useOwn(o: Own, pick: Boolean = false, to: To = To.HERE, done: (String?) -> Unit) = readVoice {
        val raw = JSONObject().put("talk", JSONObject().put("provider", o.service).put("providers", JSONObject().put(o.service, JSONObject().put("voiceId", o.id))))
        owner.request("config.patch", JSONObject().put("raw", raw.toString()).put("baseHash", cfgHash), 60_000) { r, e ->
            if (r != null) {
                // OpenClaw tarda medio minuto en contar el cambio en su catálogo.
                fixed = o.service; fixedUntil = SystemClock.elapsedRealtime() + 35_000; catalog?.optJSONObject("speech")?.put("activeProvider", o.service)
                Prefs.setVoice(app, if (pick) "talk" else "", if (pick) o.id else "", to); readVoice(); h.postDelayed({ loadCatalog() }, 40_000); done(null) } else done(e?.message.orEmpty()) } }
    val voiceIsTts get() = if (ownVoice != null) false else when (via) { "tts" -> true; "talk" -> false; else -> ttsProvider == "elevenlabs" && !speechIs("elevenlabs") }
    /** Los servicios de voz que tu OpenClaw tiene listos. */
    var ttsServices = emptyList<Service>(); private set
    val ttsNow get() = ttsProvider
    fun ttsIs(id: String) { ttsProvider = id }
    class Service(val id: String, val label: String, val voices: List<String>, val model: String = "")
    // ---- El modelo que pone la voz ----
    val voiceModels: List<String> get() { val s = catalog?.optJSONObject("speech") ?: return emptyList(); val l = s.optJSONArray("providers") ?: return emptyList()
        val m = (0 until l.length()).mapNotNull { l.optJSONObject(it) }.firstOrNull { it.optString("id") == speechNow }?.optJSONArray("models") ?: return emptyList(); return (0 until m.length()).map { m.optString(it) }.filter { it.isNotEmpty() } }
    val voiceModelAuto get() = if (speechNow == "elevenlabs") "eleven_flash_v2_5" else ""
    /** El que se pide en la llamada; vacío, el que tenga puesto tu OpenClaw. */
    val voiceModel get() = Prefs.voiceModel(app).let { if (it == Ligera.NONE) "" else if (it in voiceModels) it else voiceModelAuto }
    fun modelLabel(m: String) = m.substringAfterLast('/').removePrefix("eleven_").replace(Regex("(\\d)[_-](\\d)"), "$1.$2").split('_', '-').joinToString(" ") { if (Regex("v\\d.*").matches(it)) it else it.replaceFirstChar(Char::uppercase) }
    private fun services(part: String, key: String): List<Service> {
        val l = catalog?.optJSONObject(part)?.optJSONArray(key) ?: return emptyList()
        return (0 until l.length()).mapNotNull { l.optJSONObject(it) }.filter { it.optBoolean("configured") && it.optString("id") !in listOf("", "media-understanding") }
            .map { p -> val v = p.optJSONArray("voices"); Service(p.optString("id"), p.optString("label").replace(Regex("\\s*(Real-?time)?\\s*Transcription$", RegexOption.IGNORE_CASE), "").ifEmpty { p.optString("id") }, (0 until (v?.length() ?: 0)).map { v!!.optString(it) }.filter { it.isNotEmpty() }, p.optString("defaultModel")) }
    }
    /** El servicio de voz que tiene puesto «Talk» en tu OpenClaw, el único al que se le puede pedir una voz concreta. */
    val talkVoice get() = catalog?.optJSONObject("speech")?.optString("activeProvider").orEmpty().let { a -> services("speech", "providers").firstOrNull { it.id == a } }
    /** Quién puede transcribir la llamada en directo. */
    // Si OpenClaw separa quién escucha en directo, solo vale esa lista: la otra es de quien transcribe archivos.
    val listeners2 get() = services("transcription", if (catalog?.optJSONObject("transcription")?.has("streamingProviders") == true) "streamingProviders" else "providers")
    fun ears(): String? {
        val want = Prefs.ears(app); if (want == "phone") return null
        return if (listeners2.any { it.id == want }) want else earsAuto()
    }
    fun earsAuto() = listeners2.map { it.id }.let { ok -> if ("elevenlabs" in ok) "elevenlabs" else ok.firstOrNull() }

    // ---- Historial ----
    private val reload = Runnable { loadHistory() }
    /** El modelo que firmó la última respuesta de tu agente en su conversación. */
    var agentModel = ""; private set
    /** El modelo de la conversación con tu agente y cuánto piensa. Solo se guarda eso. */
    var session: JSONObject? = null; private set
    /** El modelo con el que trabaja tu agente en esta conversación. */
    val brain get() = session?.let { val m = it.optString("model"); val p = it.optString("modelProvider"); if (m.isEmpty()) "" else if (p.isEmpty()) m else "$p/$m" }.orEmpty().ifEmpty { agentModel.ifEmpty { Ligera.own } }
    /** Sin «ultra»: con él, OpenClaw reparte el trabajo entre subagentes, y en una llamada eso estorba. */
    val levels get() = session?.optJSONArray("thinkingOptions")?.let { l -> (0 until l.length()).map { l.optString(it) } }.orEmpty().filter { it != "ultra" }
    private fun loadSession(g: Gw, then: () -> Unit = {}) { val k = sessionKey; if (!g.on) return then()
        g.request("sessions.list", JSONObject().put("search", k).put("limit", 20)) { r, _ ->
            if (r != null && k == sessionKey) { val l = r.optJSONArray("sessions") ?: JSONArray()
                val s = (0 until l.length()).mapNotNull { l.optJSONObject(it) }.firstOrNull { it.optString("key") == k } ?: r.optJSONObject("defaults")
                session = s?.let { x -> JSONObject().apply { for (n in listOf("model", "modelProvider", "modelOverrideSource", "thinkingOptions", "thinkingDefault", "thinkingLevel")) if (!x.isNull(n)) put(n, x.get(n)) } }; changed() }
            then() } }
    /** Cambia el modelo de esta conversación, o vuelve al de tu agente con "". Solo se llama si lo has aceptado. */
    fun setBrain(m: String, done: (String?) -> Unit) = owner.request("sessions.patch", JSONObject().put("key", sessionKey).put("model", m.ifEmpty { JSONObject.NULL })) { r, e ->
        if (r == null) done(e?.message.orEmpty()) else { agentModel = ""; loadSession(owner) { done(null) } } }
    private fun loadHistory() {
        val g = if (owner.on) owner else if (limited.on) limited else return
        g.request("chat.history", JSONObject().put("sessionKey", sessionKey).put("limit", 40)) { r, _ ->
            if (r == null) return@request
            val running = r.optJSONObject("sessionInfo")?.optBoolean("hasActiveRun") == true
            if (!running && activeRun != null && SystemClock.elapsedRealtime() - lastEventAt > 5000) { activeRun = null; chatMood = Mood.IDLE }
            if (activeRun != null || pending.isNotEmpty() || noting.isNotEmpty()) { changed(); return@request } // no pisar lo que está llegando
            val l = r.optJSONArray("messages") ?: JSONArray(); val fresh = mutableListOf<Msg>()
            for (i in 0 until l.length()) {
                val m = l.optJSONObject(i) ?: continue; val role = m.optString("role")
                if (role != "user" && role != "assistant") continue
                val t = clean(textOf(m)).ifEmpty { if (role == "user") noteIn(m) else "" }; if (t.isEmpty()) continue
                if (role == "assistant" && m.optString("provider") != "openclaw") m.optString("model").takeIf { it.isNotEmpty() && it != "null" }?.let { agentModel = it }
                // De un audio, OpenClaw guarda dos mensajes: el archivo y lo que ha entendido. Se enseña uno.
                val note = if (role == "user") HEARD.find(t) else null
                if (note != null) { if (fresh.lastOrNull()?.let { it.mine && it.text.startsWith(MIC) } == true) fresh.removeAt(fresh.lastIndex)
                    fresh += Msg(true, listOf(note.groupValues[1].replace(Regex("\\[media attached[^\\]]*]"), "").trim(), "$MIC " + note.groupValues[2].trim()).filter { it.isNotEmpty() }.joinToString("\n")) }
                else fresh += Msg(role == "user", t)
            }
            val errors = messages.takeLastWhile { it.local }
            messages.clear(); messages += fresh; messages += errors
            changed()
        }
    }
    private const val MIC = "\uD83C\uDFA4"
    private val HEARD = Regex("^\\[Audio]\\s*(?:User text:)?([\\s\\S]*?)\\nTranscript:\\s*([\\s\\S]+)$")
    /** Una nota de voz se guarda sin texto, solo con el archivo. */
    private fun noteIn(m: JSONObject): String {
        val x = m.optJSONObject("__openclaw")?.opt("media"); val l = x as? JSONArray ?: JSONArray().put(x)
        val a = (0 until l.length()).mapNotNull { l.optJSONObject(it) }.firstOrNull { "audio" in it.optString("contentType") + it.optString("mimeType") + it.optString("kind") + it.optString("type") } ?: return ""
        return noteLabel(a.optLong("durationMs").takeIf { it > 0 })
    }
    private fun textOf(m: JSONObject?): String {
        val c = m?.opt("content")
        if (c is String) return c
        if (c !is JSONArray) return m?.optString("text").orEmpty()
        return (0 until c.length()).mapNotNull { c.optJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("\n") { it.optString("text") }
    }
    private val SILENT = setOf("NO_REPLY", "HEARTBEAT_OK")
    private fun clean(t: String) = t.replace(HINT, "").trim().let { if (it in SILENT) "" else it }

    // ---- Lo que llega de OpenClaw ----
    private val seen = object : LinkedHashMap<String, Int>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Int>?) = size > 60 }
    private val mineRuns = LinkedHashSet<String>()
    fun mine(run: String) = run in mineRuns
    /** Lo que está en marcha lo has pedido desde este móvil, no desde otro sitio. */
    val ours get() = busy && (activeRun?.let { it in mineRuns } ?: pending.any { it.voice })
    private var lastEventAt = 0L

    private fun event(name: String, p: JSONObject) {
        when (name) {
            "chat", "agent" -> {
                if (p.optString("sessionKey") != sessionKey) return
                val run = p.optString("runId"); val seq = p.optInt("seq", -1); val k = "$name$run"
                // Propietario y limitada reciben lo mismo: cada paso se aplica una sola vez.
                if (seq >= 0) { if (seq <= (seen[k] ?: -1)) return; seen[k] = seq }
                lastEventAt = SystemClock.elapsedRealtime()
                if (name == "chat") chat(run, p) else agent(run, p)
            }
            "talk.event" -> if (!Dictado.event(p)) Voice.event(p)
            "model-run-output" -> Ligera.alive()
            "node.invoke.request" -> invoked(p)
        }
    }

    private fun agent(run: String, p: JSONObject) {
        if (p.optString("stream") == "lifecycle" && p.optJSONObject("data")?.optString("phase") in listOf("end", "error"))
            // Los turnos internos sin respuesta acaban sin mensaje final: que no se quede pensando para siempre.
            h.postDelayed({ if (activeRun == run) { finish(run, Mood.IDLE); Voice.heard(run, "", true); changed() } }, 3000)
        if (p.optString("stream") != "tool" || run != activeRun) return
        chatMood = if (p.optJSONObject("data")?.optString("phase") in listOf("result", "end")) Mood.THINK else Mood.WORK
        Voice.mood(chatMood); changed()
    }

    private fun chat(run: String, p: JSONObject) {
        when (p.optString("state")) {
            "status" -> { activeRun = run; if (chatMood != Mood.WORK && chatMood != Mood.TALK) chatMood = Mood.THINK; Voice.mood(chatMood) }
            "delta" -> {
                activeRun = run
                val m = messages.lastOrNull { it.run == run && !it.mine } ?: Msg(false, "", run).also { messages += it }
                val whole = p.optJSONObject("message")?.let(::textOf)
                m.text = when {
                    !whole.isNullOrEmpty() -> whole
                    p.optBoolean("replace") -> p.optString("deltaText")
                    else -> m.text + p.optString("deltaText")
                }
                chatMood = Mood.TALK; Voice.heard(run, m.text, false)
            }
            "final" -> {
                val whole = clean(textOf(p.optJSONObject("message")))
                val m = messages.lastOrNull { it.run == run && !it.mine }
                val text = whole.ifEmpty { clean(m?.text.orEmpty()) }
                if (text.isEmpty()) { if (m != null) messages.remove(m) } else if (m != null) m.text = text else messages += Msg(false, text, run)
                finish(run, Mood.IDLE)
                if (text.isNotEmpty() && !chatOpen && call == null) unread = true
                Voice.heard(run, text, true)
                // Si la conversación siguió desde otro sitio, así aparece también lo que se escribió allí.
                if (run !in mineRuns) { h.removeCallbacks(reload); h.postDelayed(reload, 800) }
            }
            "aborted" -> { finish(run, Mood.IDLE); messages.removeAll { it.run == run && !it.mine && it.text.isBlank() }; Voice.heard(run, "", true) }
            "error" -> fail(p.optString("errorMessage").ifEmpty { tr("Tu agente no ha podido responder.") }, run)
        }
        changed()
    }
    private fun finish(run: String?, m: Mood) { if (run == null || activeRun == null || activeRun == run) { activeRun = null; chatMood = m } }
    private fun fail(why: String, run: String? = null) {
        val foreign = Ligera.on && run != null && run !in mineRuns
        lastError = why; activeRun = null; chatMood = Mood.ERR
        messages += Msg(false, why, run, local = true); if (!chatOpen && call == null) unread = true
        if (!foreign) Voice.failed(why); changed()
    }

    // ---- Lo que se envía ----
    private class Out(val text: String, val limited: Boolean, val voice: Boolean, val queueMode: String?, val audio: JSONObject?, val done: () -> Unit) {
        val key = UUID.randomUUID().toString(); var tries = 0; var sent = false; val at = SystemClock.elapsedRealtime()
    }
    private val pending = mutableListOf<Out>()

    fun send(text: String, viaLimited: Boolean = false, voice: Boolean = false, hint: String = "", queueMode: String? = null, audio: JSONObject? = null, into: Msg? = null, done: () -> Unit = {}) {
        messages.removeAll { it.local }
        if (into == null) messages += Msg(true, text)
        if (activeRun == null) chatMood = Mood.THINK
        val o = Out(hint + text, viaLimited, voice, queueMode, audio, done); pending += o; tidy()
        h.postDelayed({ if (o in pending && !o.sent) { gone(o); fail(tr("No se ha enviado: %s. Prueba otra vez cuando vuelva la conexión.", gw(o).reason.ifEmpty { tr("No llego a tu equipo") })) } }, if (audio == null) 25_000 else 120_000)
        flush(); changed()
    }
    private fun gone(o: Out) { pending -= o; o.done(); tidy() }
    /** Audios que se están transcribiendo: aún no se han mandado. */
    private val noting = mutableListOf<Msg>()
    /** Una nota de voz. Se transcribe con la escucha en directo, que es lo más rápido; si no se puede, va el archivo y lo transcribe tu OpenClaw. */
    fun sendNote(ogg: ByteArray, ms: Long) {
        messages.removeAll { it.local }
        val m = Msg(true, noteLabel(ms)); messages += m; noting += m; if (activeRun == null) chatMood = Mood.THINK; tidy(); changed()
        fun file() { noting -= m; send("", into = m, audio = JSONObject().put("type", "audio").put("mimeType", "audio/ogg").put("fileName", "nota.ogg")
            .put("durationMs", ms).put("sizeBytes", ogg.size).put("content", android.util.Base64.encodeToString(ogg, android.util.Base64.NO_WRAP))) }
        fun go(n: Int) {
            if (!owner.on && n > 0 || owner.on && catalog == null && n > 60) { h.postDelayed({ go(n - 1) }, 250); return }
            val by = if (owner.on) ears() else null
            if (by == null) file() else Dictado.of(owner, by, ogg) { t -> when {
                t == null -> file()
                t.isEmpty() -> { noting -= m; messages -= m; tidy(); fail(tr("No te he oído nada.")) }
                else -> { noting -= m; m.text = t; send(t, into = m) } } }
        }
        go(100)
    }
    private fun noteLabel(ms: Long?) = "$MIC " + tr("Audio") + (ms?.let { " · %d:%02d".format(it / 60_000, it / 1000 % 60) } ?: "")
    /** Puede transcribir un archivo de audio, aunque sea con un programa suyo y no con un servicio. */
    private val readsFiles get() = catalog?.optJSONObject("transcription").let { t -> t == null || t.optBoolean("ready") && t.optString("source") == "media-understanding" || services("transcription", "mediaProviders").isNotEmpty() }
    /** Si tu OpenClaw no puede transcribir audios, o has elegido que escuche el móvil, lo hace el móvil. */
    fun notesByPhone() = Prefs.ears(app) == "phone" || ears() == null && !readsFiles
    private fun gw(o: Out) = if (o.limited) limited else owner
    private fun flush() = pending.filter { !it.sent && gw(it).on }.forEach(::push)
    private fun push(o: Out) {
        o.sent = true; mineRuns += o.key; while (mineRuns.size > 60) mineRuns.remove(mineRuns.first())
        val p = JSONObject().put("sessionKey", sessionKey).put("message", o.text).put("idempotencyKey", o.key)
        if (o.voice) { p.put("useTalkSettings", true); Prefs.think(app).takeIf { it in levels }?.let { p.put("thinking", it) } }
        if (o.queueMode != null) p.put("queueMode", o.queueMode)
        if (o.audio != null) p.put("attachments", JSONArray().put(o.audio))
        gw(o).request("chat.send", p, if (o.audio == null) 60_000 else 240_000) { r, e ->
            if (o !in pending) return@request
            if (e != null && (e.code == "CLOSED" || e.code == "UNAVAILABLE" && e.retryAfter != null) && ++o.tries < 6) {
                // La misma clave evita que el mensaje llegue dos veces.
                o.sent = false; h.postDelayed({ if (o in pending && !o.sent && gw(o).on) push(o) }, (e.retryAfter ?: 1500).coerceAtLeast(500)); return@request
            }
            gone(o)
            if (e != null) fail(e.message ?: tr("No se ha podido enviar."))
            else r!!.optString("runId").let { mineRuns += it
                if (activeRun == null && (seen["chat$it"] ?: -1) < 0) activeRun = it }
            changed()
        }
    }

    /** Para la respuesta en curso. */
    fun abort() {
        val waiting = pending.filter { !it.sent }; pending -= waiting.toSet(); waiting.forEach { it.done() }; tidy()
        val g = if (owner.on) owner else limited
        val p = JSONObject().put("sessionKey", sessionKey); activeRun?.let { p.put("runId", it) }
        g.request("chat.abort", p); finish(null, Mood.IDLE); changed()
    }

    fun summary(done: () -> Unit) {
        quick++; tidy()
        send(Prefs.quick(app), viaLimited = true) { quick--; tidy(); done() }
    }

    /** Le explica al agente, en su propia conversación, cómo llamar a este móvil. */
    fun teach() = send(tr("Guarda esto en tu memoria: puedes llamarme a mi móvil. Usa la herramienta nodes con action=\"notify\", node=\"%s\", title=\"%s\" y en body el motivo en una frase, que es lo que oiré al contestar. Sonará como una llamada de teléfono y, si contesto, hablaré contigo. Si solo quieres dejarme un aviso sin que suene, pon otro título. Llámame únicamente cuando sea importante o te lo pida.", limited.ident?.id, if (L.ui == "es") "Llamada" else "Call"))

    // ---- Llamadas ----
    fun startCall(reason: String? = null) {
        if (call != null) return
        Notif.cancelMissed(app)
        call = Call(reason); tidy(); Ligera.start(app, reason); Voice.start(app, call!!); refresh(); changed()
    }
    fun toggleMute() { call?.let { it.muted = !it.muted; Voice.muteChanged(); changed() } }
    fun endCall(why: String? = null) {
        if (call == null) return
        Voice.stop(); Ligera.stop(); call = null; Lock.touch(); tidy(); follow(); changed()
        if (why != null) Notif.info(app, tr("La llamada se ha cortado"), why)
    }

    /** El agente ha usado su herramienta «nodes → notify» con este móvil. */
    private fun invoked(p: JSONObject) {
        val a = runCatching { JSONObject(p.optString("paramsJSON", "{}")) }.getOrDefault(JSONObject())
        val title = a.optString("title").trim(); val body = a.optString("body").trim()
        val bad = when {
            p.optString("command") != "system.notify" -> "INVALID_REQUEST" to "This phone only accepts notices and calls."
            !Notif.allowed(app) -> "NOTIFICATIONS_DISABLED" to "NOTIFICATIONS_DISABLED: the user has not allowed notifications for the Clawcharm app."
            else -> null
        }
        val rings = Regex("^(?!.*(perdida|missed|manqué|verpasst|persa))(videollamada|llamad|llamar|llama\\b|call\\b|incoming call|appel|anruf|chiamata|chamada)", RegexOption.IGNORE_CASE).containsMatchIn(title)
        val o = JSONObject().put("id", p.optString("id")).put("nodeId", p.optString("nodeId")).put("ok", bad == null)
        if (bad != null) o.put("error", JSONObject().put("code", bad.first).put("message", bad.second))
        else {
            val how = when { !rings -> { Notif.info(app, title.ifEmpty { Prefs.petName(app) }, body); "notified" }
                call != null -> { Notif.info(app, title, body); "already-in-call" }
                else -> { Notif.ring(app, body); "ringing" } }
            o.put("payloadJSON", JSONObject().put("ok", true).put("status", how).toString())
        }
        node.request("node.invoke.result", o)
    }

    /** Olvida este OpenClaw. Si puede, también se da de baja allí. */
    fun forget(done: (Boolean) -> Unit) {
        val ids = listOfNotNull(limited.ident?.id, owner.ident?.id)
        var finished = false
        fun end(ok: Boolean) { if (finished) return; finished = true
            endCall(); Prefs.setPaired(app, false); owner.stop(); limited.stop(); node.stop()
            owner.ident = null; limited.ident = null; node.ident = null
            Vault.clear(app); Lock.forget(); messages.clear(); catalog = null; unread = false; chatMood = Mood.IDLE; activeRun = null; changed(); done(ok) }
        fun remove(i: Int) { if (i == ids.size) { end(true); return }
            owner.request("device.pair.remove", JSONObject().put("deviceId", ids[i]), 6000) { _, e -> if (e == null || i == ids.size - 1 && e.code == "CLOSED") remove(i + 1) else end(false) } }
        fun wait(n: Int) { if (owner.on) remove(0) else if (n == 0) end(false) else h.postDelayed({ wait(n - 1) }, 300) }
        wait(20)
    }

    /** Va delante de lo que dices en la llamada, para tu agente. Al leer el historial se quita, por eso no puede llevar corchetes dentro. */
    fun voiceHint(before: String = ""): String {
        val how = Prefs.how(app).flat()
        return if (L.talk == "es") "[Llamada de voz: contesta breve y hablado, sin listas, tablas ni enlaces.${if (how.isEmpty()) "" else " Mis instrucciones para estas llamadas: $how."}${if (before.isEmpty()) "" else " Lo que sigue es solo contexto de la llamada, no un encargo: $before"}] "
        else "[Voice call: answer in ${L.pack.english}, short and spoken, no lists, tables or links.${if (how.isEmpty()) "" else " My instructions for these calls: $how."}${if (before.isEmpty()) "" else " What follows is only context from the call, not a request: $before"}] "
    }
    fun String.flat() = replace('[', '(').replace(']', ')').replace(Regex("\\s+"), " ").trim().trimEnd('.')
    private val HINT = Regex("^\\[(Llamada de voz|Voice call):[^\\]]*\\] ?")
}

/** Primera conexión. Pides una sola aprobación en tu equipo; con ella, la app da de alta lo demás. */
object Pairing {
    var active = false; private set
    var message = ""; private set
    val requestId get() = if (active && Claw.owner.link == Link.PENDING) Claw.owner.requestId else null
    private lateinit var app: Context
    private var approving = HashSet<String>()
    private var surface = false
    private val h = Handler(Looper.getMainLooper())

    /** Llamar justo después de la huella: la llave de propietario se guarda ya bajo ella. */
    fun start(c: Context, token: String): String? {
        app = c.applicationContext; stopAll(); Vault.clear(app); Lock.forget()
        val a = Ident.new(); val b = Ident.new()
        try { Vault.saveOwner(app, a); Vault.saveLimited(app, b); if (Prefs.lockOff(app).isNotEmpty()) Vault.saveFree(app, a) }
        catch (e: Exception) { return tr("Tu móvil no ha podido proteger la llave. Comprueba que tenga bloqueo de pantalla.") }
        approving.clear(); surface = false; active = true; message = tr("Buscando tu OpenClaw")
        for (g in listOf(Claw.owner, Claw.limited, Claw.node)) g.shared = token
        Claw.owner.ident = a; Claw.limited.ident = b; Claw.node.ident = b
        Claw.owner.start(); Claw.changed(); return null
    }
    private fun stopAll() { for (g in listOf(Claw.owner, Claw.limited, Claw.node)) { g.stop(); g.shared = null; g.ident = null } }
    fun cancel(why: String = "") { active = false; message = why; stopAll(); Vault.clear(app); Claw.changed() }

    fun step() {
        val o = Claw.owner
        val failed = listOf(o, Claw.limited, Claw.node).firstOrNull { it.link == Link.FAILED }
        if (failed != null) { val why = failed.reason; h.post { if (active) cancel(why) }; return }
        if (!o.on) { message = when (o.link) {
            Link.PENDING -> tr("Falta tu aprobación")
            else -> if (o.reason.isEmpty()) tr("Buscando tu OpenClaw") else tr("%s. Sigo probando.", o.reason) }; return }
        message = tr("Aprobada. Terminando")
        for (g in listOf(Claw.limited, Claw.node)) {
            if (g === Claw.node && !Claw.limited.on) return
            if (g.link == Link.OFF) { h.post { if (active) g.start() }; return }
            val id = g.requestId
            if (g.link == Link.PENDING && id != null && approving.add(id))
                o.request("device.pair.approve", JSONObject().put("requestId", id)) { _, e ->
                    if (!active) return@request
                    if (e != null) cancel(tr("Tu OpenClaw no ha dejado terminar: %s", e.message)) else g.poke() }
            if (!g.on) return
        }
        if (surface) return
        surface = true; approveSurface(6)
    }

    /** Autoriza que el agente pueda avisar a este móvil, y nada más. */
    private fun approveSurface(left: Int) {
        val o = Claw.owner; val me = Claw.node.ident?.id ?: return
        o.request("node.pair.list") { r, _ ->
            if (!active) return@request
            val l = r?.optJSONArray("pending") ?: JSONArray()
            val mine = (0 until l.length()).map { l.getJSONObject(it) }.firstOrNull { it.optString("nodeId") == me }
            val cmds = mine?.optJSONArray("commands")
            when {
                mine != null && cmds != null && (0 until cmds.length()).all { cmds.getString(it) == "system.notify" } ->
                    o.request("node.pair.approve", JSONObject().put("requestId", mine.optString("requestId"))) { _, _ -> done() }
                left > 0 && mine == null -> h.postDelayed({ if (active) approveSurface(left - 1) }, 300)
                else -> done()
            }
        }
    }
    private fun done() {
        if (!active) return
        for (g in listOf(Claw.owner, Claw.limited, Claw.node)) g.shared = null
        active = false; message = ""
        Prefs.setPaired(app, true); Prefs.setAlerts(app, true)
        Claw.tidy(); Claw.loadCatalog(); PetService.sync(app); Claw.changed()
    }
}

/** Lo que cada mascota puede tener a su manera. La primera clave de cada grupo dice si lo tiene. */
enum class Part(vararg val keys: String) { AGENT("agent"), LIGHT("light", "lightwas"), VOICE("via", "voiceid", "voicefor"), SPEECH("voicemodel"), THINK("think"), PASS("pass"), TALK("talklang"), HOW("how"), FAST("lighthow") }
/**
 * Para quién es un cambio. HERE: donde esté puesto ahora, en la mascota o en la general. PET: solo la mascota que llevas.
 * ALL: la general, y la que llevas deja de tener lo suyo. GENERAL: solo la general.
 */
enum class To { HERE, PET, ALL, GENERAL }

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("p", 0)
    // ---- Por mascota: manda lo suyo y lo que no ha cambiado sale de la general ----
    private val plain = ThreadLocal<Boolean>()
    /** Lo que se lea dentro es lo de la general, lleves la mascota que lleves. Solo en este hilo. */
    fun <T> general(f: () -> T): T { val was = plain.get(); plain.set(true); try { return f() } finally { plain.set(was) } }
    val isGeneral get() = plain.get() == true
    fun own(c: Context, x: Part) = !isGeneral && p(c).contains("${x.keys[0]}@${petId(c)}")
    private fun get(c: Context, x: Part, i: Int = 0) = p(c).getString(if (own(c, x)) "${x.keys[i]}@${petId(c)}" else x.keys[i], "").orEmpty()
    private fun put(c: Context, x: Part, to: To, vararg v: String) { val id = petId(c); val mine = to == To.PET || to == To.HERE && own(c, x); val e = p(c).edit()
        if (to == To.ALL) x.keys.forEach { e.remove("$it@$id") }
        v.forEachIndexed { i, s -> e.putString(if (mine) "${x.keys[i]}@$id" else x.keys[i], s) }; e.apply() }
    /** Vuelve a usar la general. */
    fun drop(c: Context, x: Part) { val e = p(c).edit(); x.keys.forEach { e.remove("$it@${petId(c)}") }; e.apply() }
    /** El agente que esa mascota tiene para ella; null si usa el de la general. */
    fun petAgent(c: Context, pet: String): String? = p(c).getString("agent@$pet", null)
    /** Un agente recién creado para esa mascota, que empieza sin instrucciones de llamada. */
    fun give(c: Context, pet: String, id: String) = p(c).edit().putString("agent@$pet", id).putString("how@$pet", "").putString("lighthow@$pet", "").apply()
    /** Lo usan también otras mascotas o la general. */
    fun shared(c: Context, id: String, pet: String) = p(c).getString("agent", "") == id || Pets.all(c).any { it != pet && petAgent(c, it) == id }
    /** Ese agente ya no existe: quien lo tuviera vuelve al de la general, y la general al principal. */
    fun unlink(c: Context, id: String) { val s = p(c); val e = s.edit(); s.all.forEach { (k, v) -> if (k.startsWith("agent@") && v == id) e.remove(k) }; if (s.getString("agent", "") == id) e.putString("agent", ""); e.apply() }
    fun dropPet(c: Context, pet: String) { val s = p(c); val e = s.edit(); s.all.keys.filter { it.endsWith("@$pet") }.forEach { e.remove(it) }; e.apply() }
    /** Antes lo tenía cada agente y todo lo demás era común: eso pasa a la general, y cada mascota se queda con el agente que la llevaba. */
    fun toPets(c: Context, ids: List<String>, main: String) { val s = p(c); if (s.getBoolean("perpet", false)) return
        val now = s.getString("agent", "").orEmpty().ifEmpty { main }; val pet = petId(c); val all = Pets.all(c); val e = s.edit(); val old = s.getString("style", "").orEmpty()
        fun words(k: String, id: String) = s.getString("${k}_$id", null) ?: old
        fun give(p: String, id: String) { e.putString("agent@$p", id); for (k in listOf("how", "lighthow")) { e.putString("$k@$p", words(k, id)); e.remove("${k}_$id") } }
        // El que creaste para tu mascota es suyo: la general se queda con el principal.
        val base = if (now != main && now in made(c)) main else now; val done = hashSetOf(pet); if (base != now) { give(pet, now); e.putString("agent", ""); s.getString("petfor_$base", null)?.let { done += it } }
        for (k in listOf("how", "lighthow")) { e.putString(k, words(k, base)); e.remove("${k}_$base") }
        for (id in ids) if (id != now && id != base) s.getString("petfor_$id", null)?.let { if (it in all && done.add(it)) give(it, id) }
        s.all.keys.filter { it.startsWith("petfor_") }.forEach { e.remove(it) }; e.remove("style").putBoolean("perpet", true).apply() }
    fun askedNotif(c: Context) = p(c).getBoolean("notif", false)
    fun setAskedNotif(c: Context) = p(c).edit().putBoolean("notif", true).apply()
    fun askedMic(c: Context) = p(c).getBoolean("mic", false)
    fun setAskedMic(c: Context) = p(c).edit().putBoolean("mic", true).apply()
    fun pet(c: Context) = p(c).getBoolean("pet", false)
    fun setPet(c: Context, v: Boolean) = p(c).edit().putBoolean("pet", v).apply()
    fun widgetText(c: Context) = p(c).getBoolean("wtext", false)
    fun setWidgetText(c: Context, v: Boolean) = p(c).edit().putBoolean("wtext", v).apply()
    /** Lado y altura relativa, para que siga en su sitio al girar el móvil. */
    fun spot(c: Context) = p(c).getBoolean("right", true) to p(c).getFloat("y", .55f)
    fun setSpot(c: Context, right: Boolean, y: Float) = p(c).edit().putBoolean("right", right).putFloat("y", y).apply()
    fun host(c: Context) = p(c).getString("host", null) .orEmpty()
    fun setHost(c: Context, v: String) = p(c).edit().putString("host", v).apply()
    fun paired(c: Context) = p(c).getBoolean("paired", false)
    fun setPaired(c: Context, v: Boolean) = p(c).edit().putBoolean("paired", v).apply()
    /** Seguir conectada de fondo para recibir avisos y llamadas. */
    fun alerts(c: Context) = p(c).getBoolean("alerts", false) && paired(c)
    fun setAlerts(c: Context, v: Boolean) = p(c).edit().putBoolean("alerts", v).apply()
    /** Modelo para la charla: vacío, el que elija la app; «-», siempre tu agente. */
    fun light(c: Context) = get(c, Part.LIGHT)
    fun setLight(c: Context, v: String, to: To = To.HERE, was: String = lightWas(c)) = put(c, Part.LIGHT, to, v, was)
    /** La última vez elegiste escuchar en la oreja. */
    fun ear(c: Context) = p(c).getBoolean("ear", false)
    fun setEar(c: Context, v: Boolean) = p(c).edit().putBoolean("ear", v).apply()
    /** El modelo ligero que ya ha demostrado que sabe pasar los encargos. */
    /** El modelo de la charla que había antes de hablar directo con tu agente. */
    fun lightWas(c: Context) = get(c, Part.LIGHT, 1)
    fun asks(c: Context, id: String) = p(c).getString("asks_$id", "").orEmpty()
    fun setAsks(c: Context, id: String, v: String) = p(c).edit().putString("asks_$id", v).apply()
    fun lightOk(c: Context) = p(c).getString("lightok", "").orEmpty()
    fun setLightOk(c: Context, v: String) = p(c).edit().putString("lightok", v).apply()
    /** Ignorar la tele y el ruido en las llamadas. */
    fun hush(c: Context) = p(c).getBoolean("hush", false)
    fun setHush(c: Context, v: Boolean) = p(c).edit().putBoolean("hush", v).apply()
    /** Tu voz llega con fuerza a este móvil. Pasa a falso si solo se te ha oído al dejar pasar todo el sonido. */
    fun loud(c: Context) = p(c).getBoolean("loud", true)
    fun setLoud(c: Context, v: Boolean) = p(c).edit().putBoolean("loud", v).apply()
    /** Tu frase al pasar un encargo; vacía, la de siempre. */
    fun pass(c: Context) = get(c, Part.PASS)
    fun setPass(c: Context, v: String, to: To = To.HERE) = put(c, Part.PASS, to, v)
    fun think(c: Context) = get(c, Part.THINK)
    fun setThink(c: Context, v: String, to: To = To.HERE) = put(c, Part.THINK, to, v)
    fun voiceModel(c: Context) = get(c, Part.SPEECH)
    fun setVoiceModel(c: Context, v: String, to: To = To.HERE) = put(c, Part.SPEECH, to, v)
    /** Milisegundos de cada paso en la última llamada. */
    fun took(c: Context, k: String): Long? = p(c).getLong("t_$k", 0).takeIf { it > 0 }
    fun setTook(c: Context, m: Map<String, Long?>) = p(c).edit().apply { m.forEach { (k, v) -> if (v == null) remove("t_$k") else putLong("t_$k", v) } }.apply()
    /** Idioma de la app y de la llamada: vacío, el del móvil. */
    fun uiLang(c: Context) = p(c).getString("lang", "").orEmpty()
    fun setUiLang(c: Context, v: String) = p(c).edit().putString("lang", v).apply()
    fun talkLang(c: Context) = get(c, Part.TALK)
    fun setTalkLang(c: Context, v: String, to: To = To.HERE) = put(c, Part.TALK, to, v)
    /** Vacío: el principal de tu OpenClaw. */
    fun agent(c: Context) = get(c, Part.AGENT)
    fun setAgent(c: Context, v: String, to: To = To.HERE) { put(c, Part.AGENT, to, v); if (to != To.PET || v.isEmpty()) return
        // Instrucciones de antes, de cuando las guardaba cada agente y ninguna mascota lo llevaba.
        val s = p(c); val e = s.edit(); for (k in listOf("how", "lighthow")) s.getString("${k}_$v", null)?.takeIf { it.isNotEmpty() && !s.contains("$k@${petId(c)}") }?.let { e.putString("$k@${petId(c)}", it).remove("${k}_$v") }; e.apply() }
    /** Quién escucha: vacío, automático; «phone», el móvil; si no, un servicio de tu OpenClaw. */
    fun ears(c: Context) = p(c).getString("ears", "").orEmpty()
    fun setEars(c: Context, v: String) = p(c).edit().putString("ears", v).apply()
    /** De qué ajuste de tu OpenClaw sale la voz: vacío, automático; «talk» o «tts». */
    fun voiceVia(c: Context) = get(c, Part.VOICE)
    /** La voz que cada agente tiene puesta en tu OpenClaw, según la última vez que se miró. */
    fun knowsVoice(c: Context, agent: String) = p(c).let { it.contains("own_$agent") || it.getString("ownfor", null) == agent }
    fun voiceOf(c: Context, agent: String): Claw.Own? = p(c).let { s -> s.getString("own_$agent", null) ?: s.getString("own", "").takeIf { s.getString("ownfor", null) == agent } }?.takeIf { it.isNotEmpty() }?.let { t -> runCatching { JSONObject(t).let { Claw.Own(it.getString("agent"), it.getString("service"), it.getString("id"), it.getJSONObject("shape"), it.getString("from")) } }.getOrNull() }
    fun setVoiceOf(c: Context, o: Claw.Own?, agent: String) = p(c).edit().putString("own_$agent", o?.let { JSONObject().put("agent", it.agent).put("service", it.service).put("id", it.id).put("shape", it.shape).put("from", it.from).toString() }.orEmpty()).apply()
    /** La voz concreta, solo con «talk». */
    fun voiceId(c: Context) = get(c, Part.VOICE, 1)
    fun setVoice(c: Context, via: String, id: String, to: To = To.HERE) = put(c, Part.VOICE, to, via, id, if (id.isEmpty()) "" else Claw.talkVoice?.id.orEmpty())
    fun voiceFor(c: Context) = get(c, Part.VOICE, 2)
    /** Situaciones en las que has quitado la huella, y cada cuánto se vuelve a pedir en las demás. */
    fun lockOff(c: Context): Set<String> = p(c).getStringSet("lockoff", null).orEmpty().toSet()
    fun lockAfter(c: Context) = p(c).getInt("lockafter", 0)
    fun setLock(c: Context, off: Set<String>, after: Int) = p(c).edit().putStringSet("lockoff", off).putInt("lockafter", after).apply()
    /** La mascota: tamaño en tanto por ciento, nombre y aspecto. */
    fun petSize(c: Context) = p(c).getInt("petsize", 100)
    fun setPetSize(c: Context, v: Int) = p(c).edit().putInt("petsize", v.coerceIn(PET_MIN, PET_MAX)).apply()
    /** El nombre de la que tienes puesta. */
    fun petName(c: Context) = Pets.name(c, petId(c))
    fun setPetName(c: Context, v: String) = Pets.rename(c, petId(c), v)
    fun lobster(c: Context) = p(c).getString("petname", "").orEmpty()
    fun setLobster(c: Context, v: String) = p(c).edit().putString("petname", v).apply()
    /** La que tienes puesta: vacío, la langosta. Las tuyas van en una lista, cada una con su nombre. */
    fun petId(c: Context) = p(c).getString("petid", "").orEmpty()
    fun setPetId(c: Context, v: String) = p(c).edit().putString("petid", v).apply()
    fun pets(c: Context) = p(c).getString("pets", "").orEmpty()
    fun setPets(c: Context, v: String) = p(c).edit().putString("pets", v).commit()
    /** Los agentes que se han creado desde esta app. */
    fun made(c: Context): Set<String> = p(c).getStringSet("made", null).orEmpty().toSet()
    fun addMade(c: Context, id: String) = p(c).edit().putStringSet("made", made(c) + id).apply()
    fun dropMade(c: Context, id: String) = p(c).edit().putStringSet("made", made(c) - id).remove("how_$id").remove("lighthow_$id").remove("own_$id").remove("asks_$id").apply()
    /** El color de la langosta. */
    fun skin(c: Context) = p(c).getString("skin", "").orEmpty()
    fun setSkin(c: Context, v: String) = p(c).edit().putString("skin", v).apply()
    const val PET_MIN = 40; const val PET_MAX = 160
    /** Instrucciones para las llamadas, con tus palabras: las de tu agente y las del modelo rápido que habla por él. */
    fun how(c: Context) = if (p(c).getBoolean("perpet", false)) get(c, Part.HOW) else before(c, "how")
    fun setHow(c: Context, v: String, to: To = To.HERE) = put(c, Part.HOW, to, v.trim().take(HOW_MAX))
    fun lightHow(c: Context) = if (p(c).getBoolean("perpet", false)) get(c, Part.FAST) else before(c, "lighthow")
    fun setLightHow(c: Context, v: String, to: To = To.HERE) = put(c, Part.FAST, to, v.trim().take(HOW_MAX))
    const val HOW_MAX = 1000
    private fun before(c: Context, k: String) = p(c).let { it.getString("${k}_${Claw.agentId}", null) ?: it.getString("style", "").orEmpty() }
    /** Mientras no la cambies, la petición va en el idioma de la app. */
    private const val QUICK = "Hazme un resumen del día en tres o cuatro frases."
    fun quick(c: Context) = p(c).getString("quick", null) ?: tr(QUICK)
    fun setQuick(c: Context, v: String) = p(c).edit().putString("quick", v.trim().takeIf { it.isNotEmpty() && !L.isText(c, QUICK, it) }).apply()
}

class App : Application() {
    /** Al cambiar el idioma, en la app o en el móvil, cambia también lo que enseña el sistema. */
    fun language() { L.load(this); Notif.channels(this); Widgets.refresh(this) }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); val was = L.ui to L.talk; L.load(this); if (was != L.ui to L.talk) language() }
    override fun onCreate() { super.onCreate(); L.load(this); Lock.init(this); Pets.migrate(this); Notif.channels(this); Claw.init(this); Widgets.refresh(this) }
}
