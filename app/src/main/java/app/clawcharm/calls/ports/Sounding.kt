package app.clawcharm.calls.ports

import app.clawcharm.shared.language.tr

/** Por dónde suena la llamada. */
enum class Exit(private val name0: String) { EAR("Oreja"), SPEAKER("Altavoz"), HEADSET("Auriculares"); val label get() = tr(name0) }

/** Lo que la llamada necesita del micrófono y del altavoz del móvil. */
interface CallSound {
    val micAllowed: Boolean
    /** Abre el micrófono hasta que se cierre. [each] llega en otro hilo, cada 20 ms. */
    fun mic(each: (ShortArray) -> Unit, broken: () -> Unit): OpenMic
    fun route(moved: () -> Unit): SoundRoute
    /** Se queda con el sonido del móvil hasta [leave]. [phoneListens]: el reconocedor del móvil también lo pide, y eso no cuenta como interrupción. */
    fun take(phoneListens: () -> Boolean, lost: () -> Unit, back: () -> Unit)
    fun leave()
    /** Un altavoz para voz en crudo a esa velocidad. */
    fun line(rate: Int, started: (String) -> Unit, written: () -> Unit, drained: () -> Unit): VoiceLine
    /** Un tono de la llamada, que suena una y otra vez hasta que se para. */
    fun tone(t: Tone): Playing
    /** Para voces que solo llegan como archivo entero. [ready]: si puede empezar en cuanto esté preparado. */
    fun file(audio: ByteArray, ready: () -> Boolean, done: () -> Unit, bad: (String) -> Unit): VoiceFile
}
interface OpenMic { fun quit() }
/** [RING]: esperando a que conteste. [THINK]: te ha oído y está pensando. [WAIT]: sigue con ello, y tarda. */
enum class Tone { RING, THINK, WAIT }
interface Playing { fun stop() }
interface SoundRoute {
    val exits: List<Exit>
    val now: Exit?
    fun open()
    fun close()
    fun choose(e: Exit)
}
interface VoiceLine {
    /** Lo que tiene pendiente de sonar. */
    val aheadMs: Long
    fun say(text: String, pcm: ByteArray)
    fun hold(on: Boolean)
    fun kill()
}
interface VoiceFile { fun hold(on: Boolean); fun stop() }

/** Quien convierte una frase en voz. */
interface Mouth {
    /** Está preparando alguna: mientras, la transcripción llega con retraso. */
    val busy: Boolean
    /** Empieza otra llamada: olvida lo que haya aprendido en la anterior. */
    fun reset()
    /** [wanted]: si aún interesa; si no, no contesta. [note]: algo que conviene contar. */
    fun speak(text: String, wanted: () -> Boolean, note: (String) -> Unit, done: (Spoken?, why: String) -> Unit)
}
/** [rate]: muestras por segundo, o 0 si es un archivo que tiene que abrir el móvil. [by]: el servicio que la ha puesto. */
class Spoken(val audio: ByteArray, val rate: Int, val by: String)
