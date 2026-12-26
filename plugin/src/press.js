// Pulsar un botón: el agente recibe la respuesta una sola vez, aunque se pulse dos veces, desde dos móviles o se corte la red.
import { no } from './access.js'
import { saidBy } from './cards.js'

/** [say]: manda al agente ese texto con ese nombre, una sola vez. */
export function createPress({ outbox, answers, decode, say }) {
  return async function press({ id, n, key }) {
    const r = await outbox.get(id), b = r?.buttons?.[n]
    if (!b?.send) return no('INVALID_REQUEST', 'unknown button')
    const text = saidBy(b, decode), mine = { n, label: b.label }
    if (b.reusable) return { ...await say({ sessionKey: r.sessionKey, id: `press:${id}:${n}:${key}`, text }), answer: mine, again: true }
    // Quien llega primero se queda con la pregunta; a los demás se les dice qué se contestó.
    if (!(await answers.registerIfAbsent(id, mine))) { const a = await answers.lookup(id); if (a && a.n !== n) return { ok: true, sessionKey: r.sessionKey, duplicate: true, answer: a } }
    const sent = await say({ sessionKey: r.sessionKey, id: `press:${id}`, text })
    // Si no ha llegado al agente, se puede volver a pulsar. Si no se sabe, no.
    if (!sent.ok && !sent.unsure) await answers.delete(id)
    return { ...sent, answer: mine }
  }
}
