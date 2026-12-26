// De qué archivo salió cada foto de una respuesta. OpenClaw entrega al canal una copia ya reducida y no dice de cuál: se sabe por la ruta que el agente escribió en la conversación.
const MINUTE = 60_000, COPY = /[\\/]media[\\/]outbound[\\/](?:([^\\/]*)---)?[0-9a-f]{8}-[0-9a-f-]{27}(?:\.\w+)?$/i
const nameOf = url => { const n = /^https?:/i.test(url) ? url.split(/[?#]/)[0] : url, last = n.split(/[\\/]/).pop(); try { return decodeURIComponent(last) } catch { return last } }
/** Para comparar nombres: OpenClaw cambia los signos raros por «_». */
const plain = s => s.normalize('NFC').replace(/[^\p{L}\p{N}.-]+/gu, '_'), stem = s => s.replace(/\.\w+$/, '')

/** Es una copia de OpenClaw, no el archivo del agente. */
export const isCopy = url => COPY.test(url)

/** [read]: las rutas que hay en un texto del agente, leídas como lo hace OpenClaw. [ours]: si una conversación es de este canal. */
export function createSources({ read, ours, now = Date.now }) {
  const said = new Map()   // conversación → lo último que ha escrito el agente con archivos, lo más nuevo primero
  return {
    /** Algo se ha escrito en una conversación. Solo cuenta lo que dice el agente: una ruta que escribas tú, o que salga de una herramienta, no vale. */
    hear({ sessionKey, runId, message }) {
      if (message?.role !== 'assistant' || !ours(sessionKey)) return
      const texts = typeof message.content === 'string' ? [message.content] : (Array.isArray(message.content) ? message.content : []).flatMap(b => b?.type === 'text' && typeof b.text === 'string' ? [b.text] : [])
      const urls = [...new Set(texts.flatMap(t => t.includes('MEDIA:') ? read(t) : []))]; if (!urls.length) return
      said.set(sessionKey, [{ runId: runId ?? message.__openclaw?.runId, urls, at: now() }, ...(said.get(sessionKey) ?? []).filter(m => now() - m.at < 10 * MINUTE)].slice(0, 20))
    },
    /** El archivo del que salió cada copia de [copies], o null si no se sabe. [names]: los nombres que da OpenClaw. [any]: si en esa respuesta no está, vale la última que lo nombró. Ante la duda no se adivina: con dos archivos del mismo nombre, solo si han llegado los dos. */
    find(sessionKey, runId, copies, names = [], any = !runId) {
      const all = (said.get(sessionKey) ?? []).filter(m => now() - m.at < 10 * MINUTE), mine = all.filter(m => runId && m.runId === runId), list = mine.length ? mine : any ? all : []
      const label = copies.map((c, i) => names[i] ? { full: plain(names[i]) } : { stem: plain(COPY.exec(c)?.[1] ?? '') })
      const same = (l, url) => l.full ? plain(nameOf(url)) === l.full : Boolean(l.stem) && stem(plain(nameOf(url))) === l.stem
      return copies.map((_, i) => {
        const urls = list.map(m => m.urls.filter(u => same(label[i], u))).find(u => u.length) ?? [], twins = label.flatMap((l, j) => JSON.stringify(l) === JSON.stringify(label[i]) ? [j] : [])
        return urls.length === 1 ? urls[0] : urls.length === twins.length ? urls[twins.indexOf(i)] ?? null : null
      })
    },
  }
}
