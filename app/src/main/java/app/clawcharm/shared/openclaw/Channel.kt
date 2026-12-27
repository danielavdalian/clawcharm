package app.clawcharm.shared.openclaw

import app.clawcharm.shared.language.tr
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/**
 * El canal de la app en tu OpenClaw. Con él, tu agente sabe que le escribes tú y desde aquí, y puede mandarte botones.
 * Lo pone el complemento «clawcharm», que se instala en tu equipo. Sin él, la app escribe como lo haría la web.
 */
class Channel(
    private val saved: LinkSettings, private val net: Wires, private val timer: Timer,
    /** Lo que pide el botón Resumen. */
    private val summary: () -> String,
    /** El nombre de la conexión sin huella de este móvil. */
    private val companion: () -> String?,
    /** Se empieza o se deja de hablar por él: la conversación es otra. */
    private val moved: () -> Unit,
    private val changed: () -> Unit,
) {
    /** [MISSING]: tu OpenClaw no lo tiene. [OFFERED]: lo tiene, pero este móvil no está apuntado. */
    enum class State { UNKNOWN, MISSING, OFFERED, READY }
    var state = State.UNKNOWN; private set(v) { if (field != v) { field = v; changed() } }

    /** Se habla por él. Se recuerda de una vez para otra: así el chat se abre en su sitio antes de preguntar nada. */
    val on get() = saved.channel().isNotEmpty()
    /** La conversación con ese agente; vacío, el principal. */
    fun key(agent: String) = saved.channel().replace(AGENT, agent.ifEmpty { saved.channelAgent() })
    /** El texto que pedirá la conexión sin huella: no lo manda ella, lo guarda antes en tu OpenClaw la de propietario. */
    var kept = ""; private set
    /** Lo que admite al adjuntar archivos, tal como lo cuenta, o null si es de antes de que pudiera. */
    var uploads: JSONObject? = null; private set
    /** La herramienta con la que tu agente puede llamarte, o vacío si es de antes de que la hubiera. */
    var caller = ""; private set
    /** Se está apuntando este móvil. */
    var busy = false; private set(v) { field = v; changed() }

    // ---- ¿Está? ----
    /** Cada conexión nueva empieza de cero: lo que respondiera una pregunta anterior ya no vale. */
    private val turns = HashMap<Boolean, Int>()
    /** Tu OpenClaw no deja entrar a la conexión sin huella: la próxima vez que se abra la de propietario, la vuelve a apuntar. */
    private var out = false

    /** Hay conexión nueva: mira si está y si este móvil puede usarlo. Al arrancar, OpenClaw tarda en tenerlo: durante un minuto se le vuelve a preguntar. */
    fun linked(g: Wire, owner: Boolean) { val t = (turns[owner] ?: 0) + 1; turns[owner] = t; ask(g, owner, t, timer.now + STARTING, 3000) }
    /** Una sola pregunta: OpenClaw ya está en marcha. [look]: al volver a la app, por si lo acabas de instalar. [lost]: ha contestado que no conoce el canal; [then], cuando ya se sabe. */
    fun look() { if (state == State.MISSING && net.limited.on) lost(net.limited, false) }
    fun lost(g: Wire, owner: Boolean, then: () -> Unit = {}) { val t = (turns[owner] ?: 0) + 1; turns[owner] = t; ask(g, owner, t, timer.now, 0, then) }
    private fun ask(g: Wire, owner: Boolean, t: Int, end: Long, wait: Long, then: () -> Unit = {}) {
        g.request(WHO) { r, e ->
            when {
                turns[owner] != t || e?.code == "CLOSED" -> {}
                r != null -> seen(r, owner)
                timer.now < end || starting(e) -> timer.after(wait.coerceAtLeast(3000)) { if (turns[owner] == t && g.on) ask(g, owner, t, end, 8000) }
                unknown(e) -> { state = State.MISSING; leave() }
            }
            then()
        }
    }
    private fun seen(r: JSONObject, owner: Boolean) {
        kept = r.optString("summary"); uploads = r.optJSONObject("uploads"); caller = r.optString("tool"); if (busy) return
        if (!owner) { out = r.optString("role") != "summary"; state = if (on && !out) State.READY else State.OFFERED; return }
        if (!ready(r)) { state = State.OFFERED; return leave() }
        use(r); if (out || kept != text()) save { _, _ -> }
    }
    private fun ready(r: JSONObject) = r.optString("role") == "owner" && r.optBoolean("owner") && AGENT in r.optString("session")
    private fun use(r: JSONObject) { val was = key(""); saved.setChannel(r.optString("session"), r.optString("agent")); state = State.READY; if (was != key("")) moved() }
    private fun leave() { if (on) { saved.setChannel("", ""); moved() } }

    // ---- Alta y baja ----
    private fun text() = summary().trim().trimStart('/').trim().take(2000)
    private fun me() = JSONObject().apply { companion()?.let { put("companion", it) } }
    private fun save(cb: Reply) = net.owner.request("clawcharm.enrol", me().apply { text().let { if (it.isNotEmpty()) put("summary", it) } }) { r, e -> if (r != null) { kept = text(); out = false }; cb(r, e) }

    /**
     * Apunta este móvil: solo puede la conexión de propietario, abierta tras tu huella. La otra solo podrá leer y pedir el resumen.
     * Tu OpenClaw tarda unos segundos en aplicarlo. [done]: null si ya está, o por qué no.
     */
    fun enrol(done: (String?) -> Unit) {
        if (busy) return
        busy = true; val end = timer.now + ENROL; var wait = 1000L
        fun over(why: String?) { busy = false; done(why) }
        fun check() {
            net.owner.request(WHO) { r, e ->
                // Cada vez más despacio: OpenClaw espera a un momento sin peticiones para aplicarlo.
                fun later() { timer.after(wait) { check() }; wait = (wait * 3 / 2).coerceAtMost(3000) }
                fun again() = if (e?.code == "CLOSED") over(e.message) else if (timer.now >= end) over(tr("Tarda más de lo normal en aplicarlo. Prueba otra vez en un minuto.")) else later()
                if (r == null || !ready(r)) again()
                else if (!net.limited.on) { use(r); over(null) }
                else net.limited.request(WHO) { l, _ -> if (l?.optString("role") == "summary") { use(r); over(null) } else again() }
            }
        }
        save { r, e -> if (r == null) over(e?.message.orEmpty()) else check() }
    }
    // ---- Conversación nueva ----
    /** Cuándo empieza una nueva, o null si aún no se sabe. A la conexión sin huella OpenClaw no se lo dice: le enseña la configuración sin esto, como si no hubiera nada puesto. */
    var renewal: Renewal? = null; private set
    /** Se está cambiando. */
    var renewing = false; private set(v) { field = v; changed() }
    /** La configuración de tu OpenClaw, leída por la conexión de propietario para esto o para otra cosa. */
    fun know(cfg: JSONObject) { val r = Renewal.read(cfg); if (r != renewal) { renewal = r; changed() } }
    /** [done]: lo que hace falta para cambiarla sin pisar a nadie, o por qué no se ha podido leer. */
    private fun config(done: (String?, GwError?) -> Unit) = net.owner.request("config.get") { r, e -> val c = r?.config(); if (c != null) know(c); done(if (c != null) r.optString("hash") else null, e) }
    fun readRenewal(done: () -> Unit) = config { _, _ -> done() }
    /** Solo se llama si lo has elegido, con la conexión de propietario abierta. [done]: null si ya está, o por qué no. */
    fun renew(to: Renewal, done: (String?) -> Unit) {
        if (renewing) return
        renewing = true
        fun over(why: String?) { renewing = false; done(why) }
        // La respuesta puede perderse con el cambio hecho: antes de decir nada, se mira.
        fun check(before: String, left: Int, e: GwError?, again: () -> Unit) { config { hash, _ -> when {
            hash != null && renewal == to -> over(null)
            hash != null && hash != before && e != null -> again()
            left > 0 && (hash == null || e == null) -> timer.after(2000) { check(before, left - 1, e, again) }
            // Sin poder mirarlo, no se da por bueno lo de antes.
            else -> { if (hash == null) renewal = null; over(e?.message.orEmpty()) }
        } } }
        fun go(tries: Int) { config { hash, e -> when {
            hash == null -> over(e?.message.orEmpty())
            renewal == to -> over(null)
            else -> net.owner.request("config.patch", JSONObject().put("raw", to.patch().toString()).put("baseHash", hash), 120_000) { _, x ->
                // Alguien ha cambiado la configuración a la vez: se lee otra vez y se repite, una sola vez.
                check(hash, 5, x) { if (tries > 0) go(tries - 1) else over(x?.message.orEmpty()) } }
        } } }
        go(1)
    }

    /** Has cambiado lo que pide el botón Resumen. */
    fun saveSummary(done: (String?) -> Unit) = save { r, e -> done(if (r != null) null else e?.message.orEmpty()) }
    /** Este móvil se va: el canal deja de aceptarlo. Si no se puede, se sigue igual, porque después se da de baja el móvil entero. */
    fun forget(then: () -> Unit) { if (net.owner.has("clawcharm.forget")) net.owner.request("clawcharm.forget", me(), 8000) { _, _ -> then() } else then() }
    /** Otro OpenClaw, o ninguno. */
    fun reset() { turns.keys.toList().forEach { turns[it] = turns.getValue(it) + 1 }; saved.setChannel("", ""); kept = ""; uploads = null; out = false; renewal = null; state = State.UNKNOWN }

    companion object {
        const val WHO = "clawcharm.who"
        private const val AGENT = "{agent}"
        private const val STARTING = 60_000L; private const val ENROL = 60_000L
        /** Tu OpenClaw no conoce ese método. A la conexión sin huella se lo dice de otra forma: que le falta permiso para algo que no sabe qué es. */
        fun unknown(e: GwError?) = e?.message.orEmpty().let { it.startsWith("unknown method") || it.startsWith("missing scope: operator.admin") }
        /** Tu OpenClaw aún está arrancando y no ha cargado sus complementos. Las versiones de antes de la 2026.12.17 contestaban como si no lo conocieran. */
        fun starting(e: GwError?) = e?.code == "UNAVAILABLE" && e.details?.optString("reason").orEmpty().startsWith("startup")
        /** Es una conversación del canal. En ella solo se escribe con sus métodos, nunca como la web. */
        fun owns(key: String) = ":clawcharm:direct:" in key
        /** La rama de una llamada. En ella se habla como la web: el complemento solo la prepara y pide el resumen. */
        fun isCall(key: String) = ":clawcharm:call:" in key
        fun call(agent: String, id: String) = "agent:$agent:clawcharm:call:$id"
    }
}
