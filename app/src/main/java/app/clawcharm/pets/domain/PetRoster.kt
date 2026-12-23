package app.clawcharm.pets.domain

import app.clawcharm.pets.ports.PetShelf
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.storage.Store

class Pet(val id: String, val name: String)

/** Tus mascotas: la langosta, que siempre está, y las que subes. Cada una con su nombre. */
class PetRoster(private val s: Store, private val shelf: PetShelf) {
    /** La que tienes puesta: vacío, la langosta. */
    fun current() = s.text("petid")
    fun choose(id: String) = s.put("petid" to id)
    fun all(): List<String> = listOf(LOBSTER) + shelf.load().map { it.id }
    fun has(id: String) = id == LOBSTER || shelf.load().any { it.id == id }

    /** El que le has puesto tú; vacío si no le has puesto ninguno. */
    fun given(id: String) = if (id == LOBSTER) s.text("petname") else shelf.load().firstOrNull { it.id == id }?.name.orEmpty()
    fun usual(id: String) = if (id == LOBSTER) "Langosta" else tr("Mi mascota")
    fun name(id: String = current()) = given(id).ifEmpty { usual(id) }

    fun rename(id: String, name: String) {
        val n = tidy(id, name)
        if (id == LOBSTER) s.put("petname" to n) else shelf.save(shelf.load().map { if (it.id == id) Pet(id, n) else it })
    }
    fun add(id: String, name: String) = shelf.save(shelf.load().filter { it.id != id } + Pet(id, tidy(id, name)))
    fun remove(id: String) = shelf.save(shelf.load().filter { it.id != id })

    private fun tidy(id: String, v: String) = v.replace(Regex("\\s+"), " ").trim().take(NAME_MAX).trim().takeIf { it != usual(id) }.orEmpty()

    companion object { const val LOBSTER = ""; const val NAME_MAX = 24 }
}
