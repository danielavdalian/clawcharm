package app.clawcharm.chat

import org.json.JSONObject

/** Datos de presentación, nunca mensajes ni contexto para el agente. */
data class CallCard(val key: String, val id: String, val at: Long, val duration: String, val state: State, val summary: String = "") {
    enum class State { PENDING, READY, FAILED }
    fun row() = Msg(false, summary, at = at, call = this)

    companion object {
        fun read(p: JSONObject): CallCard? {
            val state = when (p.optString("state")) { "pending" -> State.PENDING; "ready" -> State.READY; "failed" -> State.FAILED; else -> return null }
            val key = p.optString("sessionKey"); val id = p.optString("id"); val at = p.optLong("at"); val duration = p.optString("duration")
            val text = p.optString("text").trim()
            if (key.isEmpty() || id.isEmpty() || at <= 0 || duration.isEmpty() || (state == State.READY && text.isEmpty())) return null
            return CallCard(key, id, at, duration, state, if (state == State.READY) text else "")
        }
    }
}

internal class CallCards {
    private val rows = LinkedHashMap<Pair<String, String>, Msg>()
    fun put(card: CallCard): Boolean {
        val id = card.key to card.id; val old = rows[id]?.call
        val atSamePlace = if (old == null) card else card.copy(at = old.at)
        if (old == atSamePlace || old != null && old.state != CallCard.State.PENDING && card.state == CallCard.State.PENDING) return false
        rows[id] = atSamePlace.row()
        return true
    }
    fun clear() = rows.clear()
    fun merge(messages: List<Msg>, key: String, since: Long): List<Msg> {
        val calls = rows.values.filter { it.call?.key == key && it.at >= since }.sortedBy { it.at }
        if (calls.isEmpty()) return messages
        return buildList {
            var i = 0
            for (m in messages) {
                while (i < calls.size && m.seenAt > calls[i].at) add(calls[i++])
                add(m)
            }
            addAll(calls.drop(i))
        }
    }
}
