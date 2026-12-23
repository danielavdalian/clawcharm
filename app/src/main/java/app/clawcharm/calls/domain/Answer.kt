package app.clawcharm.calls.domain

import app.clawcharm.calls.ports.CallSound
import app.clawcharm.calls.ports.Journal
import app.clawcharm.calls.ports.Mouth
import app.clawcharm.calls.ports.VoiceFile
import app.clawcharm.calls.ports.VoiceLine
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.time.Timer

/**
 * Lo que ella va diciendo: parte la respuesta en frases, pide su voz y la hace sonar en orden.
 * La respuesta llega a trozos, así que empieza a hablar antes de tenerla entera.
 */
class Answer(private val sound: CallSound, private val mouth: Mouth, private val timer: Timer, private val journal: Journal, private val host: Host) {
    interface Host {
        val live: Boolean
        /** Tienes tú la palabra: ella no suena. */
        val held: Boolean
        val paused: Boolean
        /** Empieza a sonar esa frase. */
        fun begun(text: String)
        /** Sin voz: solo se puede enseñar. */
        fun shown(text: String)
        fun silent()
        /** Ha dicho todo lo que tenía. */
        fun finished()
        /** [by]: quién la pone; las de «voz» se quitan solas cuando vuelve a sonar. */
        fun note(s: String, by: String)
        fun voiced(ms: Long, by: String)
    }
    private class Clip(val parts: List<String>) { val text = parts.joinToString(" "); var audio: ByteArray? = null; var rate = 0; var failed = false }

    private val now get() = timer.now
    private val clips = ArrayDeque<Clip>()      // pedidos o listos para sonar
    private val texts = ArrayDeque<String>()    // frases que aún no se han pedido
    private var asking = false
    /** Lo que tarda tu OpenClaw en devolver una frase hablada: con eso se decide cuánto pedir de una vez. */
    private var synth = 1500L
    private var run: String? = null
    private var spokenLen = 0
    private var spokenHead = ""
    private var already = ""                    // todo lo dicho en esta respuesta, solo letras y números
    private var runDone = false
    private var started = false
    private var line: VoiceLine? = null; private var lineRate = 0
    private var file: VoiceFile? = null
    /** Cambia cada vez que se tira lo que quedaba por decir: lo que llegue de antes ya no vale. */
    private var turn = 0
    var sounding = false; private set
    /** Cuándo dejó de sonar. */
    var spokeAt = 0L; private set
    val pending get() = asking
    val pendingVoices get() = mouth.busy
    private val lately = ArrayDeque<String>()
    /** Lo último que ha dicho en voz alta, para reconocerlo si se cuela por el micrófono. */
    val said: List<String> get() = lately
    /** Una frase que ha sonado: cuándo empezó y cuánto dura. */
    private class Sounded(val text: String, var at: Long, val ms: Long)
    private val sounded = ArrayDeque<Sounded>()
    private val lengths = ArrayDeque<Long>()    // lo que dura cada frase que espera en el altavoz
    private var heldAt = 0L
    /** Las palabras que sonaban entre esos dos momentos, a ojo: se reparte lo que dura la frase entre sus letras. */
    fun between(from: Long, to: Long): List<String> {
        val end = if (heldAt > 0) minOf(to, heldAt + SLACK) else to
        return sounded.flatMap { s -> var n = 0; val all = s.text.length.coerceAtLeast(1)
            Words.split(s.text).filter { w -> val a = s.at + s.ms * n / all; n += w.length + 1; val b = s.at + s.ms * n / all; b >= from && a <= end } }
    }

    fun begin() { lately.clear(); sounded.clear(); mouth.reset(); reset() }
    /** Se calla y olvida lo que le quedaba, pero recuerda por dónde iba. */
    fun drop() {
        turn++; clips.clear(); texts.clear(); asking = false
        line?.kill(); line = null; file?.stop(); file = null; lengths.clear(); heldAt = 0
        if (sounding) spokeAt = now
        sounding = false
    }
    /** Se calla y olvida la respuesta entera. */
    fun reset() { drop(); run = null; spokenLen = 0; spokenHead = ""; already = ""; runDone = false; started = false }
    fun hold(on: Boolean) {
        line?.hold(on); file?.hold(on)
        if (on) { if (heldAt == 0L && sounding) heldAt = now }
        else if (heldAt > 0) { sounded.lastOrNull()?.let { if (it.at >= heldAt) it.at = now else if (it.at + it.ms > heldAt) it.at += now - heldAt }; heldAt = 0 }
    }

    /** [text]: toda la respuesta hasta ahora. [done]: ya no llega más. */
    fun feed(run: String, text: String, done: Boolean) {
        if (run != this.run) { this.run = run; spokenLen = 0; spokenHead = ""; already = ""; started = sounding }
        if (text.isNotEmpty() && !text.startsWith(spokenHead)) {
            // Otro párrafo, o el mismo texto montado de otra forma: pasa cuando usa una herramienta a mitad de respuesta. Lo ya dicho no se repite.
            val n = Said.end(text, already, done) ?: return
            spokenLen = n; spokenHead = text.take(n)
        }
        runDone = done
        // Estás hablando tú: esto ya no se dice.
        if (host.held) { already = Said.join(already, text.substring(spokenLen)); spokenLen = text.length; spokenHead = text; return }
        while (spokenLen < text.length) {
            val n = Speakable.cut(text, spokenLen, done, first = if (spokenLen == 0) (synth / 65).toInt().coerceIn(12, 60) else 0)
            if (n <= spokenLen) break
            val s = Speakable.clean(text.substring(spokenLen, n)); already = Said.join(already, text.substring(spokenLen, n)); spokenLen = n
            if (s.any { it.isLetterOrDigit() }) texts += s
        }
        spokenHead = text.take(spokenLen)
        pump()
    }

    /** OpenClaw prepara las voces de una en una: se pide una sola cosa a la vez y, tras la primera, todo lo que ya haya escrito. */
    private fun order() {
        if (asking || texts.isEmpty() || clips.size > 1 || (line?.aheadMs ?: 0) > maxOf(8000, synth * 2)) return
        val max = if (started) 500 else 1; val p = ArrayList<String>(); var n = 0
        while (texts.isNotEmpty() && (p.isEmpty() || n + texts.first().length <= max)) { n += texts.first().length; p += texts.removeFirst() }
        started = true; val k = Clip(p); clips += k; ask(k)
    }
    private fun ask(k: Clip) {
        asking = true; val t = turn; val at = now
        mouth.speak(k.text, wanted = { t == turn }, note = { host.note(it, "") }) { s, why ->
            asking = false
            if (s == null) { k.failed = true; host.note(tr("Sin voz: %s", why.take(120)), VOICE) }
            else {
                if (s.audio.isEmpty()) k.failed = true else { k.audio = s.audio; k.rate = s.rate }
                synth = (synth + (now - at)) / 2; host.voiced(now - at, s.by)
                journal.log("sintesis: ${now - at} ms, ${k.text.length} letras, ${k.rate} Hz, ${s.by}")
            }
            pump()
        }
    }

    /** Hace sonar lo que esté listo, en orden. */
    private fun pump() {
        if (!host.live || host.held) return
        order()
        while (true) {
            val k = clips.firstOrNull() ?: break
            if (k.failed) {
                if (sounding) return
                clips.removeFirst(); host.shown(k.text); val t = turn; sounding = true
                timer.after((k.text.length * 45L).coerceIn(600, 5000)) { if (t == turn) { sounding = false; pump() } }
                return
            }
            val a = k.audio ?: return
            if (k.rate > 0) {
                if (file != null) return
                if (line != null && lineRate != k.rate) { if (sounding) return; line?.kill(); line = null; lengths.clear() }
                clips.removeFirst(); sounding = true; play(k, a, lineAt(k.rate)); order()
            } else { if (sounding) return; clips.removeFirst(); playFile(k.text, a); order(); return }
        }
        if (!sounding && texts.isEmpty() && runDone && run != null) host.finished()
    }
    /** Que no vuelva a avisar de que ha terminado. */
    fun close() { runDone = false; run = null }

    /** El texto en pantalla avanza frase a frase aunque el sonido venga junto. */
    private fun play(k: Clip, a: ByteArray, l: VoiceLine) {
        var from = 0; var seen = 0; val all = k.parts.sumOf { it.length }
        k.parts.forEachIndexed { i, t ->
            seen += t.length; val to = if (i == k.parts.size - 1) a.size else (a.size.toLong() * seen / all).toInt() / 2 * 2
            if (to > from) { lengths += (to - from) * 1000L / (k.rate * 2); l.say(t, a.copyOfRange(from, to)) }; from = to
        }
    }
    private fun lineAt(rate: Int): VoiceLine = line ?: run {
        val t = turn
        sound.line(rate, started = { s -> if (t == turn) begun(s, lengths.removeFirstOrNull()) }, written = { if (t == turn) pump() }, drained = { if (t == turn) { ended(); pump() } }).also { line = it; lineRate = rate }
    }
    private fun playFile(text: String, audio: ByteArray) {
        val t = turn; sounding = true; begun(text, null)
        fun next() { if (t != turn) return; file?.stop(); file = null; ended(); pump() }
        file = sound.file(audio, ready = { t == turn && !host.paused }, done = ::next, bad = { why -> if (t == turn) host.note(why, VOICE); next() })
    }
    /** [ms]: lo que dura, si se sabe. */
    private fun begun(t: String, ms: Long?) {
        lately += t; while (lately.size > 40) lately.removeFirst()
        sounded += Sounded(t, now, ms ?: (t.length * 65L)); while (sounded.size > 6) sounded.removeFirst()
        host.begun(t)
    }
    private fun ended() { sounding = false; heldAt = 0; spokeAt = now; host.silent() }

    companion object { const val VOICE = "voz"; private const val SLACK = 700L }
}
