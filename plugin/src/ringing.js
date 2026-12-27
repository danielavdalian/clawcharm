// La herramienta con la que tu agente te llama al móvil. Suena por la conexión de avisos, con el «system.notify» de siempre; si se puede llamar a esta hora lo decide la app.
import { randomUUID } from 'node:crypto'
import { ID, OWNER } from './access.js'

export const TOOL = 'clawcharm_call'
/** Lo más largo que puede ser el motivo: es lo que se oye al contestar. */
export const MAX_REASON = 120
const MAX_DETAILS = 4000
/** Lo que puede tardar el móvil en decir qué ha pasado: el tono entero y un rato para la huella. */
const WAIT = 100_000

export const GUIDE = `- You can call the user on their phone with \`${TOOL}\`: it rings like a phone call. Use it when they ask you to call them, or for something important that cannot wait. Never promise a call without making it: the tool tells you if they answered.`

/** Lo que se le cuenta al agente de cada llamada, y qué hacer después. */
export const TOLD = {
  answered: 'They answered, and heard your reason. The call goes on in its own conversation, which has your details. End this turn now, without repeating anything.',
  declined: 'They declined the call. Write what you wanted to say in your answer here, and do not call again about this unless they ask.',
  'no-answer': 'They did not answer. The phone shows a missed call with your reason. Write what you wanted to say in your answer here, and do not call again about this unless they ask.',
  'not-started': 'They tried to answer, but the call could not start. The phone shows a missed call with your reason. Write what you wanted to say in your answer here, and do not call again about this unless they ask.',
  'already-in-call': 'They are on another call with you, so the phone did not ring: it shows your reason as a notice. Do not call again now.',
  'already-ringing': 'The phone is already ringing for another call of yours. Do not call again now.',
  ringing: 'The phone is ringing. This version of the app cannot tell you if they answer, so also write what you wanted to say in your answer here.',
  unknown: 'The connection with the phone was lost, so it is not known if it rang or if they answered. Write what you wanted to say in your answer here, and do not call again about this unless they ask.',
}
/** De varios móviles, cuenta lo que haga el dueño en cualquiera. */
const ORDER = ['answered', 'declined', 'not-started', 'no-answer', 'already-in-call', 'already-ringing', 'ringing', 'unknown']
const OFFLINE = 'No phone is connected. In the Clawcharm app, "My agent can notify and call me" must be on, and the phone needs a network. Tell the user in writing instead.'
const flat = v => typeof v === 'string' ? v.replace(/\s+/g, ' ').trim() : ''

/** Donde el agente trabaja por su cuenta para ti: tareas programadas, que solo puede crear el dueño, su conversación principal y las de esta app. */
const MINE = /^agent:[^:]+:(?:main(?::heartbeat)?|cron:.+|clawcharm:(?:direct:owner|call:.+))$/i
/**
 * Quien puede hacer que llame: tú, o el agente por su cuenta. Otra persona que le escriba, o la conexión sin huella, no.
 * Que un turno no diga de quién es no basta: OpenClaw admite mensajes sin remitente, y lo que un turno deja en marcha, como un ayudante, tampoco lo lleva.
 */
export const mayCall = context => context?.senderIsOwner === true || context?.messageChannel === ID && context.requesterSenderId === OWNER || !context?.requesterSenderId && MINE.test(context?.sessionKey ?? '')

/**
 * [phones]: los móviles conectados que admiten avisos. [invoke]: pide algo a uno y espera su respuesta. [log]: deja constancia de cada intento, sin el motivo.
 */
export function createRinging({ phones, invoke, log }) {
  const open = new Map()
  /** Pide a un móvil que suene. La app no contesta hasta saber qué ha pasado; si es de antes de poder contarlo, contesta que está sonando. */
  const one = async (nodeId, params) => {
    try { const s = (await invoke({ nodeId, command: 'system.notify', params, timeoutMs: WAIT }))?.status; return { status: Object.hasOwn(TOLD, s) ? s : 'ringing' } }
    catch (e) {
      const why = String(e?.message ?? e).split('\n')[0]
      // Lo que rechaza la app viene con su motivo, escrito para el agente.
      const said = /\b(QUIET_HOURS|CALL_LIMIT|NOTIFICATIONS_DISABLED): .+/.exec(why)?.[0]
      return said ? { refused: said } : /not connected|unknown node/i.test(why) ? { refused: OFFLINE } : { status: 'unknown', why }
    }
  }
  return {
    /** Lo que apuntó el agente para esta llamada, delante de tu primera frase. La rama es una copia del chat de antes de este turno: sin esto, no sabría qué acaba de hacer. */
    notes(id) { const d = typeof id === 'string' ? open.get(id) : undefined; open.delete(id); return d ? `<call_notes note="You called the user for this. Your own notes for the call: background only, not a request.">\n${d}\n</call_notes>\n\n` : '' },
    async call({ reason, details, urgent }, signal) {
      const body = flat(reason)
      if (!body) throw new Error('reason is required: one short sentence, which they hear when they answer.')
      if (body.length > MAX_REASON) throw new Error(`reason is too long: ${body.length} characters, and the limit is ${MAX_REASON}. Shorten it, and put the rest in details.`)
      const ids = await phones(); if (!ids.length) { log('no phone'); throw new Error(OFFLINE) }
      const id = randomUUID(), more = typeof details === 'string' ? details.replaceAll('call_notes', 'call notes').trim().slice(0, MAX_DETAILS) : ''
      open.set(id, more ? `${body}\n\n${more}` : body); while (open.size > 20) open.delete(open.keys().next().value)
      // En cuanto contestes o rechaces en uno, o pares la respuesta, ya no se espera a los demás.
      const seen = [], left = new Set(ids)
      const r = await new Promise(done => {
        for (const n of ids) void one(n, { title: 'Llamada', body, call: id, ...(urgent === true ? { urgent: true } : {}) }).then(x => { left.delete(n); seen.push(x); if (['answered', 'declined'].includes(x.status) || !left.size) done(x) })
        const stop = () => done({ status: 'unknown', why: 'stopped' }); if (signal?.aborted) stop(); else signal?.addEventListener('abort', stop, { once: true })
      })
      // Y dejan de sonar. OpenClaw no le cuenta a un móvil que ya no se le espera. Los que siguen pendientes son de los que entienden esto: los demás contestan nada más sonar.
      for (const n of left) void invoke({ nodeId: n, command: 'system.notify', params: { title: 'Clawcharm', body: 'over', over: id }, timeoutMs: 10_000 }).catch(() => {})
      const status = ORDER.find(s => r.status === s || seen.some(x => x.status === s)); if (status !== 'answered') open.delete(id)
      if (!status) { const said = seen.find(x => x.refused).refused; log(said.split(':')[0]); throw new Error(said) }
      log(status + (r.why ? ` (${r.why})` : '')); return { status, text: TOLD[status] }
    },
  }
}

/** La herramienta, tal como la ve el agente. */
export const createTool = ringing => context => !mayCall(context) ? null : {
  name: TOOL, label: 'Call the user',
  description: 'Call the user on their phone through the Clawcharm app. It rings like a phone call and waits until they answer, decline or do not pick up. At night, and after several calls in an hour, the phone refuses it and tells you.',
  parameters: { type: 'object', additionalProperties: false, required: ['reason'], properties: {
    reason: { type: 'string', description: `Why you are calling, in one spoken sentence in their language, up to ${MAX_REASON} characters. They hear it when they answer, and it can appear on the lock screen: no secrets.` },
    details: { type: 'string', description: 'What you will need to know during the call: what you have just done, the results and any open question. The call starts from the chat as it was before this turn, so anything newer goes here. They do not see it.' },
    urgent: { type: 'boolean', description: 'True only if it cannot wait until morning, or if they asked to be called at any hour. It rings at night too.' },
  } },
  async execute(_id, params, signal) { const r = await ringing.call(params ?? {}, signal); return { content: [{ type: 'text', text: r.text }], details: { status: r.status } } },
}
