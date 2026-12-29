// Por dónde sigue la conversación hacia atrás.
// Al empezar una nueva, OpenClaw solo enseña los últimos mensajes de antes, aunque los guarda todos. Los demás se los puede pedir la app, pero tiene que decirle junto a qué mensaje: es lo que se busca aquí. El texto no pasa por el complemento.

/** Lo que se lee de una vez, y lo máximo que admite OpenClaw para un mensaje enorme. */
const COUNT = 1000, BYTES = 4_000_000, MOST = 64 * 1024 * 1024

/** Algo que se ve en el chat: lo que escribiste, o una respuesta con texto. */
const seen = m => m?.role === 'user' || m?.role === 'assistant' && (typeof m.content === 'string' ? m.content.trim() !== '' : (m.content ?? []).some(c => c?.type === 'text' && c.text?.trim()))

/** [read]: cómo lee OpenClaw una conversación desde el principio, a trozos y siguiendo por donde iba. */
export function createEarlier({ read }) {
  /** De cada conversación: [ids], los nombres de los mensajes que se ven, en orden; [at], cuántos de esos hay antes de cada uno; [cursor], por dónde se va leyendo. Solo se guarda en memoria. */
  const known = new Map()
  const fresh = sessionId => ({ sessionId, cursor: undefined, ids: [], at: new Map() })
  const fill = async ({ agentId, sessionKey, sessionId }) => {
    let k = known.get(sessionKey), maxBytes = BYTES, afresh = 0; if (k?.sessionId !== sessionId) k = fresh(sessionId)
    for (;;) {
      const r = await read({ agentId, sessionKey, sessionId, cursor: k.cursor, maxMessages: COUNT, maxBytes })
      if (r.kind === 'missing') { k = fresh(sessionId); break }
      if (r.kind === 'unavailable') throw new Error(`history: ${r.reason}`)
      // La conversación se ha vuelto a escribir: los nombres de antes ya no valen.
      if (r.kind === 'reset') { if (++afresh > 3) throw new Error(`history: ${r.reason}`); k = { ...fresh(sessionId), cursor: r.cursor }; continue }
      // Los que no se ven también cuentan para saber dónde se está, pero junto a ellos no se puede leer.
      for (const e of r.entries) if (!k.at.has(e.entryId)) { k.at.set(e.entryId, k.ids.length); if (seen(e.message)) k.ids.push(e.entryId) }
      k.cursor = r.cursor; if (!r.hasMore) break
      if (!r.entries.length) { if (!r.requiredBytes || r.requiredBytes > MOST || r.requiredBytes <= maxBytes) throw new Error('history: a message is too large'); maxBytes = r.requiredBytes } else maxBytes = BYTES
    }
    known.set(sessionKey, k); return k
  }
  /** Una detrás de otra: dos lecturas a la vez apuntarían lo mismo dos veces. */
  let last = Promise.resolve()
  return {
    /** El mensaje que va justo antes de [id] o, sin él, el último. Null si no hay ninguno o no se conoce [id]. */
    before({ id, ...who }) {
      const r = last.then(async () => { const k = await fill(who), n = id === undefined ? k.ids.length : k.at.get(id) ?? 0; return k.ids[n - 1] ?? null })
      last = r.catch(() => {}); return r
    },
  }
}
