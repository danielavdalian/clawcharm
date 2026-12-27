package app.clawcharm.calls.domain

import kotlin.math.sqrt

/** Sabe si hay una voz delante del micrófono, sin entender lo que dice. */
class Vad(private val now: () -> Long) {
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
    private fun loudness(f: ShortArray): Double { var s = 0.0; for (v in f) s += v.toDouble() * v; return sqrt(s / f.size) }
    private fun settle(rms: Double, loud: Boolean) { floor += (rms - floor) * if (rms < floor) 0.2 else if (loud) 0.0008 else 0.01; floor = floor.coerceIn(20.0, 1500.0) }
    /** Un momento en el que nadie habla contigo aún: solo sirve para conocer la habitación. */
    fun room(f: ShortArray) { val rms = loudness(f); if (strict) hush(rms); settle(rms, false) }
    /** Va a hablar ella: lo que quedara por medir se deja, porque lo siguiente que suene serás tú. */
    fun measured() { if (measure == 0) return; measure = 0; if (backN >= 15) sum() else { backN = 0; noise = 0.0 } }
    /** Devuelve true cuando cambia de silencio a voz o al revés. */
    fun feed(f: ShortArray, talking: Boolean): Boolean {
        val rms = loudness(f)
        // Un «para» dicho bajito llega unas cinco veces más flojo que una frase normal: tiene que seguir pasando.
        if (strict && !talking) hush(rms)
        val room = maxOf(250.0, floor * 3); val far = maxOf((you * if (strict) 0.22 else 0.16).coerceAtMost(if (strict) 1400.0 else 900.0), if (strict) (noise * 1.6).coerceAtMost(5000.0) else 0.0); base = maxOf(room, far); near = rms > base && measure == 0; soft = near || !strict && rms > maxOf(floor * 4, base * 0.5) && measure == 0
        if (near && !talking) synchronized(heap) { if (heap.size < 1500) heap += rms }
        var limit = base; if (talking) limit = maxOf(maxOf(room * 1.4, echo * 2.5) * boost, far).coerceAtMost(maxOf(1800.0, base))
        val loud = rms > limit && measure == 0
        settle(rms, loud)
        if (talking && !on) echo += (rms - echo) * if (loud) 0.004 else if (rms > echo) 0.02 else 0.05
        level = (level * 0.7f + (rms / 4000).coerceAtMost(1.0).toFloat() * 0.3f)
        bits = (bits shl 1 or (if (loud) 1 else 0)) and 0xfff
        val was = on
        on = if (on) bits and 0x3ff != 0 || soft && !talking && now() - lastVoice < 200 else Integer.bitCount(bits) >= 8
        if (on && (loud || soft && !talking)) lastVoice = now()
        return on != was
    }
}
