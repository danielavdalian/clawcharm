package app.clawcharm.pets.ports

import app.clawcharm.pets.domain.Pet

/** Donde se guarda la lista de las mascotas que has subido. */
interface PetShelf {
    fun load(): List<Pet>
    fun save(pets: List<Pet>)
}
