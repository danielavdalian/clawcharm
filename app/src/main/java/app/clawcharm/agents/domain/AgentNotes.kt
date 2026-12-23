package app.clawcharm.agents.domain

import app.clawcharm.shared.storage.Store

/** Lo que la app apunta de cada agente. */
class AgentNotes(private val s: Store) {
    /** Los que se han creado desde esta app. */
    fun made() = s.set("made")
    fun addMade(id: String) = s.put("made" to made() + id)
    fun dropMade(id: String) = s.put("made" to made() - id, "how_$id" to null, "lighthow_$id" to null, "own_$id" to null, "asks_$id" to null)
    /** A quién puede consultar, según la última vez que se miró; vacío si no se sabe. */
    fun asks(id: String) = s.text("asks_$id")
    fun setAsks(id: String, who: String) = s.put("asks_$id" to who)
}
