package app.clawcharm.pets.domain

import app.clawcharm.shared.storage.Store

/** Cómo y dónde se ve la mascota en este móvil. */
class PetLook(private val s: Store) {
    /** Flota sobre las demás apps. */
    fun shown() = s.yes("pet")
    fun setShown(v: Boolean) = s.put("pet" to v)
    /** En tanto por ciento. */
    fun size() = s.number("petsize", 100)
    fun setSize(v: Int) = s.put("petsize" to v.coerceIn(MIN, MAX))
    /** Lado y altura relativa, para que siga en su sitio al girar el móvil. */
    fun spot() = s.yes("right", true) to (s.all["y"] as? Float ?: .55f)
    fun setSpot(right: Boolean, y: Float) = s.put("right" to right, "y" to y)
    /** El color de la langosta. */
    fun skin() = s.text("skin")
    fun setSkin(v: String) = s.put("skin" to v)
    /** El widget enseña lo que ha contestado. */
    fun widgetText() = s.yes("wtext")
    fun setWidgetText(v: Boolean) = s.put("wtext" to v)

    companion object { const val MIN = 40; const val MAX = 160 }
}
