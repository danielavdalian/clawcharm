// Lo que sale hacia la app y OpenClaw no guarda en la conversación: los botones, lo que has contestado y los archivos.
import { randomUUID } from 'node:crypto'
import { loadOutboundMediaFromUrl, resolveOutboundMediaAccessForConfig } from 'openclaw/plugin-sdk/outbound-media'
import { besideText, cardOf, shown, unsaid } from './cards.js'
import { createFiles } from './files.js'

/** [records], [answers]: almacenes de OpenClaw. [blobs], [originals], [load]: los de [createFiles]. */
export function createOutbox({ records, answers, blobs, originals, load = loadOutboundMediaFromUrl }) {
  const store = createFiles({ blobs, originals, load })
  return {
    /** Guarda un mensaje y devuelve lo que ve la app. El que solo trae texto ya está en la conversación y no se guarda, salvo la respuesta a una orden, [said]: esas OpenClaw no las apunta. [origins]: de qué archivo salió cada uno de [media], si OpenClaw no da el del agente. [repeat]: el texto ya dice lo que la tarjeta. [page]: un gráfico, { title, html }. */
    async add({ id = randomUUID(), sessionKey, runId, said = '', text = '', presentation, repeat = false, media = [], origins = [], how, page }) {
      const whole = cardOf(presentation), part = repeat && text.trim() ? besideText(whole) : whole, card = part && unsaid(part.blocks, text).length ? part : null, files = []; for (const [i, u] of media.entries()) files.push(await store.keep(u, how, origins[i])); if (page) files.push(await store.page(page.title, page.html))
      const r = { sessionKey, at: Date.now(), text: text.slice(0, 20_000), ...(runId ? { runId } : {}), ...(said ? { said: said.slice(0, 2000) } : {}), ...(card ?? {}), ...(files.length ? { files } : {}) }
      const kept = Boolean(card || files.length || said); if (kept) await records.register(id, r)
      return { kept, message: shown(id, r) }
    },
    /** Los últimos. Con [since], todos los que se guardan desde esa hora: hacen falta al leer hacia atrás. */
    async list(sessionKey, since) {
      const all = (await records.entries()).filter(e => e.value.sessionKey === sessionKey).sort((a, b) => a.value.at - b.value.at), mine = since === undefined ? all.slice(-60) : all.filter(e => e.value.at >= since)
      return Promise.all(mine.map(async e => shown(e.key, e.value, e.value.buttons?.length ? await answers.lookup(e.key) : undefined)))
    },
    get: id => records.lookup(id),
    part: store.part,
  }
}
/** Los permisos con los que se lee un archivo: los del envío o, si es una respuesta, los de la configuración. */
export const reading = (ctx, cfg) => ctx ? { mediaAccess: ctx.mediaAccess, mediaLocalRoots: ctx.mediaLocalRoots, mediaReadFile: ctx.mediaReadFile } : { mediaAccess: resolveOutboundMediaAccessForConfig(cfg) }
