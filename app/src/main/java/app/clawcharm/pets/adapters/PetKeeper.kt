package app.clawcharm.pets.adapters

import android.content.Context
import app.clawcharm.App
import app.clawcharm.conversation
import app.clawcharm.notices.Notif
import app.clawcharm.petLook
import app.clawcharm.petRoster
import app.clawcharm.petSettings
import app.clawcharm.pets.domain.PetRoster
import app.clawcharm.shared.design.choose
import java.io.File

/** Cambiar de mascota o borrarla, con todo lo que va con ella en este móvil. */
object PetKeeper {
    /** La pone, y con ella vienen su agente, su voz y lo demás que tenga a su manera. */
    fun wear(c: Context, id: String) {
        val other = id != petRoster.current()
        petRoster.choose(id); Notif.channels(c); Art.reset(c); PetService.sync(c)
        if (other) { (c.applicationContext as App).language(); conversation.follow() }
    }
    fun delete(c: Context, id: String) {
        if (id == PetRoster.LOBSTER) return
        if (petRoster.current() == id) wear(c, PetRoster.LOBSTER)
        petRoster.remove(id); petSettings.forget(id); Art.folder(c, id).deleteRecursively()
    }

    /** Antes solo cabía una y el nombre era el mismo para todas: la tuya pasa a la lista con el suyo. */
    fun migrate(c: Context) {
        val old = File(c.filesDir, "mascota"); val mine = petLook.skin() == "own"; val id = "p1"
        if (File(old, "idle.png").exists()) {
            if (!petRoster.has(id)) {
                petRoster.add(id, if (mine) petRoster.given(PetRoster.LOBSTER) else "")
                if (mine) { petRoster.rename(PetRoster.LOBSTER, ""); petRoster.choose(id) }
            }
            val to = Art.folder(c, id)
            if (!File(to, "idle.png").exists()) { to.deleteRecursively(); to.parentFile?.mkdirs(); old.renameTo(to) }
        }
        if (mine) petLook.setSkin("")
        if (!petRoster.has(petRoster.current())) petRoster.choose(PetRoster.LOBSTER)
    }
}
