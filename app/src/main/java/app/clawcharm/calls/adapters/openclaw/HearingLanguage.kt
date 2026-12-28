package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.domain.Voices
import app.clawcharm.shared.openclaw.ConfigChange
import org.json.JSONObject

/**
 * En qué idioma espera cada servicio que hables. Al abrir la escucha, OpenClaw acepta el que le dice la app, pero no se lo pasa
 * a quien transcribe: solo cuenta el de su configuración. Sin él, lo adivina en cada llamada, y a veces falla.
 */
class HearingLanguage(private val voices: Voices, private val config: ConfigChange, private val changed: () -> Unit) {
    /** La configuración de tu OpenClaw, leída para esto o para otra cosa. */
    fun know(cfg: JSONObject) { val now = read(cfg); if (now != voices.tongues) { voices.tongues = now; changed() } }
    /** Solo se llama si lo has aceptado. [language]: null para que vuelva a adivinarlo. [done]: null si ya está, o por qué no; vacío, no se ha podido confirmar. */
    fun tell(service: String, language: String?, done: (String?) -> Unit) =
        config.make(patch(service, language), LOOKS, { know(it); read(it)[service] == language.orEmpty() }) { why, blind -> done(if (blind) "" else why) }

    companion object {
        /** Cómo llama cada servicio al idioma; manda el primero que tenga algo. A los demás no se les puede decir. */
        private val KEYS = mapOf(Voices.ELEVEN to listOf("languageCode", "language"), "deepgram" to listOf("language"), "openai" to listOf("language"), "xai" to listOf("language"))
        private val PATH = listOf("plugins", "entries", "voice-call", "config", "streaming", "providers")
        private const val LOOKS = 20
        /** Vacío, no tiene ninguno. Lo que no parece un idioma lo has puesto tú a tu manera, y se deja. */
        fun read(cfg: JSONObject): Map<String, String> { val all = PATH.fold(cfg as JSONObject?) { o, k -> o?.optJSONObject(k) }
            return KEYS.mapValues { (id, keys) -> val o = all?.optJSONObject(id)
                keys.firstNotNullOfOrNull { k -> (o?.opt(k) as? String)?.trim()?.takeIf(String::isNotEmpty) }?.let { if (CODE.matches(it)) it else Voices.AUTO }.orEmpty() } }
        /** Solo toca esa clave; lo demás se queda como esté. */
        fun patch(service: String, language: String?): JSONObject { val keys = KEYS.getValue(service); val o = JSONObject()
            if (language != null) o.put(keys[0], language) else keys.forEach { o.put(it, JSONObject.NULL) }
            return (PATH + service).foldRight(o) { k, inner -> JSONObject().put(k, inner) } }
        private val CODE = Regex("[A-Za-z]{2,5}([-_][A-Za-z0-9]{2,8})*")
    }
}
