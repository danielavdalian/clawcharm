package app.clawcharm.esp.adapters

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import app.clawcharm.esp.domain.BoardNote
import app.clawcharm.esp.domain.BoardVolume
import app.clawcharm.esp.domain.EchoMeter
import app.clawcharm.esp.domain.EchoProtocol
import app.clawcharm.esp.domain.EchoReport
import app.clawcharm.esp.domain.EspStats
import app.clawcharm.esp.domain.PttMic
import app.clawcharm.esp.domain.OtaNote
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.esp.ports.EspLinkListener
import app.clawcharm.esp.ports.LinkState
import app.clawcharm.lock.Lock
import app.clawcharm.notices.Notif
import app.clawcharm.shared.Changes
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.time.AndroidTimer

/**
 * La sesión con la placa: guarda el enlace, el medidor y lanza las pruebas a ritmo fijo desde su propio hilo (para que la
 * pantalla no falsee las medidas). Vive mientras viva [EspService].
 * Hito 3: además reparte lo que llega (micro de la placa → [micFeed]), reconecta solo si se pierde el enlace mientras alguien
 * lo quiera ([keep]) y mantiene al día el Pet de la placa ([EspPet]). SIN PROBAR EN UN MÓVIL.
 */
object EspSession : EspLinkListener {
    private val thread by lazy { HandlerThread("esp-echo").apply { start() } }
    private val h by lazy { Handler(thread.looper) }
    private val main = Handler(Looper.getMainLooper())
    val meter = EchoMeter { SystemClock.elapsedRealtimeNanos() / 1000 }
    @Volatile private var current: EspLink? = null
    /** El enlace, esté o no listo. */
    val link: EspLink? get() = current
    @Volatile var state = LinkState.OFF; private set
    @Volatile var detail = "Sin conectar"; private set
    @Volatile var stats: EspStats? = null; private set
    /** Qué prueba va: vacío si ninguna. */
    @Volatile var running = ""; private set
    @Volatile var measureMode = true
    /** Quien recoge el micro de la placa durante una llamada. */
    @Volatile var micFeed: PttMic? = null
    /** Alguien quiere el enlace: si se pierde, se vuelve a buscar la placa. */
    @Volatile private var keep = false
    /** Lo abrió la pantalla de prueba: no se cierra solo al acabar una llamada. */
    @Volatile var pinned = false
    private var attempt = 0
    private var ctx: Context? = null
    val app: Context? get() = ctx
    /** Para mirar cómo está la placa sin conectar todavía. */
    fun attach(c: Context) { if (ctx == null) ctx = c.applicationContext }

    /** [make] permite cambiar el transporte (p. ej. por uno de Wi-Fi) sin tocar lo demás. */
    fun start(c: Context, any: Boolean = true, make: (Context) -> EspLink = ::BleEspLink) {
        ctx = c.applicationContext; keep = true
        val l = current ?: make(c.applicationContext).also { it.listener = this; current = it }
        // Una placa que no está vinculada solo se busca si lo pides tú en ese momento.
        val mine = peer(c)
        if (mine != null) l.connect(mine, !any && attempt > QUICK) else if (any) l.pair()
    }

    /** Vincula la placa otra vez, o una nueva: la de antes se olvida. */
    fun pair(c: Context) { EspCall.revoke(); Lock.disableBoard(); start(c, any = false); attempt = 0; main.removeCallbacks(retry); current?.pair() }

    fun stop() { keep = false; EspCall.linkLost(); pinned = false; cancel(); main.removeCallbacksAndMessages(null); EspPet.stop(); EspPictures.linked(null); EspOta.linked(null); loud?.lost(); micFeed = null; attempt = 0; current?.disconnect(); current = null; Changes.tell() }

    /** El enlace, solo si está listo para mandar. */
    fun ready(): EspLink? = current?.takeIf { it.state == LinkState.READY }
    /** Solo el transporte BLE con bonding y prueba de identidad puede autorizar una llamada sin huella. */
    internal fun boardProof(): ByteArray? = (ready() as? BleEspLink)?.boardProof()

    /** Acabó una llamada por la placa: si no la abrió la pantalla de prueba, se suelta el enlace poco después. */
    fun afterCall() {
        pace()
        if (pinned || ctx?.let(::kept) == true) return
        main.postDelayed({ if (!pinned && !EspCall.active && ctx?.let(::kept) != true) ctx?.let { EspService.stop(it) } }, 15_000)
    }

    fun report(): EchoReport = meter.report(current?.dropped ?: 0)

    /** N tramas de eco de [size] bytes de audio cada [periodMs] ms. */
    fun runEco(count: Int, size: Int, periodMs: Int) {
        val l = idle() ?: return
        val body = size.coerceIn(1, (l.maxFrame - EchoProtocol.HEADER).coerceAtLeast(1))
        begin("eco")
        val t0 = SystemClock.uptimeMillis() + 200
        fun tick(i: Int) {
            if (running != "eco") return
            if (i >= count) { finish(1500); return }
            l.send(meter.nextEco(body))
            h.postAtTime({ tick(i + 1) }, t0 + (i + 1).toLong() * periodMs)
        }
        h.postAtTime({ tick(0) }, t0)
    }

    /** La placa genera tramas sola durante [seconds] s: mide la bajada sin depender de lo que escriba el móvil. */
    fun runFlow(size: Int, periodMs: Int, seconds: Int) {
        val l = idle() ?: return
        begin("flujo")
        l.control(EchoProtocol.flowOn(size.coerceIn(1, (l.maxFrame - EchoProtocol.HEADER).coerceAtLeast(1)), periodMs))
        h.postDelayed({ if (running == "flujo") { l.control(EchoProtocol.flowOff()); finish(1000) } }, seconds * 1000L)
    }

    fun cancel() {
        if (running == "flujo") current?.control(EchoProtocol.flowOff())
        running = ""; h.removeCallbacksAndMessages(null)
    }

    /** Las pruebas de eco no se mezclan con una llamada: la placa está en modo voz. */
    private fun idle(): EspLink? = current?.takeIf { it.state == LinkState.READY && running.isEmpty() && !EspCall.active }
    private fun begin(kind: String) {
        meter.reset(); stats = null; running = kind
        current?.control(EchoProtocol.mode(measureMode))   // la placa pone sus contadores a cero al cambiar de modo
    }
    private fun finish(waitMs: Long) = h.postDelayed({ current?.control(EchoProtocol.stats()); running = "" }, waitMs)

    override fun onState(state: LinkState, detail: String) {
        this.state = state; this.detail = detail
        if (state != LinkState.READY) running = ""
        if (Looper.myLooper() == main.looper) changed(state) else main.post { changed(state) }
    }

    private fun changed(s: LinkState) {
        if (s != LinkState.READY) {
            EspCall.linkLost(); EspButton.over(); ctx?.let(Notif::cancelBoard)
        }
        when (s) {
            LinkState.READY -> { attempt = 0; main.removeCallbacks(retry); ctx?.let(::prefs)?.edit()?.putBoolean(KNOWN, true)?.apply()
                EspButton.fresh(); current?.let { EspPet.start(it); EspPictures.linked(it); EspOta.linked(it) }; volume()?.linked(); pace() }
            LinkState.LOST -> { EspPet.stop(); EspPictures.linked(null); EspOta.linked(null); volume()?.lost(); if (keep && current?.blocked != true) { main.removeCallbacks(retry); main.postDelayed(retry, minOf(10_000L, 1_000L shl minOf(attempt, 4))); attempt++ } }
            else -> { EspPet.stop(); EspPictures.linked(null); EspOta.linked(null); volume()?.lost() }
        }
        Changes.tell()
    }
    /**
     * Vuelve a por la placa tras perder el enlace, mientras alguien lo quiera: primero la busca a 1, 2, 4 y 8 s, y después espera a
     * que aparezca sin buscar, que no gasta. Tras actualizarla no se espera: hay que confirmar el firmware nuevo antes de que vuelva al anterior.
     */
    private val retry = Runnable { if (keep && current?.state == LinkState.LOST) { val known = ctx?.let(::peer); if (known != null) current?.connect(known, attempt > QUICK && !EspOta.returning) } }
    private const val QUICK = 4

    /** Rápido solo cuando hace falta: llamada, medida o imágenes. En espera, más lento, que la placa va a pilas. */
    fun pace() { ready()?.fast(EspCall.active || pinned || EspPictures.busy || EspOta.busy) }

    // ---- Volumen del altavoz de la placa ----
    private var loud: BoardVolume? = null
    fun volume(c: Context? = ctx): BoardVolume? = loud ?: c?.applicationContext?.let { a -> BoardVolume(AndroidTimer, prefs(a).getInt(VOL, BoardVolume.USUAL), prefs(a).getBoolean(VOL_DUE, false),
        send = { ready()?.control(it) == true }, keep = { v, due -> prefs(a).edit().putInt(VOL, v).putBoolean(VOL_DUE, due).apply() }, changed = Changes::tell).also { loud = it } }

    override fun onFrame(frame: ByteArray) {
        if (frame.firstOrNull()?.toInt() == EchoProtocol.MIC) { if (EspCall.confirmed) micFeed?.onFrame(frame, AndroidTimer.now) } else meter.onFrame(frame)
    }
    override fun onControl(report: ByteArray) {
        EspStats.decode(report)?.let { stats = it; return }
        val n = BoardNote.decode(report) ?: return
        // Con la pantalla apagada, el móvil se despierta lo justo para recibir esto: que no se vuelva a dormir antes de empezar la llamada.
        if (n is BoardNote.Button) app?.let { Gw.awake(it, 15_000) }
        // BLE entrega CTL en main y verifica que procede del GATT actual; no aplazar sus pulsaciones a otra conexión.
        fun deliver() { when (n) { is BoardNote.Button -> EspButton.pressed(n); is BoardNote.Volume -> volume()?.heard(n.v); is BoardNote.PttReady -> EspCall.acknowledge(n.token); else -> EspPictures.heard(n) } }
        if (Looper.myLooper() == main.looper) deliver() else main.post { deliver() }
    }

    override fun onOta(note: ByteArray) { OtaNote.decode(note)?.let { n -> main.post { EspOta.heard(n) } } }

    private const val PREFS = "esp"; private const val KNOWN = "known"; private const val ALONE = "alone"; private const val VOL = "vol"; private const val VOL_DUE = "voldue"
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** La dirección de tu placa: la que has vinculado. */
    fun peer(c: Context): String? = BoardKeys(c).peer
    /** El enlace se queda abierto siempre, para que el botón de la placa funcione sin tocar el móvil. Se puede quitar en Ajustes. */
    fun kept(c: Context) = peer(c) != null && stays(c)
    fun stays(c: Context) = prefs(c).getBoolean(ALONE, true)
    fun setStays(c: Context, v: Boolean) { prefs(c).edit().putBoolean(ALONE, v).apply(); if (v) EspService.sync(c) else EspService.release(c) }
    /** Esta app ya ha hablado con una placa alguna vez: entonces se enseña «Hablar con la placa». */
    fun known(c: Context) = prefs(c).getBoolean(KNOWN, false)
}
