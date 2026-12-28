package app.clawcharm.calls.domain

import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.ports.OwnVoices
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.language.Language
import java.util.Locale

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
    fun reset() { known = false; aloud = ""; speaks = false; talk = ""; talkServices = emptyList(); models = emptyList(); listeners = emptyList(); tongues = null }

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
    /** Quien espera otro idioma entendería mal todo lo que digas: antes escucha otro, o el móvil, que siempre sabe cuál es. */
    fun earsAuto() = best(listeners.map { it.id }.filter { tongue(it) != Tongue.OTHER })
    private fun best(l: List<String>) = if (ELEVEN in l) ELEVEN else l.firstOrNull()
    /** El servicio de tu OpenClaw que te escucharía si supiera tu idioma, o null si has elegido el móvil o no hay ninguno. */
    val hearer: VoiceService? get() { val want = calls.ears(); if (want == CallSettings.PHONE) return null
        val id = want.takeIf { w -> listeners.any { it.id == w } } ?: best(listeners.map { it.id }); return listeners.firstOrNull { it.id == id } }

    // ---- En qué idioma espera que hables ----
    /** [GUESSES]: nadie se lo ha dicho. [KNOWS]: es el de tus llamadas, o uno que la app no tiene y has puesto tú. [OTHER]: es de los de la app, pero no el de tus llamadas. */
    enum class Tongue { GUESSES, KNOWS, OTHER }
    /** El de cada servicio al que se le puede decir; vacío, ninguno. null: aún no se ha mirado. */
    var tongues: Map<String, String>?
        get() = calls.tongues().takeIf { it.isNotEmpty() }?.split(' ')?.associate { it.substringBefore('=') to it.substringAfter('=') }
        set(v) = calls.setTongues(v.orEmpty().entries.joinToString(" ") { "${it.key}=${it.value}" })
    /** Se mira cada vez: el idioma de las llamadas puede ser otro con cada mascota. null: no se sabe, o no se le puede decir. */
    fun tongue(service: String?): Tongue? { val v = tongues?.get(service) ?: return null; val code = ours(v)
        // La app solo habla seis idiomas: si allí hay otro, o si no se sabe cuál hablas, quien lo puso lo sabe mejor.
        return if (v.isEmpty()) Tongue.GUESSES else if (code == null || code == Language.talk || !Language.sure) Tongue.KNOWS else Tongue.OTHER }
    /** En tu OpenClaw han puesto uno que no es el de las llamadas: lo que llegue de él está bien, aunque sea en otro alfabeto. */
    fun apart(service: String?) = tongues?.get(service).orEmpty().let { it.isNotEmpty() && ours(it) != Language.talk }
    /** Cuál es de los de la app: «es», «es-MX» y «spa» son el mismo. */
    private fun ours(v: String): String? { val main = v.lowercase().split('-', '_')[0]; return Language.CODES.firstOrNull { it == main || Locale(it).isO3Language == main } }

    companion object {
        const val TALK = "talk"; const val TTS = "tts"; const val ELEVEN = "elevenlabs"
        /** Que lo detecte él. */
        const val AUTO = "auto"
        /** «eleven_flash_v2_5» se lee «Flash v2.5». */
        fun nice(model: String) = model.substringAfterLast('/').removePrefix("eleven_").replace(Regex("(\\d)[_-](\\d)"), "$1.$2").split('_', '-').joinToString(" ") { if (Regex("v\\d.*").matches(it)) it else it.replaceFirstChar(Char::uppercase) }
    }
}
