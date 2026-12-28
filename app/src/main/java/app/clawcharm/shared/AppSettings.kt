package app.clawcharm.shared

import app.clawcharm.shared.design.text
import app.clawcharm.shared.storage.Store

/** Ajustes de la app en este móvil. */
class AppSettings(private val s: Store) {
    /** Idioma de la app: vacío, el del móvil. */
    fun uiLang() = s.text("lang")
    fun setUiLang(v: String) = s.put("lang" to v)
    /** Si un permiso ya se ha pedido una vez, Android puede no volver a preguntar. */
    fun askedNotif() = s.yes("notif")
    fun setAskedNotif() = s.put("notif" to true)
    fun askedMic() = s.yes("mic")
    fun setAskedMic() = s.put("mic" to true)
    /** Has dicho que ahora no quieres que tu agente te conteste con audios: no se vuelve a ofrecer en Inicio. */
    fun noAloud() = s.yes("noaloud")
    fun setNoAloud(v: Boolean) = s.put("noaloud" to v)
    /** Lo mismo con decir en qué idioma hablas, para cada servicio e idioma. */
    fun noTongue(key: String) = key in s.text("notongue").split(' ')
    fun setNoTongue(key: String) = s.put("notongue" to (s.text("notongue").split(' ').filter { it.isNotEmpty() } + key).distinct().joinToString(" "))
    /** Lo mismo con el canal. */
    fun noChannel() = s.yes("nochannel")
    fun setNoChannel(v: Boolean) = s.put("nochannel" to v)
}
