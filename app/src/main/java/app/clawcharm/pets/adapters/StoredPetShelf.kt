package app.clawcharm.pets.adapters

import app.clawcharm.pets.domain.Pet
import app.clawcharm.pets.ports.PetShelf
import app.clawcharm.shared.design.text
import app.clawcharm.shared.storage.Store
import org.json.JSONArray
import org.json.JSONObject

class StoredPetShelf(private val s: Store) : PetShelf {
    override fun load(): List<Pet> = runCatching {
        val l = JSONArray(s.text("pets"))
        (0 until l.length()).map { l.getJSONObject(it) }.map { Pet(it.getString("id"), it.optString("name")) }
    }.getOrDefault(emptyList())
    override fun save(pets: List<Pet>) = s.put("pets" to JSONArray(pets.map { JSONObject().put("id", it.id).put("name", it.name) }).toString())
}
