// Que cada mensaje llegue al agente una sola vez, aunque la app lo repita, se corte la red o se reinicie OpenClaw.
import { no } from './access.js'

/** [claims]: un almacén de OpenClaw, que sobrevive a un reinicio. Cada resultado es { ok, ... }. */
export function createOnce(claims) {
  const live = new Map()
  return async function once(key, run) {
    const going = live.get(key); if (going) { const r = await going; return r.ok ? { ...r, duplicate: true } : r }
    const work = (async () => {
      if (!(await claims.registerIfAbsent(key, { state: 'going' }))) {
        const old = await claims.lookup(key)
        if (old?.state === 'done') return { ...old.result, duplicate: true }
        // Se empezó en otro arranque y no se sabe si llegó. Repetirlo podría dar la orden dos veces: que decida quien la dio.
        if (old) return no('UNAVAILABLE', 'OpenClaw restarted while receiving this message. Check the chat before sending it again.', { unsure: true })
      }
      let r; try { r = await run() } catch (e) { r = no('UNAVAILABLE', String(e?.message ?? e).split('\n')[0]) }
      if (r.ok) await claims.register(key, { state: 'done', result: r }); else await claims.delete(key)
      return r
    })()
    live.set(key, work)
    try { return await work } finally { live.delete(key) }
  }
}
