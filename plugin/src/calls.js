// Las fichas de llamadas son solo para la app: nunca se escriben en el historial del agente.
import { no } from './access.js'

const WAIT = 90_000
export function createCallSummaries({ records, complete, announce, later, now = Date.now, timeout = WAIT }) {
  const active = new Set()
  const finish = (card, text) => ({ ...card, state: text ? 'ready' : 'failed', ...(text ? { text } : {}) })
  return {
    async start({ sessionKey, id, duration, prompt }) {
      if (typeof duration !== 'string' || !/^\d{1,4}:\d{2}(?::\d{2})?$/.test(duration) ||
          typeof prompt !== 'string' || !prompt.trim() || prompt.length > 10_000) {
        return no('INVALID_REQUEST', 'duration and prompt are required')
      }
      const key = `${sessionKey}#${id}`, card = { sessionKey, id, at: now(), duration, state: 'pending' }
      if (!await records.registerIfAbsent(key, card)) return { ok: true }
      active.add(key)
      announce(card)
      later(async () => {
        let text = ''
        const stop = new AbortController(); let timer
        try {
          const result = await Promise.race([
            complete({ prompt, signal: stop.signal }),
            new Promise(resolve => { timer = setTimeout(() => { stop.abort(); resolve(null) }, timeout); timer.unref?.() }),
          ])
          if (!stop.signal.aborted && result?.stopReason !== 'error' && result?.stopReason !== 'aborted' && typeof result?.text === 'string') text = result.text.trim().slice(0, 4000)
        } catch { /* No se registra lo que se dijo en la llamada. */ }
        finally { clearTimeout(timer) }
        const done = finish(card, text)
        try { await records.register(key, done); announce(done) }
        finally { active.delete(key) }
      })
      return { ok: true }
    },
    async list(sessionKey, since) {
      return (await records.entries()).filter(({ value }) => value.sessionKey === sessionKey && value.at >= since)
        .map(({ key, value }) => value.state === 'pending' && !active.has(key) ? finish(value, '') : value)
    },
  }
}
