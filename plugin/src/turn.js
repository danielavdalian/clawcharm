// Un mensaje tuyo que entra por el canal: lo convierte en un turno del agente, con el remitente ya comprobado.
import { runDetachedWebhookWork } from 'openclaw/plugin-sdk/webhook-request-guards'
import { ACC, ID, OWNER, no } from './access.js'
import { MAX_FILE } from './uploads.js'

/**
 * [tell]: cuenta a la app lo que OpenClaw no reparte por este canal. [news]: las notas de llamadas que el agente aún no ha leído.
 * [free]: hace algo en nombre del canal, fuera de la petición del móvil.
 */
export function createTurn({ api, runtime, tell, news, free }) {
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
    const notes = slash ? null : await news.take(sessionKey)
    const ctxPayload = inbound.buildContext({
      channel: ID, accountId: ACC, messageId: id, messageIdFull: id, timestamp: Date.now(), from: `${ID}:${role}`,
      sender: { id: role, name: 'Clawcharm' }, conversation: { kind: 'direct', id: OWNER, label: 'Clawcharm' },
      route: { agentId, accountId: ACC, routeSessionKey: sessionKey, dispatchSessionKey: sessionKey },
      reply: { to: `${ID}:${OWNER}`, originatingTo: `${ID}:${OWNER}` }, message: { body: text, bodyForAgent: (notes?.before ?? '') + text, rawBody: text, commandBody: text }, media,
      ...(slash ? { access: { commands: { authorized: commands } }, commandTurn: { kind: 'text-slash', source: 'text', authorized: commands, body: text } } : {}), channelIngress: ingress,
    })
    return new Promise(done => {
      const ack = { ok: true, runId: id, sessionKey }; let ran = false
      // Un turno tuyo sigue aunque la petición acabe o cierres la app, como en cualquier otro canal: dentro de ella, OpenClaw le niega al agente sus herramientas del Gateway. El de la conexión sin huella se queda dentro.
      const run = role === OWNER ? free : f => f()
      // Y espera a que acabe el tuyo: si se metiera en él, usaría tus herramientas.
      const queue = role === OWNER ? queueMode : 'followup'
      // Sigue después de contestar, con su propia reserva: sin ella, OpenClaw da el trabajo por acabado y lo corta.
      run(() => runDetachedWebhookWork(() => inbound.dispatch({
        cfg, channel: ID, accountId: ACC, route: { agentId, sessionKey }, ctxPayload, messageId: id,
        delivery: { deliver: async (p, info) => { await tell({ runId: id, sessionKey, payload: p, ran, said: slash ? text.trim() : '', last: (info?.kind ?? 'final') === 'final' }); return { visibleReplySent: true } } },
        replyOptions: { runId: id, onPreparedAgentRunStart: () => { ran = true; notes?.read().catch(() => {}); done(ack) }, ...(thinking ? { thinkingLevelOverride: thinking } : {}), ...(queue ? { queueModeOverride: queue } : {}) },
      }))).then(() => { if (!ran) tell({ runId: id, sessionKey, settled: true }); done(ack) })
        .catch(e => { api.logger.error(`clawcharm: ${String(e?.message ?? e).split('\n')[0]}`); if (ran) tell({ runId: id, sessionKey, settled: true }); done(no('UNAVAILABLE', 'OpenClaw could not start this message')) })
    })
  }
}
