// Los ficheros que adjuntas: llegan a trozos, para no atascar la conexión, y esperan aquí hasta que sale el mensaje que los lleva.
import { no } from './access.js'

/** Lo que cabe en un fichero, en todos los de un mensaje y en un trozo. */
export const MAX_FILE = 25 * 1024 * 1024, MAX_ALL = 50 * 1024 * 1024, MAX_COUNT = 10, MAX_PART = 1024 * 1024
/** Cuánto se guarda uno del que no se sabe nada más. Solo está en memoria. */
const KEEP = 10 * 60_000, KINDS = ['audio', 'image', 'video', 'file']

/** Cada fichero es del dispositivo que lo sube: otro no puede ni verlo ni usarlo. [now]: la hora, para las pruebas. */
export function createUploads({ now = Date.now } = {}) {
  const all = new Map(), name = (device, id) => `${device}:${id}`
  const tidy = () => { for (const [k, u] of all) if (now() - u.at > KEEP) all.delete(k) }
  return {
    /** Un trozo. Contesta cuánto tiene ya: si se corta la conexión, la app sigue desde ahí. */
    part(device, { id, size, offset, data }) {
      tidy(); const k = name(device, id); let u = all.get(k)
      if (!Number.isInteger(size) || size <= 0 || size > MAX_FILE) return no('INVALID_REQUEST', 'upload: file too large or empty')
      if (!Number.isInteger(offset) || offset < 0 || typeof data !== 'string' || data.length > MAX_PART * 4 / 3 + 4) return no('INVALID_REQUEST', 'upload: offset and data are required')
      if (!u) {
        const mine = [...all].filter(([x]) => x.startsWith(device + ':')).map(([, x]) => x)
        if (mine.length >= 2 * MAX_COUNT || mine.reduce((n, x) => n + x.size, size) > MAX_ALL) return no('INVALID_REQUEST', 'upload: too many files at once')
        u = { size, got: 0, parts: [], at: now() }; all.set(k, u)
      }
      if (u.size !== size) return no('INVALID_REQUEST', 'upload: size changed')
      u.at = now(); if (offset !== u.got) return { ok: true, got: u.got }
      const b = Buffer.from(data, 'base64'); if (u.got + b.length > size) return no('INVALID_REQUEST', 'upload: more data than announced')
      if (b.length) { u.parts.push(b); u.got += b.length } return { ok: true, got: u.got }
    },
    /** El fichero entero, o null si no está o le falta algo. Se queda hasta [drop]: el mensaje puede repetirse. */
    take(device, id) { tidy(); const u = all.get(name(device, id)); return u && u.got === u.size ? (u.parts = [Buffer.concat(u.parts)])[0] : null },
    drop(device, ids) { for (const id of ids) all.delete(name(device, id)) },
    /** Un móvil que se da de baja no deja nada. */
    forget(device) { for (const k of all.keys()) if (k.startsWith(device + ':')) all.delete(k) },
  }
}

/** Los archivos que acompañan al mensaje, ya decodificados, o por qué no valen. Vienen dentro del mensaje o ya subidos a trozos: de eso se encarga [take]. */
export function readFiles(list, take = () => null) {
  if (list === undefined || list === null) return { files: [] }
  if (!Array.isArray(list) || list.length > MAX_COUNT) return { error: `attachments: expected at most ${MAX_COUNT} files` }
  const files = []; let all = 0
  for (const a of list) {
    const up = typeof a?.upload === 'string'
    if (!up && typeof a?.content !== 'string' || typeof a.mimeType !== 'string' || !KINDS.includes(a.type)) return { error: 'attachments: type, mimeType and content are required' }
    if (!up && a.content.length > MAX_FILE * 4 / 3 + 4) return { error: 'attachments: file too large' }
    // Con estas palabras, la app sabe que tiene que volver a subirlo.
    const data = up ? take(a.upload) : Buffer.from(a.content, 'base64'); if (!data) return { error: 'unknown upload' }; if (!data.length) return { error: 'attachments: empty file' }
    if ((all += data.length) > MAX_ALL) return { error: 'attachments: too large' }
    files.push({ data, mimeType: a.mimeType, kind: a.type, name: typeof a.fileName === 'string' ? a.fileName : undefined, durationMs: Number.isFinite(a.durationMs) ? a.durationMs : undefined })
  }
  return { files }
}
