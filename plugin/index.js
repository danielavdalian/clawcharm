// El canal de la app Clawcharm en OpenClaw. La app llama a estos métodos por la conexión que ya tiene con el Gateway.
import { AsyncLocalStorage } from 'node:async_hooks'
import path from 'node:path'
import { listAgentIds, resolveDefaultAgentId } from 'openclaw/plugin-sdk/agent-runtime'
import { defineChannelPluginEntry } from 'openclaw/plugin-sdk/channel-core'
import { listDevicePairing } from 'openclaw/plugin-sdk/device-bootstrap'
import { createOutboundPayloadPlan } from 'openclaw/plugin-sdk/channel-outbound'
import { readSessionTranscriptVisibleMessageDelta } from 'openclaw/plugin-sdk/context-engine-transcript-runtime'
import { agentControlText } from 'openclaw/plugin-sdk/interactive-runtime'
import { getAgentScopedMediaLocalRootsForSources } from 'openclaw/plugin-sdk/media-local-roots'
import { applySessionEntryPatch, getSessionEntryAsync } from 'openclaw/plugin-sdk/session-store-runtime'
import { appendAssistantMirrorMessageByIdentity } from 'openclaw/plugin-sdk/session-transcript-runtime'
import { ID, OWNER, SUMMARY, addPhone, deviceOf, dropPhone, isDevice, mainAgentOf, needsPhone, no, ownerKnown, phones, roleOf } from './src/access.js'
import { TEMPLATE, conversation, createChannel, fit } from './src/channel.js'
import { createCalls, createNews } from './src/calls.js'
import { brief } from './src/cards.js'
import { createEarlier } from './src/earlier.js'
import { createOnce } from './src/once.js'
import { MAX_FILE } from './src/files.js'
import { createOutbox, reading } from './src/outbox.js'
import { createPress } from './src/press.js'
import { GUIDE, TOOL, createRinging, createTool } from './src/ringing.js'
import { createSources, isCopy } from './src/sources.js'
import { createTurn } from './src/turn.js'
import { MAX_ALL, MAX_COUNT, MAX_FILE as MAX_UP, createUploads, readFiles } from './src/uploads.js'
import { createPresenter } from './src/widgets.js'

const EVENT = 'plugin.clawcharm.message', DAY = 86_400_000
let runtime, deliver = async () => { throw new Error('Clawcharm is still starting') }
/** Hace algo en nombre del canal. Dentro de la petición de un móvil no valdría para después: OpenClaw la da por acabada al contestar, o al cerrar la app. */
let own = f => f()
const plugin = createChannel({ sent: m => deliver(m), started: () => { own = AsyncLocalStorage.snapshot() } })

export default defineChannelPluginEntry({
  id: ID, name: 'Clawcharm', description: 'Canal de la app Clawcharm.', plugin,
  setRuntime: r => { runtime = r },
  registerFull(api) {
    const open = (namespace, maxEntries, defaultTtlMs) => api.runtime.state.openKeyedStoreV2({ namespace, maxEntries, ...(defaultTtlMs ? { defaultTtlMs } : {}) })
    const answers = open('answers', 600), summaries = open('summaries', 50), once = createOnce(open('sent', 2000, 2 * DAY))
    // Aparte, para que unas cuantas fotos grandes no echen a los demás archivos. Al llenarse se van las más antiguas.
    const files = namespace => api.runtime.state.openBlobStore({ namespace, maxEntries: 300, maxBytesPerEntry: MAX_FILE, maxBytesPerNamespace: 10 * MAX_FILE, overflowPolicy: 'evict-oldest', defaultTtlMs: 60 * DAY })
    const outbox = createOutbox({ records: open('outbox', 500), answers, blobs: files('files'), originals: files('originals') })
    const cfg = () => api.runtime.config.current(), mainAgent = () => mainAgentOf(cfg(), resolveDefaultAgentId, listAgentIds), first = e => String(e?.message ?? e).split('\n')[0]
    /** Los que se acaban de quitar. La configuración tarda unos segundos en contarlo, y mientras tanto no deben entrar. */
    const gone = new Set(), can = id => id && !gone.has(id) ? roleOf(cfg(), id) : null

    const agentIn = k => /^agent:([^:]+):/.exec(k ?? '')?.[1]
    const sources = createSources({ ours: k => Boolean(agentIn(k)) && k === conversation(agentIn(k)), read: text => createOutboundPayloadPlan([{ text }]).flatMap(p => p.parts?.mediaUrls ?? []) })
    api.lifecycle.onDispose(api.runtime.events.onSessionTranscriptUpdate(u => sources.hear(u)))
    /**
     * De dónde leer la original de cada archivo de una respuesta. Solo se llega aquí con lo que OpenClaw ya ha entregado, y se lee con los permisos del agente: si él no puede abrirlo, el canal tampoco.
     * Lo que no es una copia de OpenClaw ya es el archivo del agente.
     */
    const originsOf = async ({ sessionKey, runId, media, names }) => {
      if (!media.some(isCopy)) return []
      // Lo normal es que la ruta ya esté escrita. Se espera un segundo por si acaso, y solo al final se mira en respuestas anteriores: podría haber otra foto con el mismo nombre.
      let from = sources.find(sessionKey, runId, media, names); for (let i = 0; i < 5 && media.some((u, k) => isCopy(u) && !from[k]); i++) { await new Promise(r => setTimeout(r, 200)); from = sources.find(sessionKey, runId, media, names, i === 4 || undefined) }
      const agentId = agentIn(sessionKey), workspaceDir = api.runtime.agent.resolveAgentWorkspaceDir(cfg(), agentId), base = reading(null, cfg())
      return media.map((u, k) => {
        if (!isCopy(u)) return undefined; if (!from[k]) return null
        const url = /^(?:[a-z][a-z\d+.-]+:|~)/i.test(from[k]) ? from[k] : path.resolve(workspaceDir, from[k])
        return { url, how: { ...base, mediaAccess: { ...base.mediaAccess, workspaceDir, localRoots: getAgentScopedMediaLocalRootsForSources({ cfg: cfg(), agentId, mediaSources: [url] }) } } }
      })
    }

    // ---- Hacia la app ----
    let gate   // las conexiones abiertas: las da OpenClaw con cada petición
    const online = f => gate?.getClientConnIds?.(c => f(deviceOf(c))) ?? new Set()
    const announce = p => { try { gate?.broadcastToConnIds(EVENT, p, online(id => can(id) !== null)) } catch (e) { api.logger.warn(`clawcharm: ${first(e)}`) } }
    /** Un móvil sin la app conectada recibe un aviso por la conexión de avisos. El mensaje ya está en la conversación. */
    const ring = (text, from) => { if (text) for (const id of phones(cfg())) if (can(id) && !online(x => x === id).size)
      void own(async () => api.runtime.nodes.invoke({ nodeId: id, command: 'system.notify', params: { title: 'Clawcharm', body: text.slice(0, 1000), from }, timeoutMs: 15_000 })).catch(e => api.logger.debug?.(`clawcharm: no notice: ${first(e)}`)) }

    /**
     * Un mensaje que el agente manda por su cuenta: con «message», una tarea programada o un aviso.
     * Por aquí sale también la respuesta a un mensaje que esperaba en cola. OpenClaw dice a cuál contesta: con eso la app la junta con el texto que ya ha recibido, y no lo enseña dos veces.
     */
    deliver = async ({ messageId, ctx, text, presentation, media, names, tool }) => {
      const agentId = agentIn(ctx.sessionKey) ?? mainAgent(), sessionKey = conversation(agentId)
      const runId = !tool && ctx.replyToIdSource === 'implicit' && ctx.replyToId ? String(ctx.replyToId) : undefined
      const { message } = await outbox.add({ id: messageId, sessionKey, runId, text, presentation, media, origins: tool ? [] : await originsOf({ sessionKey, runId, media, names }), how: reading(ctx) })
      announce(runId ? message : { ...message, agentId, own: true }); ring(brief(message), sessionKey)
    }
    /** La respuesta de un turno. El texto ya lo reparte OpenClaw; lo demás, no. */
    const tell = async ({ runId, sessionKey, settled, payload, ran, said, last }) => {
      if (settled) return announce({ runId, sessionKey, settled: true })
      const media = payload.mediaUrls ?? (payload.mediaUrl ? [payload.mediaUrl] : []), origins = await originsOf({ sessionKey, runId, media, names: payload.attachments?.map(a => a?.name) })
      const { kept, message } = await outbox.add({ sessionKey, runId, said: ran ? '' : said, text: payload.text, presentation: fit(payload.presentation), repeat: payload.presentationTextMode === 'fallback', media, origins, how: reading(null, cfg()) })
      if (kept || !ran && message.text) announce(message)
      if (last) ring(brief(message), sessionKey)   // Has cerrado la app antes de que acabara.
    }

    const news = createNews(open('news', 200, 7 * DAY)), calls = createCalls({
      agent: api.runtime.subagent, entry: getSessionEntryAsync, patch: applySessionEntryPatch, chat: conversation, notes: async k => (await news.take(k)).before, hung: open('calls', 100, 2 * DAY),
      warn: t => api.logger.warn(`clawcharm: ${t}`), later: f => void own(f).catch(e => api.logger.error(`clawcharm: ${first(e)}`)),
      // Se escribe en la conversación, y así el agente también lo recuerda allí.
      post: async ({ agentId, id, text }) => {
        const sessionKey = conversation(agentId), sessionId = (await getSessionEntryAsync({ agentId, sessionKey }))?.sessionId; if (!sessionId) throw new Error('call note: this agent has no chat yet')
        const r = await appendAssistantMirrorMessageByIdentity({ agentId, sessionKey, sessionId, text, idempotencyKey: `${ID}-call:${id}`, config: cfg() })
        if (!r.ok) throw new Error(`call note: ${r.reason}`)
        const note = text.replaceAll('**', '')
        await news.add(sessionKey, id, note)
        announce({ id, sessionKey, note }); ring(note, sessionKey)
      },
    })
    api.lifecycle.onDispose(api.runtime.events.onSessionTranscriptUpdate(u => calls.hear(u)))

    /** Un gráfico. Va con la respuesta del turno en el que lo dibuja; si no es de esta conversación, es un mensaje que manda por su cuenta. */
    const show = async ({ title, html, context }) => {
      const agentId = agentIn(context.sessionKey), sessionKey = conversation(agentId), runId = context.sessionKey === sessionKey && context.currentMessageId ? String(context.currentMessageId) : undefined
      const { message } = await outbox.add({ sessionKey, runId, page: { title, html } })
      announce(runId ? message : { ...message, agentId, own: true }); if (!runId) ring(brief(message), sessionKey); return message.id
    }
    /** Tu agente te llama. Suena en los móviles apuntados que tengan abierta la conexión de avisos, con la app abierta o cerrada. */
    const ringing = createRinging({
      phones: async () => { const l = phones(cfg()).filter(can); return l.length ? (await own(() => api.runtime.nodes.list({ connected: true }))).nodes.filter(n => n.connected !== false && l.includes(n.nodeId)).map(n => n.nodeId) : [] },
      invoke: async p => { const r = await own(() => api.runtime.nodes.invoke(p)); return r?.payload ?? JSON.parse(r?.payloadJSON ?? '{}') },
      log: t => api.logger.info(`clawcharm: call: ${t}`),
    })
    api.registerTool(createTool(ringing), { name: TOOL, promptGuidance: GUIDE, workspaceAccess: false })
    api.registerWidgetPresenter?.(createPresenter({ cfg, agentIn, show }))

    // ---- Desde la app ----
    const turn = createTurn({ api, runtime: () => runtime, tell, news, free: f => own(f) }), uploads = createUploads()
    /** Registra un método. [f] recibe quién llama, según el Gateway, y devuelve { ok, ... } o un rechazo. */
    const method = (name, scope, f) => api.registerGatewayMethod(`${ID}.${name}`, async ({ client, params, respond, context }) => {
      gate = context; const device = deviceOf(client); let r
      try { r = device ? await f({ device, role: can(device), p: params ?? {} }) : no('FORBIDDEN', 'This connection has no verified device') }
      catch (e) { api.logger.error(`clawcharm.${name}: ${first(e)}`); r = no('UNAVAILABLE', 'Clawcharm channel error') }
      const { ok, code, message, unsure, ...rest } = r; if (ok) respond(true, rest); else respond(false, undefined, { code, message })
    }, { scope })
    const agentOf = v => { const id = typeof v === 'string' && v.trim() ? v.trim().toLowerCase() : mainAgent(); return listAgentIds(cfg()).includes(id) ? id : null }
    const word = v => typeof v === 'string' && /^[a-z-]{1,24}$/.test(v) ? v : undefined
    const key = v => typeof v === 'string' && /^[\w-]{8,80}$/.test(v) ? v : null
    const denied = no('FORBIDDEN', 'This device is not in channels.clawcharm.allowFrom')

    method('who', 'operator.read', async ({ device, role }) => ({ ok: true, version: 1, role, tool: TOOL, earlier: true, owner: ownerKnown(cfg()), agent: mainAgent(), session: TEMPLATE, uploads: { files: MAX_COUNT, file: MAX_UP, all: MAX_ALL }, summary: role ? await summaries.lookup(device) ?? '' : '' }))

    // Alta y baja: solo la conexión de propietario, que ya aprobaste en tu equipo y va tras tu huella.
    method('enrol', 'operator.admin', async ({ device, p }) => {
      const companion = p.companion ?? null; if (companion !== null && (!isDevice(companion) || companion === device)) return no('INVALID_REQUEST', 'companion: expected another device id')
      if (p.summary !== undefined) {
        const t = typeof p.summary === 'string' ? p.summary.trim() : ''; if (!t || t.length > 2000 || t.startsWith('/')) return no('INVALID_REQUEST', 'summary: expected plain text')
        for (const id of [device, companion]) if (id) await summaries.register(id, t)
      }
      gone.delete(device); gone.delete(companion)
      if (needsPhone(cfg(), { owner: device, companion })) {
        const paired = await listDevicePairing().then(l => l.paired.map(d => d.deviceId)).catch(() => undefined)
        // Contesta sin esperar a que se aplique: OpenClaw recarga cuando acaban las peticiones en curso, y esta es una de ellas.
        await api.runtime.config.mutateConfigFile({ afterWrite: { mode: 'auto' }, mutate: d => addPhone(d, { owner: device, companion, paired: paired?.includes(device) ? paired : undefined }) })
      }
      return { ok: true }
    })
    method('forget', 'operator.admin', async ({ device, p }) => {
      const ids = [device, ...(isDevice(p.companion) ? [p.companion] : [])]; for (const id of ids) { gone.add(id); uploads.forget(id); await summaries.delete(id) }
      await api.runtime.config.mutateConfigFile({ afterWrite: { mode: 'auto' }, mutate: d => dropPhone(d, ids) })
      return { ok: true }
    })

    // Un trozo de un fichero que vas a adjuntar. Como escribir, solo por la conexión que va tras tu huella.
    method('upload', 'operator.write', async ({ device, role, p }) => {
      if (role !== OWNER) return denied
      const id = key(p.id); return id ? uploads.part(device, { ...p, id }) : no('INVALID_REQUEST', 'id is required')
    })
    method('send', 'operator.write', async ({ device, role, p }) => {
      if (role !== OWNER) return denied
      const id = key(p.idempotencyKey), agentId = agentOf(p.agentId), text = typeof p.message === 'string' ? p.message : ''
      if (!id) return no('INVALID_REQUEST', 'idempotencyKey is required'); if (!agentId) return no('INVALID_REQUEST', 'unknown agent')
      // Los ficheros se miran dentro: si el mensaje se repite porque se perdió la respuesta, ya no están, y tampoco hacen falta.
      return once(`${device}:${id}`, async () => {
        const { files, error } = readFiles(p.attachments, x => uploads.take(device, x)); if (error) return no('INVALID_REQUEST', error)
        if (!text.trim() && !files.length) return no('INVALID_REQUEST', 'message or attachments required')
        const r = await turn({ role, agentId, sessionKey: conversation(agentId), id, text, files, thinking: word(p.thinking), queueMode: word(p.queueMode) })
        if (r.ok) uploads.drop(device, (p.attachments ?? []).map(a => a.upload).filter(Boolean)); return r
      })
    })
    // La app abre la rama con la conexión de propietario y aquí se termina de preparar. Al colgar, el agente resume y el chat recibe la nota, aunque ya hayas cerrado la app.
    method('call', 'operator.write', async ({ role, p }) => {
      if (role !== OWNER) return denied
      const r = await calls.begin({ sessionKey: p.sessionKey }); return r.ok ? { ...r, notes: r.notes + ringing.notes(p.answers) } : r
    })
    method('hang', 'operator.write', async ({ device, role, p }) => {
      if (role !== OWNER) return denied
      const id = key(p.idempotencyKey); if (!id) return no('INVALID_REQUEST', 'idempotencyKey is required')
      return once(`${device}:${id}`, () => calls.hang({ sessionKey: p.sessionKey, id, head: p.head, ask: p.ask }))
    })
    // La conexión sin huella no manda texto: solo puede pedir el que guardó la de propietario.
    method('summary', 'operator.write', async ({ device, role, p }) => {
      if (!role) return denied
      const id = key(p.idempotencyKey), agentId = agentOf(p.agentId), text = await summaries.lookup(device)
      if (!id) return no('INVALID_REQUEST', 'idempotencyKey is required'); if (!agentId) return no('INVALID_REQUEST', 'unknown agent'); if (!text) return no('INVALID_REQUEST', 'no summary text saved')
      return once(`${device}:${id}`, () => turn({ role: SUMMARY, agentId, sessionKey: conversation(agentId), id, text }))
    })
    const press = createPress({ outbox, answers, decode: agentControlText, say: ({ sessionKey, id, text }) => { const agentId = agentOf(sessionKey.split(':')[1]); return agentId ? once(id, () => turn({ role: OWNER, agentId, sessionKey, id, text })) : no('INVALID_REQUEST', 'unknown agent') } })
    method('press', 'operator.write', async ({ role, p }) => {
      if (role !== OWNER) return denied
      if (!key(p.id) || !Number.isInteger(p.button) || !key(p.idempotencyKey)) return no('INVALID_REQUEST', 'id, button and idempotencyKey are required')
      const r = await press({ id: p.id, n: p.button, key: p.idempotencyKey }); if (r.ok && !r.again) announce({ id: p.id, sessionKey: r.sessionKey, answer: r.answer }); return r
    })

    // Lo que OpenClaw no guarda en la conversación: lo leen las dos conexiones del móvil.
    method('outbox', 'operator.read', async ({ role, p }) => role ? { ok: true, messages: await outbox.list(String(p.sessionKey ?? ''), Number.isFinite(p.since) ? p.since : undefined) } : denied)
    // Junto a qué mensaje sigue la conversación hacia atrás. Solo da su nombre: leerlo es cosa de OpenClaw, con los permisos de quien lo pide.
    const earlier = createEarlier({ read: readSessionTranscriptVisibleMessageDelta })
    method('earlier', 'operator.read', async ({ role, p }) => {
      if (!role) return denied
      const agentId = agentOf(p.agentId); if (!agentId) return no('INVALID_REQUEST', 'unknown agent'); if (p.before !== undefined && !key(p.before)) return no('INVALID_REQUEST', 'before: expected a message id')
      const sessionKey = conversation(agentId), sessionId = (await getSessionEntryAsync({ agentId, sessionKey }))?.sessionId, messageId = sessionId ? await earlier.before({ agentId, sessionKey, sessionId, id: p.before }) : null
      return messageId ? { ok: true, sessionId, messageId } : { ok: true }
    })
    method('file', 'operator.read', async ({ role, p }) => {
      if (!role) return denied
      const r = key(p.id) && Number.isInteger(p.offset ?? 0) && (p.offset ?? 0) >= 0 ? await outbox.part(p.id, p.offset ?? 0) : null; return r ? { ok: true, ...r } : no('INVALID_REQUEST', 'unknown file')
    })
  },
})
