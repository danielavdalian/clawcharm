package app.clawcharm.chat

import app.clawcharm.shared.design.text
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.storage.Store

/** [isUsual]: si un texto es la petición de siempre, en cualquiera de los idiomas de la app. */
class ChatSettings(private val s: Store, private val isUsual: (String) -> Boolean) {
    /** Lo que pide el botón Resumen del widget. Mientras no lo cambies, va en el idioma de la app. */
    fun quick() = if ("quick" in s) s.text("quick") else tr(USUAL)
    fun setQuick(v: String) = s.put("quick" to v.trim().takeIf { it.isNotEmpty() && !isUsual(it) })
    companion object { const val USUAL = "Hazme un resumen del día en tres o cuatro frases." }
}
