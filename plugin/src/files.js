// Los archivos que manda el agente: se guardan en OpenClaw y la app los baja a trozos.
import { randomUUID } from 'node:crypto'

export const MAX_FILE = 25 * 1024 * 1024, PART = 512 * 1024
const KINDS = ['audio', 'image', 'video'], nameOf = url => { try { return decodeURIComponent(url.split(/[?#]/)[0].split(/[\\/]/).pop()) } catch { return '' } }

/** [blobs]: el almacén de archivos. [originals]: el de fotos sin reducir. [load]: lee un archivo con los permisos de quien lo envía. */
export function createFiles({ blobs, originals, load }) {
  let last   // el archivo que se está bajando a trozos
  async function store(where, f, url) {
    const id = randomUUID(), mimeType = f.contentType ?? 'application/octet-stream', kind = KINDS.find(k => mimeType.startsWith(k + '/')) ?? 'file'
    const meta = { name: (f.fileName || nameOf(url) || 'archivo').slice(0, 120), mimeType, kind }; await where.register(id, f.buffer, meta)
    return { id, ...meta, size: f.buffer.length }
  }
  /**
   * OpenClaw reduce las fotos grandes. Esa copia es la que se ve en el chat; la original se guarda aparte, para descargarla.
   * [origin]: el archivo del agente y con qué permisos se lee, { url, how }; null si no se sabe cuál es. [whole]: lo que se ve ya es la original. Sin [original] ni [whole], puede ser una copia reducida.
   */
  async function keep(url, how, origin = { url, how }) {
    const f = await load(url, { maxBytes: MAX_FILE, ...how }), kept = await store(blobs, f, url)
    if (kept.kind !== 'image') return kept
    try {
      const o = origin && await load(origin.url, { maxBytes: MAX_FILE, ...origin.how, optimizeImages: false })
      if (o?.contentType?.startsWith('image/')) return o.buffer.equals(f.buffer) ? { ...kept, whole: true } : { ...kept, original: await store(originals, o, origin.url) }
    } catch { /* ya no está, pesa demasiado o el agente no puede leerla */ }
    return kept
  }
  return {
    keep,
    /** Un gráfico: la página, tal como la ha montado OpenClaw. */
    async page(title, html) {
      const id = randomUUID(), bytes = Buffer.from(html), meta = { name: String(title).trim().slice(0, 120) || 'Gráfico', mimeType: 'text/html', kind: 'widget' }
      if (bytes.length > MAX_FILE) throw new Error('the widget is too large'); await blobs.register(id, bytes, meta); return { id, ...meta, size: bytes.length }
    },
    /** Un trozo de un archivo, para no atascar la conexión con uno grande. */
    async part(id, offset) {
      if (last?.id !== id) { const b = await blobs.lookup(id) ?? await originals.lookup(id); if (!b) return null; clearTimeout(last?.timer); last = { id, bytes: Buffer.from(b.bytes), timer: setTimeout(() => { last = undefined }, 60_000) }; last.timer.unref?.() }
      const { bytes } = last; return offset > bytes.length ? null : { data: bytes.subarray(offset, offset + PART).toString('base64'), size: bytes.length }
    },
  }
}
