package app.clawcharm.pets.domain

import app.clawcharm.shared.language.tr

/** Lo que está haciendo tu agente, contado con la cara de la mascota. */
enum class Mood(private val name0: String, private val detail0: String) {
    IDLE("Tranquila", "Sin nada pendiente"),
    THINK("Pensando", "Tu mensaje ha llegado"),
    WORK("Trabajando", "Está usando una herramienta"),
    TALK("Respondiendo", "La respuesta está llegando"),
    ERR("Algo falló", "Tócala para ver el motivo"),
    OFF("Sin conexión", "Tu equipo no responde");
    val label get() = tr(name0)
    val detail get() = tr(detail0)
}
