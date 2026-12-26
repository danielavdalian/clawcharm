package app.clawcharm.calls.domain

import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.ports.OwnVoices
import app.clawcharm.pets.domain.PetSettings

/** Un servicio de voz o de transcripción que tu OpenClaw tiene listo. */
class VoiceService(val id: String, val label: String, val voices: List<String>, val model: String = "")
/**
 * La voz que tiene puesta tu agente. Al pedir voz, OpenClaw usa la general y no mira la de cada agente:
 * por eso la app la busca en la configuración y la pide ella. De la configuración solo se queda con esto.
 * [shape]: sus ajustes finos. [from]: de dónde sale.
 */
class OwnVoice(val agent: String, val service: String, val id: String, val shape: Map<String, Any>, val from: String) {
    companion object {
        /** Puesta en el agente. */
        const val AGENT = "agent"
        /** La general. */
        const val ALL = "all"
        /** La general, cuando las llamadas tienen ya otra. */
        const val OTHER = "other"
    }
}

/**
 * Qué voz suena y quién escucha en las llamadas. OpenClaw tiene dos ajustes de voz: el de las llamadas («talk»)
 * y el general («tts»). Aquí se decide cuál se usa según lo que haya puesto y lo que hayas elegido.
 */
class Voices(private val pets: PetSettings, private val calls: CallSettings, private val saved: OwnVoices, private val agent: () -> String) {
    // ---- Lo que cuenta tu OpenClaw ----
    /** Ya lo ha contado. */
    var known = false
    /** El servicio de las llamadas. */
    var talk = ""
    /** El servicio general. */
    var tts = ""
    /** Los que se pueden poner en las llamadas, y los generales. */
    var talkServices = emptyList<VoiceService>()
    var ttsServices = emptyList<VoiceService>()
    /** Los modelos de voz del servicio de las llamadas. */
    var models = emptyList<String>()
    /** Quién puede transcribir la llamada en directo. */
    var listeners = emptyList<VoiceService>()
    /** Cuándo contesta tu OpenClaw con audios: «off», nunca; «inbound», si le mandas uno; «always», siempre. Vacío, no lo ha dicho. */
    var aloud = ""
    /** Tiene algún servicio que pueda decirlos. */
    var speaks = false
    /** No puede contestarte con audios. De fábrica viene así. */
    val mute get() = aloud.isNotEmpty() && (aloud == "off" || !speaks)
    fun reset() { known = false; aloud = ""; speaks = false; talk = ""; talkServices = emptyList(); models = emptyList(); listeners = emptyList() }

    // ---- Qué voz ----
    /** El servicio de las llamadas, el único al que se le puede pedir una voz concreta. */
    val talking get() = talkServices.firstOrNull { it.id == talk }
    /** Por dónde se pide la voz. Si el servicio general y el de las llamadas ya son el mismo, manda el de las llamadas, que lleva la voz puesta. */
    val via get() = pets.voiceVia().let { if (it == TALK && foreign || it == TTS && talk.isNotEmpty() && talk == tts) "" else it }
    /** El identificador de voz que elegiste solo sirve para el servicio en el que lo elegiste. */
    private val foreign get() = pets.voiceFor().let { it.isNotEmpty() && talk.isNotEmpty() && it != talk }
    val id get() = if (foreign) "" else pets.voiceId()
    /** Si ElevenLabs está en el general y no en las llamadas, manda el general. */
    private val ttsWins get() = tts == ELEVEN && talk != ELEVEN
    /** El servicio que la pondría si no eliges nada. */
    val base get() = if (ttsWins) tts else talk
    /** El que la pone ahora mismo. */
    val by get() = if (isTts) tts else talk
    val isTts get() = if (mine != null) false else when (via) { TTS -> true; TALK -> false; else -> ttsWins }

    val own: OwnVoice? get() = saved.of(agent())
    val knowsOwn get() = saved.known(agent())
    private val follows get() = { o: OwnVoice -> via.isEmpty() || via == TTS && o.service == tts }
    /** La voz de tu agente, si es la que toca y las llamadas de tu OpenClaw usan su mismo servicio. */
    val mine get() = own?.takeIf { it.from != OwnVoice.OTHER && it.agent == agent() && it.service == talk && follows(it) }
    /** Tu agente tiene voz, pero las llamadas de tu OpenClaw van por otro servicio y no se le puede pedir. */
    val blocked get() = own?.takeIf { it.from == OwnVoice.AGENT && it.agent == agent() && known && it.service != talk && follows(it) }
    /** Hay una voz general y otra distinta para las llamadas, del mismo servicio: se usa la de las llamadas, pero se puede elegir la otra. */
    val other get() = own?.takeIf { it.from == OwnVoice.OTHER && it.agent == agent() && it.service == talk }

    // ---- El modelo que pone la voz ----
    val modelAuto get() = if (talk == ELEVEN) "eleven_flash_v2_5" else ""
    /** El que se pide en la llamada; vacío, el que tenga puesto tu OpenClaw. */
    val model get() = pets.voiceModel().let { if (it == Models.NONE) "" else if (it in models) it else modelAuto }

    // ---- Quién escucha ----
    /** null: el propio móvil. */
    fun ears(): String? {
        val want = calls.ears(); if (want == CallSettings.PHONE) return null
        return if (listeners.any { it.id == want }) want else earsAuto()
    }
    fun earsAuto() = listeners.map { it.id }.let { l -> if (ELEVEN in l) ELEVEN else l.firstOrNull() }

    companion object {
        const val TALK = "talk"; const val TTS = "tts"; const val ELEVEN = "elevenlabs"
        /** «eleven_flash_v2_5» se lee «Flash v2.5». */
        fun nice(model: String) = model.substringAfterLast('/').removePrefix("eleven_").replace(Regex("(\\d)[_-](\\d)"), "$1.$2").split('_', '-').joinToString(" ") { if (Regex("v\\d.*").matches(it)) it else it.replaceFirstChar(Char::uppercase) }
    }
}
