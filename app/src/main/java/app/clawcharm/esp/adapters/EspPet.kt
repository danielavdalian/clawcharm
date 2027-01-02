package app.clawcharm.esp.adapters

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.clawcharm.calls
import app.clawcharm.esp.domain.EchoProtocol
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.pets.Presence

/**
 * Le cuenta a la placa qué cara tiene el Pet: el mismo `Presence.mood` que enseña la app (tranquila, pensando,
 * trabajando, respondiendo, algo falló, sin conexión), más si la llamada está sonando o silenciada.
 * Manda solo cuando cambia y, por si se perdió alguno, cada 2 s. Corre mientras el enlace esté listo (haya llamada o no).
 * Con ella van el estado de la llamada y la confirmación del botón ([EspButton]), y vigila si has cambiado de mascota ([EspPictures]).
 * SIN PROBAR EN UN MÓVIL.
 */
object EspPet {
    private val h = Handler(Looper.getMainLooper())
    private var link: EspLink? = null
    private var last = -1
    private var lastCall = -1
    private var lastAt = 0L
    private val tick = object : Runnable { override fun run() { if (link != null) { push(false); EspPictures.look(); h.postDelayed(this, 250) } } }

    fun start(l: EspLink) { link = l; last = -1; lastCall = -1; h.removeCallbacks(tick); h.post(tick) }
    fun stop() { link = null; h.removeCallbacks(tick) }

    /** Lo que se manda: el ordinal del Mood y las marcas de la llamada. */
    fun flags(): Int {
        val c = calls.now ?: return 0
        return (if (c.muted) EchoProtocol.PET_MUTED else 0) or (if (c.ringing || !c.ready) EchoProtocol.PET_RINGING else 0)
    }

    fun push(force: Boolean) {
        val l = link ?: return
        val mood = Presence.mood.ordinal; val f = flags(); val key = mood or (f shl 8)
        val now = SystemClock.elapsedRealtime()
        val state = EspButton.state(); val call = state.ordinal or (EspButton.seen shl 8)
        if (!force && key == last && call == lastCall && now - lastAt < 2000) return
        if (l.control(EchoProtocol.pet(mood, f)) && l.control(EchoProtocol.call(state, EspButton.seen))) { last = key; lastCall = call; lastAt = now }
    }
}
