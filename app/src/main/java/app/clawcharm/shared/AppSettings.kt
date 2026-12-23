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
}
