// Las llamadas. Cada una va en una rama de la conversación: sabe todo lo que se ha hablado, pero no la cambia. Al colgar, el chat recibe un resumen.
import { ID, no } from './access.js'

const CALL = new RegExp(`^agent:([^:]+):${ID}:call:[\\w-]{8,80}$`), WAIT = 60 * 60_000
/** El agente de una llamada, o undefined si esa conversación no lo es. */
export const callAgent = key => CALL.exec(typeof key === 'string' ? key : '')?.[1]
const textOf = m => (typeof m?.content === 'string' ? m.content : (Array.isArray(m?.content) ? m.content : []).filter(c => c?.type === 'text').map(c => c.text).join('\n')).trim()
/** Lo que dice el agente al acabar un turno. Lo que escribe entre una herramienta y otra no cuenta, y NO_REPLY es que no tiene nada que decir. */
const closing = m => { const t = m?.role === 'assistant' && !/tool/i.test(m.stopReason ?? '') ? textOf(m) : ''; return t === 'NO_REPLY' ? '' : t }
/** Lo que ha contestado el agente a la última pregunta. */
export const answerIn = messages => closing(messages.findLast(m => m.role === 'user' || m.role === 'assistant' && textOf(m)))

/**
 * [agent]: lanza un turno, espera a que acabe y lee la conversación. [entry], [patch]: la ficha de una conversación. [post]: deja una nota en el chat del agente.
 * [notes]: lo que el agente aún no ha leído en ese chat. [later]: sigue con ello después de contestar a la app. [hung]: las llamadas colgadas, en un almacén de OpenClaw.
 */
export function createCalls({ agent, entry, patch, notes, post, later, hung, chat, warn }) {
  const first = e => String(e?.message ?? e).split('\n')[0]
  return {
    /**
     * La app acaba de abrir la rama. OpenClaw la apunta como hija del chat, y entonces despierta al agente en el chat por cada cosa que dices en la llamada, y a veces contesta allí.
     * Aquí se suelta: lo que sabe ya lo tiene copiado, menos las notas de llamadas anteriores, que la app le pasa con tu primera frase.
     */
    async begin({ sessionKey }) {
      const agentId = callAgent(sessionKey), e = agentId && await entry({ agentId, sessionKey }); if (!e) return no('INVALID_REQUEST', 'sessionKey: expected a call')
      if (e.parentSessionKey) { if (e.parentSessionKey !== chat(agentId)) return no('INVALID_REQUEST', 'This call belongs to another chat'); await patch({ agentId, sessionKey, patch: { parentSessionKey: undefined, parentSessionId: undefined } }) }
      return { ok: true, notes: await notes(chat(agentId)) }
    },
    /**
     * Has colgado. Si hay un encargo a medias, OpenClaw pone el resumen en cola detrás: así cuenta también cómo ha acabado.
     * [head]: la primera línea de la nota. [ask]: lo que se le pide al agente.
     */
    async hang({ sessionKey, id, head, ask }) {
      const agentId = callAgent(sessionKey); if (!agentId) return no('INVALID_REQUEST', 'sessionKey: expected a call')
      if (typeof ask !== 'string' || !ask.trim() || ask.length > 8000 || typeof head !== 'string' || !head.trim() || head.length > 120) return no('INVALID_REQUEST', 'head and ask are required')
      const title = `**${head.trim()}**`, { runId } = await agent.run({ sessionKey, message: ask, deliver: false, idempotencyKey: id })
      later(async () => {
        let text = ''
        try { const r = await agent.waitForRun({ runId, timeoutMs: WAIT }); if (r.status === 'ok') text = answerIn((await agent.getSessionMessages({ sessionKey, limit: 20 })).messages); else warn(`call summary: ${r.status}${r.error ? ` ${r.error}` : ''}`) }
        catch (e) { warn(`call summary: ${first(e)}`) }
        // Sin resumen, al menos que conste la llamada.
        try { await post({ agentId, id: runId, text: text ? `${title}\n\n${text}` : title }) } finally { await hung.register(sessionKey, { title, runId }) }
      })
      return { ok: true, runId }
    },
    /** Algo se ha escrito en una conversación. Si es una llamada que ya colgaste, es algo que ha acabado después, como un encargo en segundo plano: también va al chat. */
    hear({ sessionKey, runId, messageId, message }) {
      const agentId = callAgent(sessionKey), text = agentId ? closing(message) : ''; if (!text) return; runId ??= message.__openclaw?.runId
      later(async () => { const h = await hung.lookup(sessionKey); if (h && h.runId !== runId) await post({ agentId, id: messageId ?? runId, text: `${h.title}\n\n${text}` }) })
    },
  }
}

/**
 * Las notas que el agente aún no ha leído en el chat. Hay agentes, como Claude Code, que siguen con su propia copia de la conversación y no releen la de OpenClaw:
 * sin esto, verías la nota en el chat y él no sabría de qué le hablas. Van delante de tu siguiente mensaje, solo para él: el contexto aparte, OpenClaw no se lo pasa siempre.
 */
export function createNews(store) {
  const of = async sessionKey => (await store.entries()).filter(e => e.value.sessionKey === sessionKey).sort((a, b) => a.value.at - b.value.at)
  return {
    add: (sessionKey, id, text) => store.register(`${sessionKey}#${id}`, { sessionKey, at: Date.now(), text: text.replaceAll('call_notes', 'call notes').slice(0, 4000) }),
    /** [before]: lo que va delante del mensaje, o vacío. [read]: ya las ha recibido. */
    async take(sessionKey) {
      const l = await of(sessionKey)
      return { before: l.length ? `${NEWS}\n${l.slice(-6).map(e => e.value.text).join('\n\n')}\n${END}\n\n` : '', read: async () => { for (const e of l) await store.delete(e.key) } }
    },
  }
}
const NEWS = '<call_notes note="Your own notes from our phone calls, added to this chat since your last reply. Background only, not a request.">', END = '</call_notes>'
