package app.clawcharm.shared.openclaw

import app.clawcharm.shared.language.tr
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/**
 * Un cambio en tu OpenClaw mientras se hace: los pasos que da la app y lo que él va apuntando en su registro.
 * No es de ninguna pantalla: sigue aunque se cierre la ventana que lo enseña. Nada de esto se guarda.
 */
class Work(private val net: Wires, private val timer: Timer, private val changed: () -> Unit) {
    /** [LOG]: una línea de tu OpenClaw, no un paso de la app. */
    enum class State { RUN, OK, BAD, LOG }
    /** [at] y [took]: en milisegundos, desde que empezó. [why]: por qué no ha salido. */
    class Line(val at: Long, var state: State, val text: String, val key: String = "") { var took = 0L; var why = "" }

    var title = ""; private set
    var on = false; private set
    /** Cómo ha acabado, con palabras. */
    var result = ""; private set
    var good = true; private set
    val lines = ArrayList<Line>()
    /** Hay algo nuevo que enseñar: lo pone la ventana mientras está abierta. */
    var seen: () -> Unit = {}
    private var start = 0L; private var stop = 0L
    private val past get() = (if (on) timer.now else stop) - start
    val seconds get() = past / 1000

    /** Empieza uno. Solo hay uno a la vez: dos cambios de configuración seguidos se pisarían. */
    fun begin(name: String): Boolean {
        if (on) return false
        title = name; result = ""; good = true; lines.clear(); start = timer.now; on = true; asks = false; cut = false; known = false; first = null
        lines += Line(0, State.RUN, tr("Conectar con tu OpenClaw"), LINK); cursor = -1; tail(++turn); changed(); return true
    }
    /**
     * La conexión de propietario está abierta: lo que se pida desde ahora es del cambio. Lo de antes lo pide la app siempre que conecta.
     * [go] espera un momento, como mucho, a saber por dónde va el registro: si no, se perdería lo primero que apunta.
     */
    fun ready(go: () -> Unit) { answered(LINK, null); val t = turn
        first = { first = null; asks = true; go() }; if (known) first?.invoke() else timer.after(WAIT) { if (t == turn) first?.invoke() } }
    private var first: (() -> Unit)? = null
    /** Ya se sabe por dónde va el registro, o que no se puede leer. */
    private var known = false
    fun end(text: String = "", ok: Boolean = true) {
        if (!on) return
        stop = timer.now; on = false; good = ok
        result = if (!ok && cut && text.isNotEmpty()) tr("Se ha cortado la conexión y no sé si ha quedado hecho. Vuelve a mirarlo en un momento.") else text
        lines.forEach { if (it.state == State.RUN) { it.state = if (ok) State.OK else State.BAD; it.took = stop - start - it.at } }
        changed(); seen()
    }

    // ---- Los pasos de la app ----
    private var asks = false
    /** Lo último que se pidió se quedó sin respuesta: OpenClaw puede haberlo hecho igual. */
    var cut = false; private set
    fun asked(method: String) {
        if (!on || !asks) return
        val name = name(method) ?: return; val last = lines.lastOrNull { it.key.isNotEmpty() }
        // Preguntar varias veces si ya está es un solo paso.
        if (last?.key == method && last.state != State.RUN) { last.state = State.RUN; last.why = "" } else lines += Line(past, State.RUN, name, method)
        seen()
    }
    fun answered(method: String, e: GwError?) {
        if (!on) return
        val l = lines.lastOrNull { it.key == method && it.state == State.RUN } ?: return
        l.took = past - l.at; l.state = if (e == null) State.OK else State.BAD; l.why = e?.message.orEmpty(); cut = e?.code == "CLOSED" || e?.code == "TIMEOUT"; seen()
    }
    /** Solo lo que forma parte de algún cambio: el resto del tráfico no le dice nada a quien mira. */
    private fun name(method: String) = when (method) {
        "config.get" -> tr("Leer la configuración")
        "config.patch" -> tr("Cambiar la configuración")
        "clawcharm.enrol" -> tr("Apuntar este móvil en el canal")
        Channel.WHO -> tr("Comprobar que el canal lo acepta")
        // También la pide la app al conectar: solo es un paso si antes se ha cambiado algo.
        "tts.status" -> if (lines.any { it.key == "config.patch" }) tr("Comprobar la voz") else null
        "tts.setProvider" -> tr("Cambiar el servicio de voz")
        "agents.create" -> tr("Crear el agente")
        "agents.update" -> tr("Cambiar su nombre")
        "agents.delete" -> tr("Eliminar el agente y sus archivos")
        "agents.files.get" -> tr("Leer sus instrucciones")
        "agents.files.set" -> tr("Guardar sus instrucciones")
        "agents.list" -> tr("Leer la lista de agentes")
        "sessions.patch" -> tr("Cambiar el modelo de la conversación")
        else -> null
    }

    // ---- El registro de tu OpenClaw ----
    private var turn = 0; private var cursor = -1L
    /** La primera vez solo mira por dónde va; después trae lo nuevo. Tras acabar, una última vez. El cambio no espera a esto. */
    private fun tail(t: Int) {
        if (t != turn) return
        val last = !on; val g = net.best
        fun again() { if (!last) timer.after(EVERY) { tail(t) } }
        if (!g.on) return again()
        val p = JSONObject().put("limit", if (cursor < 0) 1 else 200); if (cursor >= 0) p.put("cursor", cursor)
        g.request("logs.tail", p, 15_000) { r, e -> when {
            t != turn -> {}
            r != null -> { val new = cursor >= 0; cursor = r.optLong("cursor")
                if (new) r.optJSONArray("lines").strings().mapNotNull(::said).forEach { if (lines.size < MOST) lines += Line(past, State.LOG, it) }
                known = true; seen(); again(); first?.invoke() }
            // Se corta mientras OpenClaw se reinicia: se sigue por donde iba. Si no deja leerlo, quedan los pasos.
            e?.code == "CLOSED" || e?.code == "TIMEOUT" -> again()
            else -> { known = true; first?.invoke() }
        } }
    }

    companion object {
        private const val LINK = "link"; private const val EVERY = 1000L; private const val WAIT = 800L; private const val MOST = 300
        /** El registro es de todo tu OpenClaw: solo se enseña lo que cuenta cómo aplica un cambio. */
        private val SHOWN = setOf("gateway", "gateway/reload", "gateway/plugins", "plugins", "clawcharm", "tts")
        /** Avisa de que no ha podido renovar su copia de seguridad interna. El cambio sí está hecho, y asusta. */
        private const val HOUSE = "last-known-good"
        private val HIDDEN = listOf(
            Regex("\\b(actor|device|deviceId|conn|connId|ip|remote|host|hostname|client|clientId|requestId|user|token|key|secret|password)=\\S+\\s*", RegexOption.IGNORE_CASE) to "",
            Regex("[a-z][a-z0-9+.-]*://\\S+", RegexOption.IGNORE_CASE) to "…", Regex("\\S+@\\S+\\.\\S+") to "…",
            Regex("\\b[A-Z]:[\\\\/]\\S*", RegexOption.IGNORE_CASE) to "…", Regex("(?<![\\w.~])~?/[\\w.@-]+/\\S*") to "…",
            Regex("\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f-]{12,}\\b", RegexOption.IGNORE_CASE) to "…", Regex("\\b[0-9a-f]{12,}\\b", RegexOption.IGNORE_CASE) to "…",
            Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?\\b") to "…", Regex("(?<![\\w:])[0-9a-f]{0,4}(:[0-9a-f]{0,4}){3,}(?![\\w:])", RegexOption.IGNORE_CASE) to "…", Regex("\\+?\\b\\d{9,}\\b") to "…")

        /** Una línea del registro, sin lo que diga quién eres o dónde está; null si no viene a cuento. */
        fun said(raw: String): String? {
            val j = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            if (runCatching { JSONObject(j.optString("0")).optString("subsystem") }.getOrDefault("") !in SHOWN) return null
            var t = j.optString("message").ifEmpty { j.optString("1") }; if (HOUSE in t) return null
            j.optString("hostname").let { if (it.length > 2) t = t.replace(it, "…", ignoreCase = true) }
            HIDDEN.forEach { (r, by) -> t = r.replace(t, by) }
            return t.lineSequence().first().trim().take(200).ifEmpty { null }
        }
    }
}
