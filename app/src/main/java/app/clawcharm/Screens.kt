package app.clawcharm

import app.clawcharm.lock.Lock
import app.clawcharm.shared.Changes
import app.clawcharm.shared.openclaw.OpenClaw

/** Qué pantallas de la app están abiertas. De eso depende qué conexiones hacen falta y si la mascota estorba. */
object Screens {
    var main = false
        set(v) { field = v; OpenClaw.tidy(); Changes.tell() }
    var chat = false
        set(v) { field = v; conversation.open = v; if (!v) Lock.touch(); OpenClaw.tidy(); Changes.tell() }
    /** Con la llamada en pantalla no hace falta la mascota flotante. */
    var call = false
        set(v) { field = v; Changes.tell() }
}
