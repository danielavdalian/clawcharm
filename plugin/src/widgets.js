// Los gráficos que tu agente dibuja con «show_widget»: páginas pequeñas, en HTML o SVG, que la app enseña dentro del chat y sin conexión.
import { ID, phones, section } from './access.js'

/** Lo más que puede ocupar lo que escribe el agente. */
export const MAX_PAGE = 1024 * 1024

/** Lo que lee el agente antes de dibujar. Sustituye a las indicaciones de OpenClaw, que dan por hecho que hay conexión. */
export const GUIDE = [
  'The widget appears inside the chat of the Clawcharm app, on the user\'s phone: about 330 CSS px wide. Stack columns, and keep it under about 600 px tall.',
  'The phone shows it offline. Inline every script, style and image (data: URLs). No libraries, web fonts, video, fetch or external URLs, and no iframes, shadow DOM, document.write, alert or storage.',
  'Keep the page background transparent and take every color from the theme variables, which follow light and dark mode: --text, --text-strong, --muted, --card, --border, --accent, --accent-fill, --accent-fg, --ok, --warn, --danger, --info.',
  'Make controls easy to touch, at least 44px tall. Links do not open.',
  'sendPrompt(text), called when the user taps a button, shows them the text and sends it as their message if they accept. Write a complete request, not a command that starts with "/".',
  'Use this for diagrams and charts too, with inline SVG, instead of attaching an .svg file. Do not repeat in text what the widget shows.',
].join(' ')

/** Lo que sabe siempre en este canal. OpenClaw no le enseña «show_widget» entero, solo su nombre en una lista: sin esto no se le ocurriría usarlo. */
export const HINT = '- This chat can show drawings: for a diagram, a chart, a comparison or a small interactive tool, call `show_widget` (HTML or SVG, offline). If you only see its name in a list, read it with `tool_describe` first. If it is not available in this turn, answer in text.'

const FAR = '((?:https?:|wss?:)?\\/\\/[^\\s"\'`<>)]+)'
const NEEDS = [
  new RegExp(`<(?:script|link|img|image|iframe|embed|object|video|audio|source|track|use|input)\\b[^>]*?\\b(?:src|srcset|href|poster|data)\\s*=\\s*["']?\\s*${FAR}`, 'i'),
  new RegExp(`(?:@import\\s*|\\burl\\(\\s*)(?:url\\(\\s*)?["']?${FAR}`, 'i'),
  new RegExp(`\\b(?:from|import|importScripts|fetch|EventSource|WebSocket)\\s*\\(?\\s*["'\`]${FAR}`, 'i'),
]
/** La primera cosa que la página tendría que traer de internet, o null. Lo que solo se enseña como código no cuenta. */
export function outside(source) {
  const s = String(source).replace(/<(pre|code|textarea|title)\b[^>]*>[\s\S]*?<\/\1\s*>/gi, '')
  for (const re of NEEDS) { const m = re.exec(s); if (m) return m[1].slice(0, 200) }
  return null
}

/** Si este turno acaba en la app: solo entonces OpenClaw le ofrece al agente dibujar aquí. [agentIn]: de qué agente es una conversación. */
export const reaches = (context, cfg, agentIn) => context?.messageChannel === ID && Boolean(agentIn(context.sessionKey)) && section(cfg).enabled !== false && phones(cfg).length > 0

const failed = message => ({ ok: false, error: { code: 'presentation_error', message } })
/** Lo que espera OpenClaw de quien enseña sus gráficos. [show]: lo guarda y se lo cuenta a la app; devuelve el número del mensaje. */
export const createPresenter = ({ cfg, agentIn, show }) => ({
  target: 'current_channel', description: 'Show it in the Clawcharm app, on the user\'s phone',
  capabilities: { sourceKinds: ['html'], maxSourceBytes: MAX_PAGE, authoringGuidance: GUIDE },
  match: context => reaches(context, cfg(), agentIn),
  availability: async context => reaches(context, cfg(), agentIn) ? { ok: true, value: { available: true } } : { ok: false, error: { code: 'unavailable', message: 'No phone is connected to the Clawcharm channel.' } },
  async present({ document, title, context }) {
    // Se le devuelve al agente para que lo rehaga: en el móvil saldría a medias.
    const far = outside(document.source); if (far) return failed(`The Clawcharm app shows widgets offline, and this one needs ${far}. Inline it or draw it without it, then try again.`)
    try { const id = await show({ title, html: document.html, context }); return { ok: true, value: { kind: 'message', receipt: { primaryPlatformMessageId: id, platformMessageIds: [id], parts: [{ platformMessageId: id, kind: 'card', index: 0 }], sentAt: Date.now() } } } }
    catch (e) { return failed(`Clawcharm could not show it: ${String(e?.message ?? e).split('\n')[0]}`) }
  },
})
