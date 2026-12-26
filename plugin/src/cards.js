// Los mensajes con botones: qué se guarda, qué ve la app y qué recibe el agente al pulsar.
const str = v => typeof v === 'string' ? v.trim() : ''
const LINK = /^https?:\/\//i

/** Qué hace un botón al pulsarlo. Lo que la app no sabe hacer (aprobaciones, preguntas de OpenClaw, miniaplicaciones sin dirección) devuelve null. */
function actionOf(b) {
  const a = b.action
  if (a) switch (a.type) {
    case 'callback': return str(a.value) ? { send: 'callback', value: a.value } : null
    case 'command': return str(a.command).startsWith('/') ? { send: 'command', value: a.command.trim() } : null
    case 'url': case 'web-app': return LINK.test(str(a.url)) ? { url: a.url.trim() } : null
    default: return null
  }
  const url = str(b.url) || str(b.webApp?.url) || str(b.web_app?.url)
  return url ? (LINK.test(url) ? { url } : null) : str(b.value) ? { send: 'callback', value: b.value } : null
}

/** Pasa lo que manda OpenClaw a los cuatro bloques que pinta la app. Lo demás se queda en texto. Devuelve null si no hay nada que enseñar. */
export function cardOf(p) {
  if (!p || !Array.isArray(p.blocks)) return null
  const blocks = [], buttons = []
  if (str(p.title)) blocks.push({ type: 'text', text: `**${p.title.trim()}**` })
  for (const b of p.blocks) {
    if (b?.type === 'text' || b?.type === 'context') { if (str(b.text)) blocks.push({ type: b.type, text: b.text }) }
    else if (b?.type === 'divider') blocks.push({ type: 'divider' })
    else if (b?.type === 'buttons' && Array.isArray(b.buttons)) {
      const row = [], plain = []
      for (const x of b.buttons) {
        const label = str(x?.label), act = x && !x.disabled ? actionOf(x) : null; if (!label) continue
        if (!act) { plain.push(label); continue }
        row.push({ n: buttons.length, label, style: str(x.style) || 'secondary', ...(act.url ? { url: act.url } : {}), ...(x.reusable ? { reusable: true } : {}) }); buttons.push({ label, ...act, ...(x.reusable ? { reusable: true } : {}) })
      }
      if (plain.length) blocks.push({ type: 'context', text: plain.join(' · ') })
      if (row.length) blocks.push({ type: 'buttons', buttons: row })
    }
  }
  return blocks.length ? { blocks, buttons } : null
}

const bare = s => str(s).replace(/[*_`#>]/g, '').replace(/\s+/g, ' ').trim().toLowerCase()
/** Los bloques sin lo que ya dice el texto del mensaje: los agentes suelen poner la misma pregunta en los dos sitios. */
export function unsaid(blocks, text) {
  const said = new Set([text, ...str(text).split('\n')].map(bare).filter(Boolean)), left = blocks.filter(b => !b.text || !said.has(bare(b.text)))
  // Una raya solo separa si tiene algo a los dos lados.
  return left.filter((b, i) => b.type !== 'divider' || i > 0 && i < left.length - 1 && left[i - 1].type !== 'divider')
}

/** Cuando el texto ya cuenta lo mismo que la tarjeta, de ella solo hacen falta los botones. */
export const besideText = card => { const blocks = card?.blocks.filter(b => b.type === 'buttons') ?? []; return blocks.length ? { ...card, blocks } : null }

/** El texto que recibe el agente. [decode]: agentControlText, de OpenClaw. Un valor nunca se convierte en orden, aunque empiece por «/». */
export const saidBy = (button, decode) => button.send === 'command' ? button.value : decode(button.value) ?? `callback_data: ${button.value}`

/** Lo que se cuenta de un mensaje en un aviso. */
export const brief = m => m.text || m.blocks?.find(b => b.text)?.text.replaceAll('**', '') || m.files?.[0]?.name || ''

/** Lo que ve la app: ni valores ni órdenes, solo etiquetas. */
export const shown = (id, r, answer) => ({ id, sessionKey: r.sessionKey, at: r.at, text: r.text, ...(r.runId ? { runId: r.runId } : {}), ...(r.said ? { said: r.said } : {}), ...(r.blocks ? { blocks: unsaid(r.blocks, r.text) } : {}), ...(r.files ? { files: r.files } : {}), ...(answer ? { answer: { n: answer.n, label: answer.label } } : {}) })
