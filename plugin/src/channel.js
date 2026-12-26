// El canal, tal como lo ve OpenClaw: a quién se puede escribir, en qué conversación queda y cómo sale un mensaje.
import { randomUUID } from 'node:crypto'
import { adaptMessagePresentationForChannel } from 'openclaw/plugin-sdk/interactive-runtime'
import { createChannelPluginBase, createChatChannelPlugin } from 'openclaw/plugin-sdk/channel-core'
import { buildAgentSessionKey } from 'openclaw/plugin-sdk/routing'
import { ACC, ID, OWNER, phones, section } from './access.js'
import { HINT } from './widgets.js'

const LABEL = 'Clawcharm'
/** La conversación de Clawcharm con ese agente. */
export const conversation = agentId => buildAgentSessionKey({ agentId, channel: ID, accountId: ACC, peer: { kind: 'direct', id: OWNER }, dmScope: 'per-channel-peer' })
/** La misma, con el agente por rellenar: así la app sabe la de cada uno sin preguntar. */
export const TEMPLATE = conversation('x').replace(':x:', ':{agent}:')
/** Aquí solo hay un destinatario. Se acepta escrito de varias formas; cualquier otro es un error, no un envío a otra persona. */
export const target = raw => ['', OWNER, ID].includes(String(raw ?? '').trim().toLowerCase().replace(/^clawcharm:/, '').replace(/^user:/, '')) ? OWNER : null

export const CAPS = {
  supported: true, buttons: true, selects: false, context: true, divider: true, charts: false, tables: false,
  limits: { actions: { maxActions: 24, maxLabelLength: 80, supportsStyles: true, supportsDisabled: false }, text: { markdownDialect: 'markdown' } },
}

/** Pasa a texto lo que la app no sabe pintar. En los envíos lo hace OpenClaw; en las respuestas, no. */
export const fit = presentation => presentation?.blocks ? adaptMessagePresentationForChannel({ presentation, capabilities: CAPS }) : undefined

/** [sent]: guarda y anuncia lo que sale; con [tool], el agente lo ha mandado con «message». [started]: el canal se ha puesto en marcha. */
export function createChannel({ sent, started }) {
  const out = async p => { const messageId = randomUUID(); await sent({ messageId, ...p }); return { channel: ID, messageId } }
  return createChatChannelPlugin({
    base: {
      ...createChannelPluginBase({
        id: ID,
        meta: { id: ID, label: LABEL, selectionLabel: LABEL, docsPath: '/channels/clawcharm', blurb: 'Habla con tus agentes desde la app Clawcharm.' },
        config: {
          listAccountIds: () => [ACC],
          resolveAccount: (cfg, accountId) => ({ accountId: accountId ?? ACC, enabled: section(cfg).enabled !== false, configured: true, allowFrom: phones(cfg).length || section(cfg).allowFrom?.length ? [OWNER] : [] }),
          inspectAccount: cfg => ({ enabled: section(cfg).enabled !== false, configured: Boolean(cfg.channels?.[ID]) }),
          resolveAllowFrom: () => [OWNER],
        },
        setup: { applyAccountConfig: ({ cfg }) => cfg },
      }),
      // No abre ninguna conexión propia: los mensajes entran por el Gateway. Solo dice que está en marcha.
      gateway: { startAccount: ctx => { started(); ctx.setStatus?.({ accountId: ACC, running: true, connected: true }); return new Promise(end => ctx.abortSignal.addEventListener('abort', () => end(), { once: true })) } },
      // Las listas se leen en cada mensaje: cambiarlas no tiene por qué reiniciar nada.
      reload: { configPrefixes: [`channels.${ID}`], noopPrefixes: [`channels.${ID}.allowFrom`, `channels.${ID}.summaryFrom`] },
      actions: {
        describeMessageTool: () => ({ actions: ['send'], capabilities: ['presentation'] }), supportsAction: ({ action }) => action === 'send',
        // Por aquí solo pasa lo que el agente manda con «message». Se marca, porque OpenClaw a veces lo presenta como la respuesta a tu mensaje, y no lo es.
        prepareSendPayload: ({ payload }) => ({ ...payload, channelData: { ...payload.channelData, [ID]: { ...payload.channelData?.[ID], tool: true } } }),
      },
      agentPrompt: { messageToolHints: () => [HINT] },
      messaging: {
        targetPrefixes: [ID],
        normalizeTarget: raw => target(raw) ?? undefined,
        inferTargetChatType: () => 'direct',
        targetResolver: { looksLikeId: raw => target(raw) !== null, hint: OWNER },
        formatTargetDisplay: () => LABEL,
        resolveDirectTarget: ({ senderId }) => target(senderId) ? { kind: 'direct', to: OWNER } : undefined,
        resolveOutboundSessionRoute: ({ agentId, target: to }) => { if (!target(to)) return null; const k = conversation(agentId); return { sessionKey: k, baseSessionKey: k, peer: { kind: 'direct', id: OWNER }, chatType: 'direct', from: `${ID}:${OWNER}`, to: OWNER } },
      },
    },
    security: { dm: { channelKey: ID, resolvePolicy: () => 'allowlist', resolveAllowFrom: a => a.allowFrom, defaultPolicy: 'allowlist' } },
    outbound: {
      base: {
        deliveryMode: 'direct', presentationCapabilities: CAPS,
        resolveTarget: ({ to }) => { const t = target(to); return t ? { ok: true, to: t } : { ok: false, error: new Error(`Clawcharm only delivers to "${OWNER}"`) } },
        renderPresentation: ({ payload, presentation }) => ({ ...payload, channelData: { ...payload.channelData, [ID]: { ...payload.channelData?.[ID], presentation } } }),
        sendPayload: ctx => out({ ctx, text: ctx.payload.text ?? ctx.text ?? '', presentation: ctx.payload.channelData?.[ID]?.presentation, tool: ctx.payload.channelData?.[ID]?.tool === true, media: ctx.payload.mediaUrls ?? (ctx.payload.mediaUrl ? [ctx.payload.mediaUrl] : []), names: ctx.payload.attachments?.map(a => a?.name) }),
      },
      attachedResults: { channel: ID,
        sendText: ctx => out({ ctx, text: ctx.text, media: [] }),
        sendMedia: ctx => out({ ctx, text: ctx.text ?? '', media: ctx.mediaUrl ? [ctx.mediaUrl] : [] }) },
    },
  })
}
