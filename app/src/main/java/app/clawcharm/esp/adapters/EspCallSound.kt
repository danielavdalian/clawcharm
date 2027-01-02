package app.clawcharm.esp.adapters

import app.clawcharm.calls.ports.CallSound
import app.clawcharm.calls.ports.Exit
import app.clawcharm.calls.ports.OpenMic
import app.clawcharm.calls.ports.Playing
import app.clawcharm.calls.ports.SoundRoute
import app.clawcharm.calls.ports.Tone
import app.clawcharm.calls.ports.VoiceFile
import app.clawcharm.calls.ports.VoiceLine
import app.clawcharm.esp.domain.PttMic
import app.clawcharm.shared.time.AndroidTimer

/** La placa tiene su propia ruta de audio; nunca cae a la ruta del móvil. */
class EspCallSound(private val phone: CallSound) : CallSound {
    @Volatile private var board = false

    override val micAllowed get() = if (board) EspCall.active else phone.micAllowed

    override fun route(moved: () -> Unit): SoundRoute {
        board = EspCall.active
        return if (board) NoRoute else phone.route(moved)
    }

    override fun mic(each: (ShortArray) -> Unit, broken: () -> Unit): OpenMic {
        if (!board) return phone.mic(each, broken)
        val feed = PttMic(each); EspSession.micFeed = feed
        val tick = object : Runnable {
            override fun run() {
                if (EspSession.micFeed !== feed) return
                if (EspCall.confirmed) feed.tick(AndroidTimer.now)
                AndroidTimer.after(20, this)
            }
        }
        AndroidTimer.after(20, tick)
        return object : OpenMic {
            override fun quit() { if (EspSession.micFeed === feed) EspSession.micFeed = null; AndroidTimer.cancel(tick); feed.close() }
        }
    }

    override fun take(phoneListens: () -> Boolean, lost: () -> Unit, back: () -> Unit) { if (!board) phone.take(phoneListens, lost, back) }

    override fun leave() {
        if (!board) phone.leave()
        board = false
    }

    override fun line(rate: Int, started: (String) -> Unit, written: () -> Unit, drained: () -> Unit): VoiceLine {
        val l = if (board) checkNotNull(EspCall.soundLink) else null
        return if (l == null) phone.line(rate, started, written, drained) else EspLine(l, rate, started, written, drained).also { it.start() }
    }

    override fun tone(t: Tone): Playing { val l = if (board) checkNotNull(EspCall.soundLink) else null; return if (l == null) phone.tone(t) else EspTone(l, t) }

    override fun file(audio: ByteArray, ready: () -> Boolean, done: () -> Unit, bad: (String) -> Unit): VoiceFile {
        val l = if (board) checkNotNull(EspCall.soundLink) else null
        return if (l == null) phone.file(audio, ready, done, bad) else EspFile(l, audio, ready, done, bad)
    }

    private object NoRoute : SoundRoute {
        override val exits = emptyList<Exit>()
        override val now: Exit? = null
        override fun open() {}
        override fun close() {}
        override fun choose(e: Exit) {}
    }
}
