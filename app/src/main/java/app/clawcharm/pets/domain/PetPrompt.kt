package app.clawcharm.pets.domain

import app.clawcharm.shared.language.tr

/** Lo que hay que pedirle a una IA de imágenes para que dibuje una mascota que valga. */
object PetPrompt {
    /** Lado de cada estado y rejilla de la imagen completa: 3 columnas por 2 filas, en el orden de [Mood]. */
    const val SIDE = 512; const val COLS = 3; const val ROWS = 2
    const val W = SIDE * COLS; const val H = SIDE * ROWS
    /** Qué hace en cada estado: sale en la pantalla y en el prompt. */
    fun pose(m: Mood) = when (m) {
        Mood.IDLE -> tr("tranquila y de frente, con la boca cerrada"); Mood.THINK -> tr("pensativa, mirando hacia arriba"); Mood.WORK -> tr("trabajando concentrada, con una herramienta")
        Mood.TALK -> tr("hablando, con la boca abierta"); Mood.ERR -> tr("apurada, algo ha salido mal"); Mood.OFF -> tr("dormida y con colores apagados")
    }

    fun write(who: String) = listOf(
        tr("Dibuja la hoja de imágenes de una mascota para una app de móvil: %s.", who.trim().trimEnd('.').ifEmpty { tr("un personaje sencillo y simpático, a tu elección") }),
        tr("Un solo archivo PNG de exactamente %s × %s píxeles, con fondo transparente. Si no puedes hacerlo transparente, usa un fondo verde liso #00FF00 y no pongas ese color en el personaje.", W, H),
        tr("Es una rejilla invisible de %s columnas y %s filas: seis casillas de %s × %s píxeles, sin líneas, sin huecos y sin texto.", COLS, ROWS, SIDE, SIDE),
        tr("Arriba, de izquierda a derecha: 1) %s; 2) %s; 3) %s.", pose(Mood.IDLE), pose(Mood.THINK), pose(Mood.WORK)),
        tr("Abajo, de izquierda a derecha: 4) %s; 5) %s; 6) %s.", pose(Mood.TALK), pose(Mood.ERR), pose(Mood.OFF)),
        tr("El mismo personaje en las seis: mismo tamaño, colores y posición, de cuerpo entero, centrado y con unos 40 píxeles libres hasta el borde de su casilla. La 1 y la 4 deben ser iguales salvo la boca, porque se alternan para que parezca que habla."),
        tr("Formas simples, contorno marcado y sin sombras en el suelo: se verá a unos 2 centímetros.")).joinToString("\n\n")
}
