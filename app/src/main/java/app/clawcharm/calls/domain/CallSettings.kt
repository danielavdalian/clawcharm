package app.clawcharm.calls.domain

import app.clawcharm.shared.storage.Store

/** Ajustes de las llamadas que son del móvil y no de cada mascota. */
class CallSettings(private val s: Store) {
    /** Quién escucha: vacío, automático; [PHONE], el móvil; si no, un servicio de tu OpenClaw. */
    fun ears() = s.text("ears")
    fun setEars(v: String) = s.put("ears" to v)
    /** El idioma que cada servicio tenía puesto en tu OpenClaw la última vez que se miró. Se guarda para saberlo antes de que empiece la llamada. */
    fun tongues() = s.text("tongues")
    fun setTongues(v: String) = s.put("tongues" to v)
    /** Ignorar la tele y el ruido. */
    fun hush() = s.yes("hush")
    fun setHush(v: Boolean) = s.put("hush" to v)
    /** Tu voz llega con fuerza a este móvil. Pasa a falso si solo se te ha oído al dejar pasar todo el sonido. */
    fun loud() = s.yes("loud", true)
    fun setLoud(v: Boolean) = s.put("loud" to v)
    /** La última vez elegiste escuchar en la oreja. */
    fun ear() = s.yes("ear")
    fun setEar(v: Boolean) = s.put("ear" to v)
    /** Qué se oye mientras piensa: vacío, un sonido; [SAID], además te dice que te ha oído; [SILENT], nada. */
    fun thinking() = s.text("thinking")
    fun setThinking(v: String) = s.put("thinking" to v)
    /** El modelo ligero que ya ha demostrado que sabe pasar los encargos. */
    fun lightOk() = s.text("lightok")
    fun setLightOk(v: String) = s.put("lightok" to v)
    /** Milisegundos de cada paso en la última llamada. */
    fun took(step: String): Long? = (s.all["t_$step"] as? Long)?.takeIf { it > 0 }
    fun setTook(steps: Map<String, Long?>) = s.put(*steps.map { (k, v) -> "t_$k" to v }.toTypedArray())

    companion object { const val PHONE = "phone"; const val SAID = "said"; const val SILENT = "off" }
}
