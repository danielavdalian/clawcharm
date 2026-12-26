// Quién puede escribir por el canal. Aquí no se importa nada de OpenClaw: son reglas, y se prueban solas.
export const ID = 'clawcharm', ACC = 'default'
/** Lo que ve el agente como remitente. Los identificadores de los móviles se quedan en la lista: no salen hacia el modelo. */
export const OWNER = 'owner', SUMMARY = 'summary'
/** La línea que hace que OpenClaw trate a [OWNER] como dueño, y solo en este canal. */
export const OWNER_ENTRY = `account:${ID}:${ACC}:${OWNER}`

/** Un rechazo. */
export const no = (code, message, more) => ({ ok: false, code, message, ...more })

const DEVICE = /^[0-9a-f]{64}$/
export const isDevice = v => typeof v === 'string' && DEVICE.test(v)
export const section = cfg => cfg?.channels?.[ID] ?? {}
/** Solo identificadores completos: un «*» o un trozo no abre la puerta. */
const list = v => Array.isArray(v) ? v.filter(isDevice) : []

/** El dispositivo que firmó la conexión, comprobado por el Gateway. Si OpenClaw deja de darlo, no entra nadie. Nunca sale de los parámetros. */
export const deviceOf = client => { const id = client?.internal?.operatorDeviceTokenIdentity?.deviceId; return isDevice(id) ? id : null }

/** Lo que puede hacer un dispositivo: [OWNER], dar órdenes; [SUMMARY], pedir el resumen; null, nada. */
export function roleOf(cfg, id) {
  const s = section(cfg); if (!isDevice(id) || s.enabled === false) return null
  return list(s.allowFrom).includes(id) ? OWNER : list(s.summaryFrom).includes(id) ? SUMMARY : null
}
export const ownerKnown = cfg => (cfg?.commands?.ownerAllowFrom ?? []).includes(OWNER_ENTRY)
/** Las conexiones sin huella de los móviles: las mismas llaves con las que llegan los avisos. */
export const phones = cfg => list(section(cfg).summaryFrom)

/** Apunta un móvil. [paired]: los que siguen emparejados, si se sabe; los demás se van de las listas. */
export function addPhone(d, { owner, companion, paired }) {
  const c = ((d.channels ??= {})[ID] ??= {}); const alive = id => !paired || paired.includes(id)
  const add = (now, id) => [...new Set([...list(now).filter(alive), ...(id ? [id] : [])])]
  c.allowFrom = add(c.allowFrom, owner).filter(id => id !== companion)
  c.summaryFrom = add(c.summaryFrom, companion).filter(id => id !== owner)
  const o = (d.commands ??= {}).ownerAllowFrom ?? []; if (!o.includes(OWNER_ENTRY)) d.commands.ownerAllowFrom = [...o, OWNER_ENTRY]
}
/** Quita un móvil. Sin ninguno, la configuración vuelve a estar como antes. */
export function dropPhone(d, ids) {
  const c = d.channels?.[ID]; if (!c) return
  for (const k of ['allowFrom', 'summaryFrom']) if (c[k]) c[k] = list(c[k]).filter(id => !ids.includes(id))
  if (c.allowFrom?.length || !d.commands?.ownerAllowFrom) return
  const o = d.commands.ownerAllowFrom.filter(e => e !== OWNER_ENTRY); if (o.length) d.commands.ownerAllowFrom = o; else delete d.commands.ownerAllowFrom
}
/** Si apuntarlo cambiaría algo. Volver a escribir lo mismo haría que OpenClaw recargara sus canales sin motivo. */
export const needsPhone = (cfg, { owner, companion }) => roleOf(cfg, owner) !== OWNER || (companion ? roleOf(cfg, companion) !== SUMMARY : false) || !ownerKnown(cfg)

/** El agente principal. Con varios agentes y ninguno marcado, OpenClaw no elige y da error: entonces, el de sus propias tareas o el primero. */
export const mainAgentOf = (cfg, resolve, list) => {
  try { return resolve(cfg) } catch {}
  const ids = list(cfg), own = cfg?.agents?.defaults?.systemAgent?.agentId; return ids.includes(own) ? own : ids.includes('main') ? 'main' : ids[0]
}
