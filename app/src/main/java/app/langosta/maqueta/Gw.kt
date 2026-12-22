package app.langosta.maqueta

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

enum class Link { OFF, CONNECTING, ON, PENDING, FAILED }

class GwError(val code: String, message: String, val details: JSONObject?, val retryAfter: Long?) : Exception(message) {
    val detail get() = details?.optString("code").orEmpty()
}
typealias Reply = (JSONObject?, GwError?) -> Unit

/** Una conexión con el Gateway: una identidad, un papel y sus permisos. Todo su estado vive en el hilo principal. */
class Gw(
    private val app: Context, private val slot: String, private val role: String, private val scopes: List<String>,
    private val caps: List<String> = emptyList(), private val commands: List<String> = emptyList(),
    private val onState: (Gw) -> Unit, private val onEvent: (String, JSONObject) -> Unit,
) {
    var ident: Ident? = null
    /** Clave general del Gateway. Solo se rellena mientras se empareja y no se guarda. */
    var shared: String? = null
    var link = Link.OFF; private set
    var error: GwError? = null; private set
    var reason = ""; private set
    var hello: JSONObject? = null; private set
    var requestId: String? = null; private set
    val on get() = link == Link.ON

    private val h = Handler(Looper.getMainLooper())
    private var ws: Ws? = null
    private var gen = 0
    private var fails = 0
    private var wanted = false
    private var seq = 0
    private var lastRx = 0L
    private class Wait(val cb: Reply, val timeout: Runnable, val method: String)
    private val waits = HashMap<String, Wait>()
    private val retry = Runnable { dial() }

    fun start() { if (wanted && link != Link.FAILED) return; wanted = true; fails = 0; dial() }
    fun stop() { wanted = false; h.removeCallbacks(retry); drop(tr("Desconectado")); set(Link.OFF) }
    /** Vuelve a intentarlo ya, o sustituye una conexión que lleva demasiado callada. */
    fun poke() {
        if (!wanted || link == Link.FAILED) return
        if (link == Link.ON && SystemClock.elapsedRealtime() - lastRx < 90_000) return
        if (link == Link.CONNECTING && ws != null) return
        fails = 0; dial()
    }

    private fun set(l: Link) { link = l; onState(this) }
    private fun drop(why: String) {
        gen++; ws?.close(); ws = null; hello = null
        val w = waits.values.toList(); waits.clear()
        w.forEach { h.removeCallbacks(it.timeout); it.cb(null, GwError("CLOSED", why, null, null)) }
    }
    private fun again(ms: Long) { h.removeCallbacks(retry); if (wanted) h.postDelayed(retry, ms) }
    private fun lost(why: String) {
        drop(why); reason = why
        if (!wanted) return
        val ms = if (shared != null) 3000L else longArrayOf(1000, 2000, 4000, 8000, 15_000, 30_000, 60_000)[fails.coerceAtMost(6)]
        fails++; again(ms); set(Link.CONNECTING)
    }

    private fun dial() {
        h.removeCallbacks(retry); drop(tr("Reconectando"))
        val uri = Address.parse(Prefs.host(app))
        if (uri == null || ident == null) { reason = tr("Falta conectarla"); set(Link.OFF); return }
        val g = gen
        fun ui(f: () -> Unit) = h.post { if (g == gen) f() }
        set(if (link == Link.PENDING) Link.PENDING else Link.CONNECTING)
        ws = Ws(uri, onText = { t ->
            // Con la pantalla apagada, el móvil podría dormirse antes de llegar a sonar.
            if (t.startsWith("{") && "node.invoke.request" in t.take(200)) awake(app, 15_000)
            val j = runCatching { JSONObject(t) }.getOrNull()
            if (j != null) ui { lastRx = SystemClock.elapsedRealtime(); frame(j) }
        }, onClosed = { why -> ui { lost(why) } }).also { it.open() }
    }

    private fun frame(j: JSONObject) {
        if (j.optString("type") == "res") {
            val w = waits[j.optString("id")] ?: return
            // «agent» contesta dos veces: al aceptar y al acabar. Interesa la segunda.
            if (w.method == "agent" && j.optBoolean("ok") && j.optJSONObject("payload")?.optString("status") == "accepted") return
            waits.remove(j.optString("id"))
            h.removeCallbacks(w.timeout)
            if (j.optBoolean("ok")) w.cb(j.optJSONObject("payload") ?: JSONObject(), null)
            else { val e = j.optJSONObject("error") ?: JSONObject()
                w.cb(null, GwError(e.optString("code"), e.optString("message", "Error"), e.optJSONObject("details"),
                    if (e.has("retryAfterMs")) e.optLong("retryAfterMs") else null)) }
            return
        }
        val p = j.optJSONObject("payload") ?: JSONObject()
        when (val e = j.optString("event")) {
            "connect.challenge" -> greet(p)
            "tick" -> {}
            else -> if (on) onEvent(e, p)
        }
    }

    private fun greet(ch: JSONObject) {
        val me = ident ?: return
        val nonce = ch.optString("nonce"); val ts = ch.optLong("ts", -1)
        if (nonce.isEmpty() || ts < 0) { lost(tr("Respuesta no válida")); return }
        val mode = if (role == "node") "node" else "ui"
        val token = Vault.token(app, slot)?.optString("token") ?: shared
        val sig = me.sign(listOf("v3", me.id, CLIENT, mode, role, scopes.joinToString(","), ts, token.orEmpty(), nonce, "android", "android").joinToString("|"))
        val o = JSONObject().put("minProtocol", 4).put("maxProtocol", 4)
            .put("client", JSONObject().put("id", CLIENT).put("displayName", "OpenCharm (${if (slot == "owner") tr("con huella") else tr("sin huella")})")
                .put("version", VERSION).put("platform", "android").put("deviceFamily", "Android").put("modelIdentifier", Build.MODEL).put("mode", mode))
            .put("role", role).put("caps", JSONArray(caps)).put("locale", Locale.getDefault().toLanguageTag())
            .put("device", JSONObject().put("id", me.id).put("publicKey", me.pub).put("signature", sig).put("signedAt", ts).put("nonce", nonce))
        if (scopes.isNotEmpty()) o.put("scopes", JSONArray(scopes))
        if (commands.isNotEmpty()) o.put("commands", JSONArray(commands))
        if (token != null) o.put("auth", JSONObject().put("token", token))
        call("connect", o, 30_000) { r, e -> if (r != null) welcome(r) else refused(e!!) }
    }

    private fun welcome(r: JSONObject) {
        hello = r; error = null; requestId = null; fails = 0; reason = ""
        r.optJSONObject("auth")?.optString("deviceToken")?.takeIf { it.isNotEmpty() }?.let { Vault.saveToken(app, slot, it) }
        set(Link.ON)
    }

    private fun refused(e: GwError) {
        if (e.code == "CLOSED") return // ya lo trató quien cerró
        error = e
        when {
            e.detail == "PAIRING_REQUIRED" -> {
                requestId = e.details?.optString("requestId")?.takeIf { it.isNotEmpty() }
                drop(e.message!!); reason = tr("Falta tu aprobación"); again(if (shared != null) 3000 else 60_000); set(Link.PENDING)
            }
            e.detail == "AUTH_RATE_LIMITED" -> { drop(""); reason = tr("Demasiados intentos. Espero un minuto."); again(60_000); set(Link.CONNECTING) }
            e.detail.startsWith("AUTH_") || e.detail.startsWith("DEVICE_AUTH_") || e.detail.startsWith("PAIRING_") || e.code == "INVALID_REQUEST" -> {
                drop(""); wanted = false
                reason = when {
                    shared != null && e.detail.startsWith("AUTH_") -> tr("La clave no es correcta.")
                    e.detail.startsWith("AUTH_") || e.detail.startsWith("PAIRING_") -> tr("Tu OpenClaw ya no reconoce este móvil. Vuelve a conectarlo.")
                    else -> tr("Tu OpenClaw no acepta la conexión: %s", e.message)
                }
                set(Link.FAILED)
            }
            else -> { val ms = e.retryAfter; lost(e.message ?: "Error"); if (ms != null) again(ms.coerceAtLeast(500)) }
        }
    }

    fun request(method: String, params: JSONObject = JSONObject(), timeout: Long = 30_000, cb: Reply = { _, _ -> }) {
        if (!on) { h.post { cb(null, GwError("CLOSED", tr("Sin conexión"), null, null)) }; return }
        call(method, params, timeout, cb)
    }
    private fun call(method: String, params: JSONObject, timeout: Long, cb: Reply) {
        val id = "${++seq}"
        val t = Runnable { waits.remove(id)?.cb?.invoke(null, GwError("TIMEOUT", tr("Tu equipo tarda demasiado"), null, null))
            if (method == "connect") lost(tr("Tu equipo tarda demasiado")) }
        waits[id] = Wait(cb, t, method); h.postDelayed(t, timeout)
        ws?.send(JSONObject().put("type", "req").put("id", id).put("method", method).put("params", params).toString())
    }

    companion object {
        const val CLIENT = "gateway-client"; const val VERSION = "1.0"
        fun awake(c: Context, ms: Long) = runCatching {
            c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "langosta:aviso").acquire(ms) }
    }
}

object Address {
    const val PORT = 18789
    /** Acepta "192.168.0.10", "equipo:18789", "ws://…" o "wss://…". */
    fun parse(s: String): URI? {
        val t = s.trim().trimEnd('/'); if (t.isEmpty()) return null
        val u = runCatching { URI(if ("://" in t) t.replace("https://", "wss://").replace("http://", "ws://") else "ws://$t") }.getOrNull() ?: return null
        if (u.host == null || u.scheme !in listOf("ws", "wss")) return null
        val port = if (u.port > 0) u.port else if (u.scheme == "wss") 443 else PORT
        return URI(u.scheme, null, u.host, port, u.path?.ifEmpty { "/" } ?: "/", null, null)
    }
    /** Sin cifrar solo se permite dentro de casa o por Tailscale, que ya cifra. */
    fun safe(u: URI): Boolean {
        if (u.scheme == "wss") return true
        val h = u.host.lowercase().removeSurrounding("[", "]")
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".ts.net") || h.endsWith(".lan") || ('.' !in h && ':' !in h)) return true
        if (':' in h) return h == "::1" || h.startsWith("fe80") || h.startsWith("fd") || h.startsWith("fc")
        val p = h.split('.').map { it.toIntOrNull() ?: return false }
        return p.size == 4 && (p[0] == 10 || p[0] == 127 || p[0] == 192 && p[1] == 168 || p[0] == 172 && p[1] in 16..31 || p[0] == 100 && p[1] in 64..127 || p[0] == 169 && p[1] == 254)
    }
}
