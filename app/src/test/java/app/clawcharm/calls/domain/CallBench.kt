package app.clawcharm.calls.domain

import app.clawcharm.FakeTimer
import app.clawcharm.Pets
import app.clawcharm.agents.domain.Agent
import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.AgentNotes
import app.clawcharm.agents.domain.ModelInfo
import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.ports.AgentLine
import app.clawcharm.calls.ports.CallHost
import app.clawcharm.calls.ports.CallSound
import app.clawcharm.calls.ports.Ears
import app.clawcharm.calls.ports.Exit
import app.clawcharm.calls.ports.Journal
import app.clawcharm.calls.ports.ModelRunner
import app.clawcharm.calls.ports.Mouth
import app.clawcharm.calls.ports.OpenMic
import app.clawcharm.calls.ports.Opening
import app.clawcharm.calls.ports.PhoneEars
import app.clawcharm.calls.ports.Playing
import app.clawcharm.calls.ports.SoundRoute
import app.clawcharm.calls.ports.Spoken
import app.clawcharm.calls.ports.Tone
import app.clawcharm.calls.ports.VoiceFile
import app.clawcharm.calls.ports.VoiceLine
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Una llamada entera de mentira: el micrófono, el altavoz, quien transcribe, el modelo rápido y el agente, con un reloj que se mueve a mano. */
class CallBench(light: Boolean = false, reason: String? = null, online: Boolean = true, /** Deja pasar un segundo al empezar. */ patient: Boolean = true, vararg settings: Pair<String, Any?>, allowPhoneEars: Boolean = true, service: String? = "elevenlabs") {
    val timer = FakeTimer(); private val random = Random(3)
    val pets = Pets("perpet" to true, *(if (light) emptyArray() else arrayOf<Pair<String, Any?>>("light" to Models.NONE)), "greet" to Greeting.NONE, *settings)
    val calls = CallSettings(pets.store); val journal = ArrayList<String>()
    private val book = AgentBook(pets.settings, AgentNotes(pets.store)).also { it.arrived(listOf(Agent("main", "Marina", "")), "main", ""); it.settle() }
    private val models = Models().also { it.arrived(listOf(ModelInfo("a", "uno-haiku-1", true)), "a") }
    private val log = object : Journal { override fun log(s: String) { journal += s }; override fun save(lines: List<String>) {} }

    // ---- Tu agente ----
    class Order(val text: String, val hint: String, val mode: String?)
    inner class Line2 : AgentLine {
        override var connected = online0; override val why = ""
        override var busy = false; override var ours = false; override var working = false; override var answering = false; override var run: String? = null
        val orders = ArrayList<Order>(); var aborted = 0
        override fun isMine(run: String) = run.startsWith("r")
        override fun ready(then: () -> Unit) = then()
        override fun say(text: String, hint: String, mode: String?) { orders += Order(text, hint, mode); busy = true; ours = true; run = "r${orders.size}" }
        override fun abort() { aborted++; busy = false; ours = false; answering = false; working = false; run = null }
    }
    private val online0 = online
    val agent = Line2()
    /** Contesta a trozos, como lo hace OpenClaw. */
    fun answers(vararg soFar: String) { val r = agent.run!!; agent.answering = true
        soFar.forEachIndexed { i, s -> val last = i == soFar.size - 1; if (last) { agent.busy = false; agent.ours = false; agent.answering = false }; engine.heard(r, s, last); wait(200) } }

    // ---- El modelo rápido ----
    var quick: (String) -> String? = { "[[PASAR]]" }
    private val runner = object : ModelRunner {
        override val connected = true; override val why = ""
        override fun character(agent: String, done: (String) -> Unit) = done("")
        override fun run(agent: String, model: String, text: String, wait: Long, done: (String?, String, Long) -> Unit) = timer.after(400) { val s = quick(text); done(s, if (s == null) "roto" else "", 400) }
        override fun reload(then: () -> Unit) = then()
    }
    val fast = FastVoice(runner, book, models, pets.settings, calls, timer, log) {}

    // ---- Quien transcribe ----
    /** Cuántos trozos con una voz clara le han llegado a quien transcribe. */
    var clear = 0
    var opens = 0; var refuses = false; /** No contesta al abrirse. */ var silentEars = false; private var current = ""
    private val ears = object : Ears {
        override fun service() = service
        override fun punctuates() = true
        override fun apart() = earsApart
        override fun open(service: String, language: String?, done: (Opening) -> Unit) { opens++; if (silentEars) return
            if (refuses) return done(Opening.Refused("no", false)); current = "e$opens"; val id = current; done(Opening.Ready(id)); engine.earsReady(id) }
        override fun send(id: String, ulaw: ByteArray) { if (ulaw.any { (it.toInt().inv() and 0x7f) shr 4 >= 5 }) clear++ }
        override fun close(id: String) {}
    }
    var phoneListens = false; var phoneAble = true; /** Quien transcribe espera otro idioma a propósito. */ var earsApart = false
    private val phone = object : PhoneEars {
        override val piped = true
        override val able get() = phoneAble
        override fun choose(host: PhoneEars.Host) {}
        override fun listen() { phoneListens = true }
        override fun stop() { phoneListens = false }
        override fun flush() {}
        override fun send(frame: ShortArray) {}
        override fun clear() {}
    }
    fun partial(s: String) = engine.earsHeard(current, s, false)
    fun final(s: String) = engine.earsHeard(current, s, true)

    // ---- El sonido ----
    private var each: ((ShortArray) -> Unit)? = null
    /** Lo que ha empezado a sonar, en orden. */
    val sounded = ArrayList<String>()
    /** Lo que ha llegado a sonar entero. */
    val finished = ArrayList<String>()
    var held = false
    /** El tono que suena ahora, y todos los que han sonado. */
    var tone: Tone? = null; private set
    val tones = ArrayList<Tone>()
    /** Cuánto del tono se cuela por el micrófono, si el móvil no quita el eco. */
    var leak = 0.0; private var toneAt = 0
    private fun leaked(i: Int) = tone?.takeIf { leak > 0 }?.let { val p = Tones.of(it); p[(toneAt + i) % p.size] * leak } ?: 0.0
    private class Piece(val text: String, var left: Long)
    private inner class Out(val started: (String) -> Unit, val drained: () -> Unit) : VoiceLine {
        val q = ArrayDeque<Piece>(); var begun = false; var dead = false
        override val aheadMs get() = q.sumOf { it.left }
        override fun say(text: String, pcm: ByteArray) { q += Piece(text, pcm.size / 48L) }
        override fun hold(on: Boolean) { held = on }
        override fun kill() { dead = true; q.clear() }
        fun tick() { if (held || dead) return; val p = q.firstOrNull() ?: return
            if (!begun) { begun = true; sounded += p.text; started(p.text) }
            p.left -= 20; if (p.left <= 0 && !dead) { finished += p.text; q.removeFirstOrNull(); begun = false; if (q.isEmpty()) drained() } }
    }
    private var out: Out? = null
    val speaking get() = out?.let { !it.dead && it.q.isNotEmpty() } == true
    private val sound = object : CallSound {
        override val micAllowed = true
        override fun mic(each: (ShortArray) -> Unit, broken: () -> Unit): OpenMic { this@CallBench.each = each; return object : OpenMic { override fun quit() { this@CallBench.each = null } } }
        override fun route(moved: () -> Unit) = object : SoundRoute { override val exits = listOf(Exit.EAR, Exit.SPEAKER); override val now = Exit.SPEAKER; override fun open() {}; override fun close() {}; override fun choose(e: Exit) {} }
        override fun take(phoneListens: () -> Boolean, lost: () -> Unit, back: () -> Unit) { lose = lost; recover = back }
        override fun leave() {}
        override fun line(rate: Int, started: (String) -> Unit, written: () -> Unit, drained: () -> Unit): VoiceLine = Out(started, drained).also { out = it; held = false }
        override fun tone(t: Tone): Playing { check(tone == null) { "suenan dos tonos a la vez" }; tone = t; toneAt = 0; tones += t; return object : Playing { var over = false; override fun stop() { if (!over) { over = true; tone = null } } } }
        override fun file(audio: ByteArray, ready: () -> Boolean, done: () -> Unit, bad: (String) -> Unit): VoiceFile = error("no hace falta")
    }
    var lose = {}; var recover = {}
    /** Cada letra dura 60 ms. [mute]: su voz no llega nunca. */
    var mute = false
    private val mouth = object : Mouth { override val busy = false; override fun reset() {}
        override fun speak(text: String, wanted: () -> Boolean, note: (String) -> Unit, done: (Spoken?, String) -> Unit) = timer.after(300) { if (!mute && wanted()) done(Spoken(ByteArray(text.length * 60 * 48), 24000, "eleven"), "") } }

    // ---- La llamada ----
    var ended: String? = null
    val call = Call(reason, timer.now, allowPhoneEars)
    val engine: CallEngine = CallEngine(ears, phone, sound, mouth, agent, fast, object : CallHost {
        override fun changed() {}
        override fun end(why: String) { ended = why; stop() }
        override fun toggleMute() { call.muted = !call.muted; engine.muteChanged() }
    }, calls, pets.settings, timer, log)
    init { fast.start(reason, emptyList()); engine.start(call); if (patient) wait(1000) }
    fun stop() { engine.stop(); fast.stop() }

    private var n = 0
    /** Pasa el tiempo con ese volumen de voz delante del micrófono; con 0, solo el murmullo de la habitación. */
    fun wait(ms: Int, voice: Int = 0) = repeat(ms / 20) {
        timer.run(20); n++
        each?.invoke(ShortArray(320) { i -> (random.nextInt(-40, 41) + leaked(i) + if (voice == 0) 0.0 else sin(2 * PI * 140 * (n * 320 + i) / 16000) * voice).toInt().toShort() }); toneAt += 320; out?.tick()
    }
    fun until(what: () -> Boolean) { var left = 1000; while (!what()) { check(left-- > 0) { "no llega" }; wait(20) } }
    /** Dices una frase: el texto va llegando y, al callar, se cierra. */
    fun say(text: String, voice: Int = 5000) { val w = text.split(' ')
        for (i in 1..w.size) { wait(260, voice); if (i < w.size) partial(w.take(i).joinToString(" ")) }
        wait(300); final(text); wait(900) }
}
