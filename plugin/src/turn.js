// Un mensaje tuyo que entra por el canal: lo convierte en un turno del agente, con el remitente ya comprobado.
import { runDetachedWebhookWork } from 'openclaw/plugin-sdk/webhook-request-guards'
import { ACC, ID, OWNER, no } from './access.js'

const MAX_FILE = 25 * 1024 * 1024, KINDS = ['audio', 'image', 'video', 'file']

/** Los archivos que acompañan al mensaje, ya decodificados, o por qué no valen. */
export function readFiles(list) {
  if (list === undefined || list === null) return { files: [] }
  if (!Array.isArray(list) || list.length > 10) return { error: 'attachments: expected at most 10 files' }
  const files = []
  for (const a of list) {
    if (typeof a?.content !== 'string' || typeof a.mimeType !== 'string' || !KINDS.includes(a.type)) return { error: 'attachments: type, mimeType and content are required' }
    if (a.content.length > MAX_FILE * 4 / 3 + 4) return { error: 'attachments: file too large' }
    const data = Buffer.from(a.content, 'base64'); if (!data.length) return { error: 'attachments: empty file' }
    files.push({ data, mimeType: a.mimeType, kind: a.type, name: typeof a.fileName === 'string' ? a.fileName : undefined, durationMs: Number.isFinite(a.durationMs) ? a.durationMs : undefined })
  }
  return { files }
}

/** [tell]: cuenta a la app lo que OpenClaw no reparte por este canal. */
export function createTurn({ api, runtime, tell }) {
  /**
   * Devuelve cuando el agente ha empezado, o cuando el mensaje ha quedado en cola: { ok, runId, sessionKey }. Si OpenClaw lo rechaza, no ha llegado.
   * [role]: lo que puede hacer quien escribe. Solo el dueño puede mandar órdenes con «/».
   */
  return async function turn({ role, agentId, sessionKey, id, text, files = [], thinking, queueMode }) {
    const cfg = api.runtime.config.current(), inbound = runtime().channel.inbound
    const slash = role === OWNER && /^\s*\/[a-z]/i.test(text)
    const ingress = await inbound.ingress.resolveStable({
      channelId: ID, accountId: ACC, cfg, identity: { key: 'device', entryIdPrefix: 'clawcharm-entry', authentication: 'verified' }, subject: { stableId: role },
      conversation: { kind: 'direct', id: OWNER }, contextBinding: { agentId, sessionKey, messageId: id, inboundEventKind: 'user_request' },
      // La lista de móviles ya se ha comprobado con el dispositivo que verificó el Gateway: aquí solo llega quien puede.
      dmPolicy: 'allowlist', allowFrom: [role], ...(slash ? { command: { allowTextCommands: true, hasControlCommand: true } } : {}),
    })
    if (ingress.ingress.admission !== 'dispatch') return no('FORBIDDEN', 'OpenClaw did not admit this message')
    const media = []
    for (const f of files) {
      const saved = await runtime().channel.media.saveMediaBuffer(f.data, f.mimeType, 'inbound', MAX_FILE, f.name)
      media.push({ path: saved.path, contentType: saved.contentType ?? f.mimeType, messageId: id, kind: f.kind === 'file' ? 'document' : f.kind, durationMs: f.durationMs })
    }
    const commands = slash ? ingress.commandAccess.authorized : false
    const ctxPayload = inbound.buildContext({
      channel: ID, accountId: ACC, messageId: id, messageIdFull: id, timestamp: Date.now(), from: `${ID}:${role}`,
      sender: { id: role, name: 'Clawcharm' }, conversation: { kind: 'direct', id: OWNER, label: 'Clawcharm' },
      route: { agentId, accountId: ACC, routeSessionKey: sessionKey, dispatchSessionKey: sessionKey },
      reply: { to: `${ID}:${OWNER}`, originatingTo: `${ID}:${OWNER}` }, message: { body: text, bodyForAgent: text, rawBody: text, commandBody: text }, media,
      ...(slash ? { access: { commands: { authorized: commands } }, commandTurn: { kind: 'text-slash', source: 'text', authorized: commands, body: text } } : {}), channelIngress: ingress,
    })
    return new Promise(done => {
      const ack = { ok: true, runId: id, sessionKey }; let ran = false
      // Sigue después de contestar, con su propia reserva: sin ella, OpenClaw da el trabajo por acabado y lo corta.
      runDetachedWebhookWork(() => inbound.dispatch({
        cfg, channel: ID, accountId: ACC, route: { agentId, sessionKey }, ctxPayload, messageId: id,
        delivery: { deliver: async (p, info) => { await tell({ runId: id, sessionKey, payload: p, ran, said: slash ? text.trim() : '', last: (info?.kind ?? 'final') === 'final' }); return { visibleReplySent: true } } },
        replyOptions: { runId: id, onPreparedAgentRunStart: () => { ran = true; done(ack) }, ...(thinking ? { thinkingLevelOverride: thinking } : {}), ...(queueMode ? { queueModeOverride: queueMode } : {}) },
      })).then(() => { if (!ran) tell({ runId: id, sessionKey, settled: true }); done(ack) })
        .catch(e => { api.logger.error(`clawcharm: ${String(e?.message ?? e).split('\n')[0]}`); if (ran) tell({ runId: id, sessionKey, settled: true }); done(no('UNAVAILABLE', 'OpenClaw could not start this message')) })
    })
  }
}
