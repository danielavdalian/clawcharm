package app.langosta.maqueta

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

enum class Mood(val label: String, val detail: String, val face: Int) {
    IDLE("Tranquila", "Sin nada pendiente", R.drawable.pet_idle),
    THINK("Pensando", "Tu mensaje ha llegado", R.drawable.pet_think),
    WORK("Trabajando", "Está usando una herramienta", R.drawable.pet_work),
    TALK("Respondiendo", "La respuesta está llegando", R.drawable.pet_talk),
    ERR("Algo falló", "Tócala para ver el motivo", R.drawable.pet_err),
    OFF("Sin conexión", "Tu equipo no responde", R.drawable.pet_off),
}

class Msg(val mine: Boolean, var text: String)

class Call(val startedAt: Long = SystemClock.elapsedRealtime()) {
    var phase = Mood.IDLE
    var muted = false
    var caption = "Te escucho."
    val label get() = when {
        muted && phase == Mood.IDLE -> "Silenciada"
        phase == Mood.IDLE -> "Escuchando"
        phase == Mood.THINK -> "Pensando"
        else -> "Hablando"
    }
    val clock: String get() {
        val s = (SystemClock.elapsedRealtime() - startedAt) / 1000
        return "%02d:%02d".format(s / 60, s % 60)
    }
}

/** Todo lo que en la app real haría OpenClaw. Aquí son guiones con esperas, sin red ni micrófono. */
object Sim {
    private lateinit var app: Context
    private val h = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()

    val messages = mutableListOf(Msg(false, "Hola. Soy una maqueta: mis respuestas son ejemplos inventados."))
    var unread = false; private set
    var chatOpen = false
        set(v) { field = v; if (v) unread = false; changed() }
    /** Con la llamada en pantalla no hace falta la mascota flotante. */
    var callOpen = false
        set(v) { field = v; changed() }
    var call: Call? = null; private set
    private var chatMood = Mood.IDLE
    private var job = 0
    val mood get() = call?.phase ?: chatMood
    val busy get() = chatMood == Mood.THINK || chatMood == Mood.WORK || chatMood == Mood.TALK

    fun init(c: Context) { app = c }
    fun listen(l: () -> Unit) { listeners += l; l() }
    fun unlisten(l: () -> Unit) { listeners -= l }

    private var lastWidget = ""
    private fun changed() {
        listeners.toList().forEach { it() }
        val key = "$mood$unread${call != null}${if (busy) "" else messages.last().text}"
        if (key != lastWidget) { lastWidget = key; Widgets.refresh(app) }
    }

    fun preview(m: Mood) { job++; chatMood = m; changed() }

    fun send(text: String, done: () -> Unit = {}) {
        if (busy) { done(); return }
        messages += Msg(true, text)
        val id = ++job
        fun later(ms: Long, f: () -> Unit) = h.postDelayed({ if (id == job) f() else done() }, ms)
        if (chatMood == Mood.OFF) {
            messages += Msg(false, "No llego a tu equipo. Comprueba que esté encendido y con Tailscale.")
            changed(); done(); return
        }
        val (tool, answer) = reply(text)
        chatMood = Mood.THINK; changed()
        later(1100) {
            chatMood = if (tool) Mood.WORK else Mood.TALK; changed()
            later(if (tool) 1700 else 0) {
                chatMood = Mood.TALK
                val m = Msg(false, ""); messages += m
                val words = answer.split(" ")
                fun step(i: Int) {
                    m.text = words.take(i).joinToString(" ")
                    if (i < words.size) { changed(); later(70) { step(i + 1) } }
                    else { chatMood = Mood.IDLE; if (!chatOpen) unread = true; changed(); done() }
                }
                step(1)
            }
        }
    }

    private fun reply(t: String): Pair<Boolean, String> {
        val s = t.lowercase()
        return when {
            "resumen" in s -> true to "Hoy tienes dos reuniones, a las 10:00 y a las 16:30. Hay tres correos sin contestar y uno parece urgente. La copia de seguridad terminó bien."
            "correo" in s -> true to "Tienes tres correos sin contestar. El más urgente pide confirmar la reunión de las 16:30. Si quieres, la confirmo yo."
            "copia" in s -> true to "Sí, la copia terminó a las 03:12 sin errores."
            "hola" in s || "qué tal" in s -> false to "¡Hola! Todo tranquilo por aquí. ¿Qué necesitas?"
            else -> true to "Hecho. En la app real, aquí verías la respuesta de tu agente a «$t»."
        }
    }

    // ---- Llamada ----
    private val script = listOf(
        "¿Qué tengo hoy?" to "Dos reuniones: una a las diez y otra a las cuatro y media.",
        "Mueve la segunda a mañana." to "Hecho. La he pasado a mañana a la misma hora y he avisado a todos.",
        "Perfecto, gracias." to "De nada. Sigo aquí si necesitas algo más.",
    )
    private var callJob = 0

    fun startCall() {
        if (call != null) return
        call = Call(); changed(); turn(++callJob, 0)
    }
    private fun turn(id: Int, i: Int) {
        fun later(ms: Long, f: (Call) -> Unit) = h.postDelayed({ val c = call; if (c != null && id == callJob) f(c) }, ms)
        fun listenStep() { later(3200) { c ->
            if (c.muted) { listenStep(); return@later }
            val (q, a) = script[i % script.size]
            c.caption = "Tú: $q"; c.phase = Mood.THINK; messages += Msg(true, q); changed()
            later(1900) { c2 ->
                c2.caption = a; c2.phase = Mood.TALK; messages += Msg(false, a); changed()
                later(1200L + a.length * 55) { c3 ->
                    c3.phase = Mood.IDLE; c3.caption = "Te escucho."; changed(); turn(id, i + 1)
                }
            }
        } }
        listenStep()
    }
    fun toggleMute() { call?.let { it.muted = !it.muted; changed() } }
    fun endCall() { callJob++; call = null; changed() }

    fun ringLater(ms: Long) { h.postDelayed({ if (call == null) Notif.ring(app) }, ms) }
}

object Prefs {
    fun askedNotif(c: Context) = p(c).getBoolean("notif", false)
    fun setAskedNotif(c: Context) = p(c).edit().putBoolean("notif", true).apply()
    private fun p(c: Context) = c.getSharedPreferences("p", 0)
    fun pet(c: Context) = p(c).getBoolean("pet", false)
    fun setPet(c: Context, v: Boolean) = p(c).edit().putBoolean("pet", v).apply()
    fun widgetText(c: Context) = p(c).getBoolean("wtext", false)
    fun setWidgetText(c: Context, v: Boolean) = p(c).edit().putBoolean("wtext", v).apply()
    /** Lado y altura relativa, para que siga en su sitio al girar el móvil. */
    fun spot(c: Context) = p(c).getBoolean("right", true) to p(c).getFloat("y", .55f)
    fun setSpot(c: Context, right: Boolean, y: Float) = p(c).edit().putBoolean("right", right).putFloat("y", y).apply()
}

class App : Application() {
    override fun onCreate() { super.onCreate(); Sim.init(this); Notif.channels(this); Widgets.refresh(this) }
}
