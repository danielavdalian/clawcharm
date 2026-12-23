package app.clawcharm

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** Distingue una voz de un ruido. */
class Tono {
    private var last = FloatArray(160)
    private fun half(f: ShortArray) = FloatArray(f.size / 2) { (f[it * 2] + f[it * 2 + 1]) / 2f }
    fun skip(f: ShortArray) { last = half(f) }
    /** Una voz se repite entre 75 y 400 veces por segundo; un golpe, un roce o un soplido no. */
    fun voiced(f: ShortArray): Boolean { val h = half(f); val y = last + h; last = h; val m = y.average().toFloat(); for (i in y.indices) y[i] -= m
        for (lag in 20..106) { var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (i in 0 until y.size - lag) { val a = y[i]; val b = y[i + lag]; ab += a * b; aa += a * a; bb += b * b }
            if (ab > 0.6 * (sqrt(aa * bb) + 1)) return true }
        return false }
}

/** Sabe si hay una voz delante del micrófono, sin entender lo que dice. */
class Vad {
    @Volatile var on = false; private set
    @Volatile var lastVoice = 0L; private set
    @Volatile var level = 0f; private set
    /** Sube si su propia voz se cuela por el altavoz. */
    @Volatile var boost = 1.0
    private var floor = 120.0
    private var echo = 250.0
    private var bits = 0
    /** Al cambiar de altavoz a oreja, o al revés, lo aprendido sobre el eco ya no vale. */
    fun forget() { echo = 250.0; boost = 1.0; you = 0.0; heap.clear() }
    /** Lo fuerte que se te oye a ti en esta llamada; 0 si aún no se sabe. Una voz mucho más floja que la tuya es de la tele o de otra habitación. */
    @Volatile private var you = 0.0
    private val heap = ArrayList<Double>()
    /** Por debajo de esto no es una voz cercana, hable ella o no. */
    @Volatile var base = 250.0; private set
    /** El último tramo llega con la fuerza de una voz cercana. */
    @Volatile var near = false; private set
    /** Más flojo, pero aún puede ser el final de una palabra tuya. */
    @Volatile var soft = false; private set
    /** Ignorar la tele: además, hay que sonar claramente por encima de lo que hay de fondo, medido en los últimos segundos. */
    @Volatile var strict = false; private set
    private val back = DoubleArray(400); private var backN = 0; private var noise = 0.0; private var measure = 0; private var run = 0
    /** Mide el fondo durante un momento, en el que no se le hace caso a nadie. */
    fun strict(v: Boolean, frames: Int) { backN = 0; noise = 0.0; run = 0; measure = if (v) frames else 0; strict = v }
    private fun hush(rms: Double) {
        // Lo que se descarta es el fondo. Una «voz cercana» que no para en 15 s también: será la tele, que ha subido.
        run = if (on) run + 1 else 0
        if (measure > 0 || !on || run > 750) { back[backN++ % back.size] = rms
            if (measure > 0) { if (--measure == 0) sum() } else if (backN % 25 == 0) sum() }
    }
    private fun sum() { val l = back.copyOf(minOf(backN, back.size)); l.sort(); if (l.isNotEmpty()) noise = l[(l.size * 0.95).toInt().coerceAtMost(l.size - 1)] }
    /** Ha acabado un turno tuyo: sirve para aprender tu volumen. Sube enseguida y baja despacio, para que un turno flojo no abra la puerta. */
    fun learn() { val l = synchronized(heap) { val x = heap.sorted(); heap.clear(); x }; if (l.size < 15) return
        val v = l[l.size * 7 / 10]; you = if (you == 0.0) v else you + (v - you) * if (v > you) 0.5 else 0.2 }
    fun numbers() = "fondo ${floor.toInt()}, tú ${you.toInt()}, límite ${base.toInt()}${if (strict) ", ignorando ${noise.toInt()}" else ""}"
    /** Devuelve true cuando cambia de silencio a voz o al revés. */
    fun feed(f: ShortArray, talking: Boolean): Boolean {
        var s = 0.0; for (v in f) s += v.toDouble() * v; val rms = sqrt(s / f.size)
        // Un «para» dicho bajito llega unas cinco veces más flojo que una frase normal: tiene que seguir pasando.
        if (strict && !talking) hush(rms)
        val room = maxOf(250.0, floor * 3); val far = maxOf((you * if (strict) 0.22 else 0.16).coerceAtMost(if (strict) 1400.0 else 900.0), if (strict) (noise * 1.6).coerceAtMost(5000.0) else 0.0); base = maxOf(room, far); near = rms > base && measure == 0; soft = near || !strict && rms > maxOf(floor * 4, base * 0.5) && measure == 0
        if (near && !talking) synchronized(heap) { if (heap.size < 1500) heap += rms }
        var limit = base; if (talking) limit = maxOf(maxOf(room * 1.4, echo * 2.5) * boost, far).coerceAtMost(maxOf(1800.0, base))
        val loud = rms > limit && measure == 0
        floor += (rms - floor) * if (rms < floor) 0.2 else if (loud) 0.0008 else 0.01; floor = floor.coerceIn(20.0, 1500.0)
        if (talking && !on) echo += (rms - echo) * if (loud) 0.004 else if (rms > echo) 0.02 else 0.05
        level = (level * 0.7f + (rms / 4000).coerceAtMost(1.0).toFloat() * 0.3f)
        bits = (bits shl 1 or (if (loud) 1 else 0)) and 0xfff
        val was = on
        on = if (on) bits and 0x3ff != 0 || soft && !talking && SystemClock.elapsedRealtime() - lastVoice < 200 else Integer.bitCount(bits) >= 8
        if (on && (loud || soft && !talking)) lastVoice = SystemClock.elapsedRealtime()
        return on != was
    }
}

/**
 * Lo que sale hacia quien transcribe: solo las voces cercanas; el resto va en silencio. Sin esto, una tele floja que el
 * detector ni nota se transcribe igual, y sus palabras cuentan como tuyas.
 */
class Puerta {
    private var bits = 0; private var hang = 0
    private val before = ArrayDeque<ShortArray>()
    /** Tramos que no han pasado y lo fuertes que eran, para poder ajustarla. */
    var shut = 0; private set
    private val levels = ArrayList<Int>()
    fun forget() { bits = 0; hang = 0; before.clear() }
    val open get() = hang > 0
    fun pass(f: ShortArray, near: Boolean, soft: Boolean): List<ShortArray> {
        bits = (bits shl 1 or (if (near) 1 else 0)) and 0xfff
        val was = hang > 0
        if (Integer.bitCount(bits) >= 7) hang = 20 else if (hang > 0 && !soft) hang--
        if (hang > 0) { if (was) return listOf(if (hang <= 5) fade(f, hang) else f); val l = before.toList() + f; before.clear(); return l }
        // Se guarda lo último para no comerse tu primera sílaba.
        before.addLast(f); if (before.size > 20) before.removeFirst()
        if (shut++ % 10 == 0 && levels.size < 9000) { var s = 0.0; for (v in f) s += v.toDouble() * v; levels += sqrt(s / f.size).toInt() }
        return listOf(ShortArray(f.size))
    }
    /** Se apaga poco a poco: un corte en seco suena a golpe y a veces se transcribe como una palabra. */
    private fun fade(f: ShortArray, left: Int) = ShortArray(f.size) { (f[it] * (left - it / f.size.toFloat()) / 5f).toInt().toShort() }
    fun numbers() = levels.sorted().let { if (it.isEmpty()) "tapado 0 s" else "tapado ${shut / 50} s, a ${it[it.size / 2]} y ${it[it.size * 9 / 10]}" }
}

/** El micrófono, abierto durante toda la llamada. Quita del sonido la voz de la propia langosta. */
class Mic(private val each: (ShortArray) -> Unit, private val broken: () -> Unit) : Thread("mic") {
    @Volatile private var run = true
    fun quit() { run = false }
    @SuppressLint("MissingPermission")
    override fun run() {
        priority = MAX_PRIORITY
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try { AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 2 * 10)) } catch (e: Exception) { null }
        if (r == null || r.state != AudioRecord.STATE_INITIALIZED) { r?.release(); broken(); return }
        val aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.also { it.enabled = true } }.getOrNull() else null
        val ns = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(r.audioSessionId)?.also { it.enabled = true } }.getOrNull() else null
        try {
            r.startRecording()
            while (run) {
                val f = ShortArray(FRAME); var k = 0
                while (k < FRAME && run) { val n = r.read(f, k, FRAME - k); if (n < 0) { if (run) broken(); return }; k += n }
                if (BuildConfig.PRUEBA) Prueba.mix(f)
                if (run) each(f)
            }
        } catch (e: Exception) { if (run) broken() } finally { runCatching { r.stop() }; aec?.release(); ns?.release(); r.release() }
    }
    companion object {
        const val RATE = 16000
        const val FRAME = 320 // 20 ms
        private const val TAPS = 47
        /** Filtro que deja la voz entera hasta 3,6 kHz y quita lo que, al bajar a 8 kHz, se colaría como un siseo encima. */
        private val LOW = DoubleArray(TAPS) { val k = it - TAPS / 2; val x = 2 * 3700.0 / RATE; (if (k == 0) x else kotlin.math.sin(Math.PI * x * k) / (Math.PI * k)) * (0.54 - 0.46 * kotlin.math.cos(2 * Math.PI * it / (TAPS - 1))) }.let { l -> val s = l.sum(); DoubleArray(TAPS) { l[it] / s } }
    }
    /** De 16 kHz a la mitad de velocidad y en μ-law, que es lo que pide OpenClaw. Recuerda el final de cada tramo para que no se note la unión. */
    class Baja {
        private var tail = ShortArray(TAPS - 1)
        fun ulaw(f: ShortArray): ByteArray { val x = tail + f; tail = x.copyOfRange(x.size - tail.size, x.size); return ByteArray(f.size / 2) {
            var y = 0.0; val i = it * 2 + 1; for (k in 0 until TAPS) y += LOW[k] * x[i + k]
            var s = y.toInt().coerceIn(-32767, 32767); val sign = if (s < 0) { s = -s; 0x80 } else 0
            s = minOf(s, 32635) + 0x84; var e = 7; var m = 0x4000
            while (e > 0 && s and m == 0) { e--; m = m shr 1 }
            (sign or (e shl 4) or ((s shr (e + 3)) and 0x0f)).inv().toByte() } }
    }
}

/** El altavoz: suena en continuo y se calla al momento. */
class Speaker(private val rate: Int, attrs: AudioAttributes, private val started: (String) -> Unit, private val written: () -> Unit, private val drained: () -> Unit) : Thread("voz") {
    private val h = Handler(Looper.getMainLooper())
    private val q = LinkedBlockingQueue<Pair<String, ByteArray>>()
    @Volatile private var dead = false
    @Volatile private var paused = false
    @Volatile var queued = 0; private set
    private val tail = rate / 4
    private val track: AudioTrack
    init {
        val fmt = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min, rate * 2 / 5)).build()
        if (Build.VERSION.SDK_INT >= 31) runCatching { track.setStartThresholdInFrames(rate / 50) }
    }
    val aheadMs get() = queued * 1000L / (rate * 2)
    fun say(text: String, pcm: ByteArray) { synchronized(this) { queued += pcm.size }; q += text to pcm }
    fun hold(on: Boolean) { if (dead || paused == on) return; paused = on; runCatching { if (on) track.pause() else track.play() }; if (BuildConfig.PRUEBA && on) Prueba.quiet() }
    fun kill() { if (dead) return; dead = true; runCatching { track.pause(); track.flush() }; if (BuildConfig.PRUEBA) Prueba.quiet(); interrupt() }
    override fun run() {
        try {
            track.play(); var total = 0L; var real = 0L; var active = false; val zeros = ByteArray(tail * 2)
            fun put(b: ByteArray) { var i = 0
                while (i < b.size && !dead) {
                    val n = if (paused) 0 else track.write(b, i, minOf(b.size - i, rate / 25), AudioTrack.WRITE_NON_BLOCKING)
                    if (n < 0) { dead = true; return }
                    if (n == 0) sleep(6) else { if (BuildConfig.PRUEBA) Prueba.echo(b, i, n, rate); i += n; total += n / 2 } } }
            while (!dead) {
                val k = q.poll(20, TimeUnit.MILLISECONDS)
                if (k == null) {
                    if (active && !paused && (track.playbackHeadPosition.toLong() and 0xffffffffL) >= real) { active = false; h.post { if (!dead) drained() } }
                    continue }
                active = true; h.post { if (!dead) started(k.first) }
                put(k.second); real = total; synchronized(this) { queued -= k.second.size }
                h.post { if (!dead) written() }
                // Un poco de silencio detrás para que salga hasta la última sílaba.
                if (q.isEmpty()) put(zeros)
            }
        } catch (_: InterruptedException) {} catch (_: IllegalStateException) {} finally { runCatching { track.release() } }
    }
}

/** Por dónde suena la llamada. */
enum class Exit(private val name0: String) { EAR("Oreja"), SPEAKER("Altavoz"), HEADSET("Auriculares"); val label get() = tr(name0) }

/** Deja el móvil en modo llamada: así el sistema puede restar del micrófono lo que suena por el altavoz. */
class Route(private val ctx: Context, private val moved: () -> Unit) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val h = Handler(Looper.getMainLooper())
    private var before = AudioManager.MODE_NORMAL
    private var opened = false
    private var chosen: Exit? = null
    private var hadHeadset = false
    /** Lo último que se le pidió al sistema. Lo que él dice antes de entrar en modo llamada no vale: luego lo cambia solo. */
    private var asked = -1
    /** Las salidas que hay ahora mismo y la que se está usando. */
    var exits = emptyList<Exit>(); private set
    var now: Exit? = null; private set
    private val cb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>?) = pick()
        override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>?) = pick()
    }
    /** Como en una llamada normal: con el móvil en la oreja se apaga la pantalla y no se pulsa nada sin querer. */
    private val near = ctx.getSystemService(PowerManager::class.java).let { p ->
        if (p.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) p.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "clawcharm:oreja").apply { setReferenceCounted(false) } else null }

    fun open() { opened = true; before = am.mode.takeIf { it == AudioManager.MODE_NORMAL } ?: AudioManager.MODE_NORMAL; runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }; pick(); am.registerAudioDeviceCallback(cb, h) }
    fun close() {
        opened = false; am.unregisterAudioDeviceCallback(cb)
        near?.let { l -> if (l.isHeld) runCatching { l.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) } }
        runCatching { if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else { @Suppress("DEPRECATION") am.isSpeakerphoneOn = false }; am.mode = before }
    }
    /** Lo que eliges se recuerda para la próxima llamada, salvo los auriculares, que mandan cuando están puestos. */
    fun choose(e: Exit) { chosen = e; if (e != Exit.HEADSET) Prefs.setEar(ctx, e == Exit.EAR); pick() }

    /** Unos auriculares recién conectados pasan delante; al quitarlos se vuelve a lo que tenías. */
    private fun pick() { if (!opened) return; runCatching {
        val all = if (Build.VERSION.SDK_INT >= 31) am.availableCommunicationDevices else am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        fun find(vararg t: Int): AudioDeviceInfo? { for (k in t) all.firstOrNull { it.type == k }?.let { return it }; return null }
        val found = linkedMapOf<Exit, AudioDeviceInfo?>(Exit.EAR to find(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE), Exit.SPEAKER to find(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER), Exit.HEADSET to find(*HEADSETS))
        val headset = found[Exit.HEADSET] != null
        // Antes de Android 12, con auriculares puestos el sistema no deja elegir la oreja.
        if (Build.VERSION.SDK_INT < 31 && headset) found[Exit.EAR] = null
        if (headset != hadHeadset) chosen = if (headset) Exit.HEADSET else chosen.takeIf { it != Exit.HEADSET }
        hadHeadset = headset
        val list = found.filterValues { it != null }.keys.toList()
        val want = (chosen ?: if (Prefs.ear(ctx)) Exit.EAR else Exit.SPEAKER).takeIf { it in list } ?: listOf(Exit.SPEAKER, Exit.EAR).firstOrNull { it in list }
        val dev = want?.let { found[it] }; var ok = dev != null
        if (dev != null) if (Build.VERSION.SDK_INT >= 31) { if (asked != dev.id || am.communicationDevice?.id != dev.id) { ok = am.setCommunicationDevice(dev); if (ok) asked = dev.id } }
            else @Suppress("DEPRECATION") { am.isSpeakerphoneOn = want == Exit.SPEAKER }
        val to = if (ok) want else now
        near?.let { if (to == Exit.EAR) { if (!it.isHeld) it.acquire() } else if (it.isHeld) it.release() }
        if (to != now || list != exits) { val change = to != now; exits = list; now = to; Voice.log("suena por: ${to?.name}; hay: ${list.joinToString { it.name }}"); if (change) moved() }
    }.onFailure { Voice.log("sonido: ${it.javaClass.simpleName}") } }
    private companion object {
        val HEADSETS = intArrayOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, 26 /* BLE */, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID)
    }
}
