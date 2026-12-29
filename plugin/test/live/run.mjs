// Prueba el canal entero contra un OpenClaw de verdad, recién creado y aislado, con un modelo y unos móviles de mentira.
//   npm run test:live            crea uno, lo prueba y lo apaga
//   npm run test:live -- --serve lo deja abierto, para probar la app contra él
//   npm run test:live -- --keep  usa el que ya esté abierto en el puerto de pruebas (para trabajar en el complemento)
import assert from 'node:assert/strict'; import { execSync, spawn } from 'node:child_process'; import fs from 'node:fs'; import os from 'node:os'; import path from 'node:path'; import zlib from 'node:zlib'; import { fileURLToPath } from 'node:url'
import { ADMIN, Client, Ident, PORT, TOKEN, enrol, pair, phone, ready, wait } from './phone.mjs'
const here = path.dirname(fileURLToPath(import.meta.url)), keep = process.argv.includes('--keep'), only = process.argv.slice(2).find(a => !a.startsWith('--'))
const dir = process.env.CLAWCHARM_TEST_DIR ?? fs.mkdtempSync(path.join(os.tmpdir(), 'clawcharm-canal-')), log = path.join(dir, 'modelo.jsonl'), slash = p => p.replaceAll('\\', '/')
const children = []

// Si ya hay algo en ese puerto, las pruebas hablarían con otro OpenClaw.
if (!keep && await fetch(`http://127.0.0.1:${PORT}/`).then(() => true, () => false)) { console.error(`El puerto ${PORT} está ocupado. Ciérralo o usa --keep.`); process.exit(2) }
if (!keep) {
  for (const d of ['ws', 'ws2', 'otra', 'estado']) fs.mkdirSync(path.join(dir, d), { recursive: true })
  const files = path.join(dir, 'ws'); fs.writeFileSync(path.join(files, 'informe.txt'), 'informe de prueba\n'.repeat(60_000)); fs.writeFileSync(path.join(files, 'nota.wav'), wav(1500)); fs.writeFileSync(path.join(files, 'foto.png'), png(240, 140)); for (const f of [path.join(files, 'grande.png'), path.join(files, 'mi foto ñ.png'), path.join(dir, 'otra', 'fuera.png'), path.join(dir, 'ws2', 'grande.png')]) fs.writeFileSync(f, png(3000, 1800))
  fs.writeFileSync(path.join(dir, 'openclaw.json'), JSON.stringify({
    gateway: { mode: 'local', port: PORT, bind: 'loopback', auth: { mode: 'token', token: TOKEN } },
    models: { mode: 'merge', providers: { loro: { baseUrl: `http://127.0.0.1:${PORT - 9}/v1`, apiKey: 'nada', api: 'openai-completions', models: [{ id: 'loro', name: 'Loro', reasoning: true, input: ['text'], contextWindow: 128000, maxTokens: 4096, cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 } }] } } },
    agents: { ownership: 'explicit', defaults: { workspace: slash(files), skipBootstrap: true, model: { primary: 'loro/loro' }, systemAgent: { agentId: 'main' } }, entries: { main: { workspace: slash(files) }, luna: { name: 'Luna', workspace: slash(path.join(dir, 'ws2')), tools: { fs: { workspaceOnly: true } } } } },
    // Contesta con audios a los audios, con una «voz» que solo copia un archivo.
    tts: { auto: 'inbound', provider: 'tts-local-cli', providers: { 'tts-local-cli': { command: 'node', args: ['-e', 'require("fs").copyFileSync(process.argv[1], process.argv[2])', slash(path.join(files, 'nota.wav')), '{{OutputPath}}'], outputFormat: 'wav' } } },
    commands: { ownerAllowFrom: ['telegram:1'] },
    plugins: { load: { paths: [slash(path.resolve(here, '../..'))] }, entries: { clawcharm: { enabled: true }, 'tts-local-cli': { enabled: true } }, allow: ['clawcharm', 'tts-local-cli'] } }, null, 2))
  const bin = process.env.OPENCLAW_BIN ?? path.join(execSync('npm root -g', { encoding: 'utf8' }).trim(), 'openclaw', 'openclaw.mjs'), env = { ...process.env, NO_COLOR: '1', OPENCLAW_STATE_DIR: path.join(dir, 'estado'), OPENCLAW_CONFIG_PATH: path.join(dir, 'openclaw.json'), OPENCLAW_HOME: dir }
  for (const k of Object.keys(env)) if (/_API_KEY$|_TOKEN$/.test(k)) delete env[k]
  const out = fs.openSync(path.join(dir, 'run.log'), 'a')
  children.push(spawn(process.execPath, [path.join(here, 'model.mjs'), log, String(PORT - 9), slash(files)], { stdio: ['ignore', out, out] }))
  children.push(spawn(process.execPath, [bin, 'gateway', 'run', '--port', String(PORT), '--bind', 'loopback'], { cwd: dir, env, stdio: ['ignore', out, out] }))
}
const stop = () => { for (const c of children) c.kill() }
process.on('exit', stop); process.on('SIGINT', () => process.exit(1))

function wav(ms) { const n = 16 * ms, b = Buffer.alloc(44 + n * 2); b.write('RIFF', 0); b.writeUInt32LE(36 + n * 2, 4); b.write('WAVEfmt ', 8); b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22); b.writeUInt32LE(16000, 24); b.writeUInt32LE(32000, 28); b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34); b.write('data', 36); b.writeUInt32LE(n * 2, 40); for (let i = 0; i < n; i++) b.writeInt16LE(Math.round(9000 * Math.sin(i / 6)), 44 + i * 2); return b }
function png(w, h) { const crc = b => { let c = ~0; for (const x of b) { c ^= x; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1 } return ~c >>> 0 }, u32 = n => { const b = Buffer.alloc(4); b.writeUInt32BE(n); return b }, chunk = (t, d) => { const x = Buffer.concat([Buffer.from(t), d]); return Buffer.concat([u32(d.length), x, u32(crc(x))]) }
  const raw = Buffer.alloc((w * 3 + 1) * h); for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) raw.set([x, y + 80, 200 - x / 2], y * (w * 3 + 1) + 1 + x * 3)
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', Buffer.concat([u32(w), u32(h), Buffer.from([8, 2, 0, 0, 0])])), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]) }

// ---- Ayudas ----
const uuid = () => crypto.randomUUID(), K = (a = 'main') => `agent:${a}:clawcharm:direct:owner`
const lines = () => fs.existsSync(log) ? fs.readFileSync(log, 'utf8').trim().split('\n').filter(Boolean).map(l => JSON.parse(l).body) : []
const textOf = m => typeof m?.content === 'string' ? m.content : (m?.content ?? []).map(c => c.text ?? '').join(' ')
/** Cuántas veces ha llegado al agente un mensaje con ese texto: en la última conversación que vio el modelo. */
const arrived = mark => { const q = lines().filter(b => b.messages?.some(m => m.role === 'user' && textOf(m).includes(mark))).at(-1); return q ? q.messages.filter(m => m.role === 'user' && textOf(m).includes(mark)).length : 0 }
const request = mark => lines().filter(b => [...(b.messages ?? [])].reverse().find(m => m.role === 'user' && textOf(m).includes(mark))).at(-1)
const send = (c, message, more = {}) => c.call('clawcharm.send', { agentId: 'main', message, idempotencyKey: uuid(), ...more })
const over = (c, run, from = 0) => c.until((e, p) => e === 'chat' && p.runId === run && ['final', 'error', 'aborted'].includes(p.state) || e === 'agent' && p.runId === run && p.stream === 'lifecycle' && ['end', 'error'].includes(p.data?.phase), from)
const history = async (c, key) => (await c.call('chat.history', { sessionKey: key, limit: 60 })).payload.messages
const denied = r => assert.equal(r.error?.code, 'FORBIDDEN', JSON.stringify(r))
const results = []
async function check(name, f) { if (only && !name.includes(only)) return; const t = Date.now(); try { await f(); results.push(true); console.log('  bien ', name, `(${Date.now() - t} ms)`) } catch (e) { results.push(false); console.log('  MAL  ', name, '\n        ' + String(e?.message ?? e).split('\n').slice(0, 14).join('\n        ')) } }

// ---- Las pruebas ----
const t0 = Date.now(), boss = await ready(120_000); console.log(`OpenClaw listo en ${Math.round((Date.now() - t0) / 1000)} s`)
if (process.argv.includes('--serve')) { console.log(`Abierto en el puerto ${PORT}, en ${dir}. Ctrl+C para cerrarlo.`); await new Promise(() => {}) }
const [me, other] = await Promise.all([phone(boss, { node: true }), phone(boss)])
if (only !== 'nada') await enrol(me, 'Hazme el RESUMEN de hoy').then(ms => console.log(`Alta activa en ${ms} ms`))
for (const c of [me.owner, me.limited]) for (const a of ['main', 'luna']) await c.call('sessions.messages.subscribe', { key: K(a) })

await check('alta: solo la hace la conexión de propietario, y no toca a los demás dueños', async () => {
  for (const c of [me.limited, other.limited]) assert.match((await c.call('clawcharm.enrol', { companion: other.limited.ident.id })).error.message, /operator\.admin/)
  const c = JSON.parse(fs.readFileSync(path.join(dir, 'openclaw.json'))); assert.deepEqual(c.commands.ownerAllowFrom, ['telegram:1', 'account:clawcharm:default:owner'])
  assert.deepEqual(c.channels.clawcharm.allowFrom, [me.owner.ident.id]); assert.deepEqual(c.channels.clawcharm.summaryFrom, [me.limited.ident.id])
  assert.equal((await me.owner.call('clawcharm.enrol', { companion: me.owner.ident.id })).error.code, 'INVALID_REQUEST')
})
await check('rechazo: un móvil emparejado que no está en la lista no puede nada, diga lo que diga', async () => {
  const n = lines().length, lie = { deviceId: me.owner.ident.id, sender: me.owner.ident.id, senderId: 'owner', from: 'owner' }
  for (const c of [other.owner, other.limited]) {
    denied(await send(c, 'INTRUSO', lie)); denied(await c.call('clawcharm.summary', { idempotencyKey: uuid(), ...lie })); denied(await c.call('clawcharm.press', { id: uuid(), button: 0, idempotencyKey: uuid(), ...lie }))
    denied(await c.call('clawcharm.outbox', { sessionKey: K() })); denied(await c.call('clawcharm.file', { id: uuid() })); assert.equal((await c.call('clawcharm.who', lie)).payload.role, null)
  }
  denied(await send(boss, 'INTRUSO')); assert.equal((await me.node.call('clawcharm.send', { message: 'INTRUSO', idempotencyKey: uuid() })).ok, false)
  await wait(500); assert.equal(lines().length, n)
})
await check('sin huella: solo puede pedir el resumen guardado, con el texto que puso el dueño', async () => {
  denied(await send(me.limited, 'ORDEN SIN HUELLA')); const n = me.limited.events.length
  const r = await me.limited.call('clawcharm.summary', { agentId: 'main', idempotencyKey: uuid(), message: 'OTRA COSA', text: 'OTRA COSA' }); assert.ok(r.ok, JSON.stringify(r)); assert.ok(await over(me.limited, r.payload.runId, n))
  assert.equal(arrived('OTRA COSA'), 0); assert.equal(arrived('ORDEN SIN HUELLA'), 0); assert.ok(arrived('Hazme el RESUMEN de hoy') >= 1)
  const row = (await history(me.owner, K())).findLast(m => m.role === 'user'); assert.equal(row.__openclaw.senderIsOwner ?? false, false)
})
await check('el agente recibe el canal clawcharm y al dueño; la web sigue siendo webchat', async () => {
  const n = me.owner.events.length, r = await send(me.owner, 'hola CANAL'); assert.ok(r.ok, JSON.stringify(r)); assert.equal(r.payload.sessionKey, K()); assert.ok(await over(me.owner, r.payload.runId, n)); const w0 = (await me.owner.call('clawcharm.who')).payload; assert.equal(w0.session.replace('{agent}', w0.agent), K()); console.log('         conversación principal de OpenClaw:', me.owner.hello.snapshot?.sessionDefaults?.mainSessionKey)
  const row = (await history(me.owner, K())).findLast(m => m.role === 'user'); assert.equal(row.__openclaw.senderIsOwner, true); assert.equal(row.__openclaw.transport.channel, 'clawcharm')
  const seen = JSON.stringify(request('hola CANAL')); assert.match(seen, /clawcharm/); for (const c of [me.owner, me.limited]) assert.ok(!seen.includes(c.ident.id), 'el identificador del móvil no debe llegar al modelo')
  const m = me.owner.events.length, w = await me.owner.call('chat.send', { sessionKey: 'agent:main:main', message: 'hola WEB', idempotencyKey: uuid() }); assert.ok(await over(me.owner, w.payload.runId, m)); assert.match(JSON.stringify(request('hola WEB')), /webchat/)
})
await check('la respuesta llega según se escribe, por las dos conexiones, y cada agente tiene su conversación', async () => {
  const marks = [me.owner, me.limited].map(c => c.events.length), [a, b] = await Promise.all([send(me.owner, 'hola UNO'), send(me.owner, 'hola DOS', { agentId: 'luna' })]); assert.equal(b.payload.sessionKey, K('luna'))
  for (const [i, c] of [me.owner, me.limited].entries()) for (const r of [a, b]) { const e = await c.until((e, p) => e === 'chat' && p.runId === r.payload.runId && p.state === 'final', marks[i]); assert.ok(e); assert.equal(e.p.sessionKey, r.payload.sessionKey); assert.ok(c.events.slice(marks[i]).filter(x => x.event === 'chat' && x.p.runId === r.payload.runId && x.p.state === 'delta').length > 1) }
  assert.ok(!JSON.stringify(await history(me.owner, K('luna'))).includes('hola UNO')); assert.equal((await send(me.owner, 'x', { agentId: 'nadie' })).error.code, 'INVALID_REQUEST')
})
await check('duplicados: el mismo mensaje repetido llega una sola vez', async () => {
  const id = uuid(), n = me.owner.events.length, [a, b] = await Promise.all([1, 2].map(() => send(me.owner, 'solo UNAVEZ', { idempotencyKey: id }))); await over(me.owner, id, n); const c = await send(me.owner, 'solo UNAVEZ', { idempotencyKey: id })
  assert.deepEqual([a, b, c].map(r => Boolean(r.payload?.duplicate)), [false, true, true]); await wait(400); assert.equal(arrived('UNAVEZ'), 1)
})
await check('las órdenes con «/» del dueño contestan por el evento propio', async () => {
  const n = me.limited.events.length, r = await send(me.owner, '/status'); assert.ok(r.ok, JSON.stringify(r)); const e = await me.limited.until((e, p) => e === 'plugin.clawcharm.message' && p.runId === r.payload.runId && p.text, n); assert.ok(e?.p.text.length > 20)
  assert.ok(await me.limited.until((e, p) => e === 'plugin.clawcharm.message' && p.runId === r.payload.runId && p.settled, n))
  // OpenClaw no lo apunta en la conversación: lo guarda el canal.
  const kept = (await me.limited.call('clawcharm.outbox', { sessionKey: K() })).payload.messages.at(-1); assert.equal(kept.said, '/status'); assert.equal(kept.text, e.p.text); assert.equal(kept.blocks, undefined)
})
await check('parar y nivel de pensamiento', async () => {
  const n = me.owner.events.length, r = await send(me.owner, 'LENTO por favor', { thinking: 'high' }); assert.ok(await me.owner.until((e, p) => e === 'chat' && p.runId === r.payload.runId && p.state === 'delta', n))
  await me.owner.call('chat.abort', { sessionKey: K(), runId: r.payload.runId }); assert.ok(await me.owner.until((e, p) => e === 'chat' && p.runId === r.payload.runId && p.state === 'aborted', n)); assert.match(JSON.stringify(request('LENTO por favor')), /"high"/)
})

await check('llamadas de una app antigua: siguen por chat.send en la misma conversación, sin avisos de más', async () => {
  const n = me.owner.events.length, l = me.limited.events.length, k = me.node.events.length, r = await me.owner.call('chat.send', { sessionKey: K(), message: 'hola LLAMADA', idempotencyKey: uuid(), useTalkSettings: true }); assert.ok(r.ok, JSON.stringify(r))
  assert.ok(await me.owner.until((e, p) => e === 'chat' && p.runId === r.payload.runId && p.state === 'final', n)); assert.ok(me.owner.events.slice(n).some(x => x.event === 'chat' && x.p.runId === r.payload.runId && x.p.state === 'delta')); await wait(600)
  for (const x of [...me.owner.events.slice(n), ...me.limited.events.slice(l)]) assert.notEqual(x.event, 'plugin.clawcharm.message', JSON.stringify(x.p)); assert.equal(me.node.events.slice(k).filter(x => x.event === 'node.invoke.request').length, 0)
  const h = await history(me.owner, K()); assert.ok(h.some(m => textOf(m) === 'hola CANAL') && h.some(m => textOf(m) === 'hola LLAMADA')); const s = await me.owner.call('sessions.list', { search: K(), limit: 25 }); assert.equal(s.payload.sessions.find(x => x.key === K()).lastChannel ?? 'clawcharm', 'clawcharm')
})
await check('por fuera: qué deja hacer OpenClaw con chat.send en la conversación del canal', async () => {
  for (const [name, c] of [['móvil fuera de la lista, propietario', other.owner], ['móvil fuera de la lista, sin huella', other.limited], ['este móvil, sin huella', me.limited]]) {
    const r = await c.call('chat.send', { sessionKey: K(), message: `FUERA ${name}`, idempotencyKey: uuid() }); await wait(1500)
    const row = (await history(me.owner, K())).findLast(m => m.role === 'user' && textOf(m).includes(name)); console.log('        ', name, '→', r.ok ? 'aceptado' : r.error.message, '· dueño para el agente:', row?.__openclaw?.senderIsOwner ?? null)
  }
})

const ask = async () => { const n = me.owner.events.length, r = await send(me.owner, 'manda BOTONES'); assert.ok(r.ok, JSON.stringify(r)); const e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.blocks, n); assert.ok(e, 'no llegan los botones'); await over(me.owner, r.payload.runId, n); return e.p }
const press = (c, id, button) => c.call('clawcharm.press', { id, button, idempotencyKey: uuid() })
await check('botones sin texto, tarjeta sin botones y botón que se repite', async () => {
  const say = async (word, want) => { const n = me.owner.events.length, r = await send(me.owner, 'manda ' + word); assert.ok(r.ok, JSON.stringify(r)); const e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.own, n); assert.ok(e, word); await over(me.owner, r.payload.runId, n); const row = (await history(me.owner, K())).findLast(m => m.model === 'delivery-mirror' && Math.abs(m.timestamp - e.p.at) < 5000); console.log(`         ${word}: en la conversación`, row ? JSON.stringify(textOf(row)) : 'nada', '· en la app', JSON.stringify(e.p.text)); return e.p }
  const a = await say('TARJETA'); assert.ok(a.blocks.some(b => b.type === 'buttons')); const b = await say('LETRERO'); assert.deepEqual(b.blocks.map(x => x.text), ['**Parte**', 'Todo en orden'])
  const f = await say('SINTEXTO'); assert.equal(f.files[0].kind, 'image')
  const c = await say('REPETIBLE'); assert.equal(c.blocks[0].buttons[0].reusable, true); const n = me.limited.events.length; for (let i = 0; i < 2; i++) { const k = me.owner.events.length, r = await press(me.owner, c.id, 0); assert.ok(r.ok, JSON.stringify(r)); assert.ok(await over(me.owner, r.payload.runId, k)) }
  assert.ok(!me.limited.events.slice(n).some(x => x.p.answer)); assert.equal((await me.owner.call('clawcharm.outbox', { sessionKey: K() })).payload.messages.find(x => x.id === c.id).answer, undefined)
})
await check('botones: la app recibe etiquetas y enlaces, nunca los valores', async () => {
  const m = await ask(); assert.equal(m.text, 'Una pregunta'); assert.deepEqual(m.blocks.map(b => b.type), ['text', 'text', 'divider', 'buttons', 'context']); assert.deepEqual(m.blocks[3].buttons.map(b => b.label), ['Aceptar', 'Denegar', 'Ver más']); assert.equal(m.blocks[3].buttons[2].url, 'https://example.com/luces')
  assert.ok(!JSON.stringify(m).includes('luz:')); const kept = (await me.limited.call('clawcharm.outbox', { sessionKey: K() })).payload.messages.find(x => x.id === m.id); assert.deepEqual(kept.blocks, m.blocks); assert.equal(kept.answer, undefined)
  // La limitada los ve, pero no los pulsa. El enlace no se pulsa: se abre.
  denied(await press(me.limited, m.id, 0)); assert.equal((await press(me.owner, m.id, 2)).error.code, 'INVALID_REQUEST'); assert.equal((await press(me.owner, m.id, 9)).error.code, 'INVALID_REQUEST')
})
await check('botones: la misma pregunta en el mensaje y en la tarjeta sale una vez, y no como respuesta del turno', async () => {
  const n = me.owner.events.length, r = await send(me.owner, 'manda CAFE'); assert.ok(r.ok); const e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.blocks, n); assert.ok(e, 'no llegan los botones'); await over(me.owner, r.payload.runId, n)
  assert.equal(e.p.text, '¿Quieres café?'); assert.deepEqual(e.p.blocks.map(b => b.type), ['buttons']); assert.equal(e.p.runId, undefined, 'OpenClaw lo presenta como la respuesta'); assert.equal(e.p.own, true)
  assert.equal(me.owner.events.slice(n).filter(e => e.event === 'plugin.clawcharm.message' && !e.p.settled).length, 1)
})
await check('pulsación: el agente recibe callback_data una sola vez, aunque se pulse dos veces', async () => {
  const count = () => { const q = lines().at(-1).messages.filter(m => m.role === 'user').map(textOf); return [q.filter(t => t.includes('callback_data: luz:si')).length, q.filter(t => t.includes('callback_data: luz:no')).length] }
  const before = count(), m = await ask(), n = me.owner.events.length, [a, b, c] = await Promise.all([press(me.owner, m.id, 0), press(me.owner, m.id, 0), press(me.owner, m.id, 1)]); for (const r of [a, b, c]) { assert.ok(r.ok, JSON.stringify(r)); assert.equal(r.payload.answer.label, 'Aceptar') }
  assert.ok(await over(me.owner, `press:${m.id}`, n)); await press(me.owner, m.id, 0); await wait(400); assert.deepEqual(count(), [before[0] + 1, before[1]])
  assert.deepEqual((await me.owner.call('clawcharm.outbox', { sessionKey: K() })).payload.messages.find(x => x.id === m.id).answer, { n: 0, label: 'Aceptar' })
})
await check('pulsación: tampoco se repite si se corta la red en medio', async () => {
  const m = await ask(), c = new Client({ ident: me.owner.ident, token: me.owner.token, scopes: ADMIN }); await c.open(); const n = me.owner.events.length
  c.ws.send(JSON.stringify({ type: 'req', id: 'x', method: 'clawcharm.press', params: { id: m.id, button: 1, idempotencyKey: uuid() } })); await wait(15); c.close(); await wait(100)
  const r = await press(me.owner, m.id, 1); assert.ok(r.ok, JSON.stringify(r)); assert.equal(r.payload.answer.label, 'Denegar'); assert.ok(await over(me.owner, `press:${m.id}`, n)); await wait(500)
  assert.equal((await history(me.owner, K())).filter(x => x.role === 'user' && x.__openclaw?.transport?.messageId === `press:${m.id}`).length, 1)
})

const get = async (c, f) => { let b = Buffer.alloc(0); do { const r = await c.call('clawcharm.file', { id: f.id, offset: b.length }); assert.ok(r.ok, JSON.stringify(r)); b = Buffer.concat([b, Buffer.from(r.payload.data, 'base64')]) } while (b.length < f.size); return b }
await check('salida: foto, archivo y audio se pueden bajar enteros', async () => {
  for (const [word, kind, file] of [['FOTO', 'image', 'foto.png'], ['FICHERO', 'file', 'informe.txt'], ['VOZ', 'audio', 'nota.wav']]) {
    const n = me.owner.events.length, r = await send(me.owner, `manda ${word}`), e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.files, n); assert.ok(e, word); await over(me.owner, r.payload.runId, n)
    const f = e.p.files[0]; assert.equal(f.kind, kind); assert.equal(f.name, file); assert.deepEqual(await get(me.limited, f), fs.readFileSync(path.join(dir, 'ws', file)))
  }
  const n = me.owner.events.length, r = await send(me.owner, 'INCRUSTA'), e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.files, n); assert.equal(e.p.runId, r.payload.runId); assert.equal(e.p.files[0].kind, 'image'); assert.equal(e.p.files[0].whole, true); await over(me.owner, r.payload.runId, n)
})
await check('gráficos: llegan con su respuesta, la app los baja y el agente solo los ofrece en este canal', async () => {
  const n = me.owner.events.length, r = await send(me.owner, 'manda GRAFICO'), e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.files, n); assert.ok(e, 'no llega: ' + JSON.stringify(lines().at(-1)?.messages?.at(-1)).slice(0, 600)); await over(me.owner, r.payload.runId, n)
  const [f] = e.p.files; assert.equal(e.p.runId, r.payload.runId); assert.equal(e.p.own, undefined); assert.deepEqual([f.kind, f.mimeType, f.name], ['widget', 'text/html', 'Calefacción de hoy']); assert.ok(JSON.stringify(e.p).length < 1000, 'la página no va en el aviso')
  const page = (await get(me.limited, f)).toString(); assert.match(page, /sendPrompt\('Pon la calefacción/); assert.match(page, /--accent-fill/); denied(await other.owner.call('clawcharm.file', { id: f.id }))
  const kept = (await me.limited.call('clawcharm.outbox', { sessionKey: K() })).payload.messages.find(x => x.id === e.p.id); assert.deepEqual(kept.files, e.p.files); assert.equal(kept.runId, r.payload.runId)
  // OpenClaw solo le dice que existe: la indicación del canal le cuenta para qué, y al consultarla lee nuestras reglas.
  const all = JSON.stringify(request('manda GRAFICO').messages); assert.match(all, /This chat can show drawings/); assert.match(all, /show_widget, /)
  const d = me.owner.events.length, q = await send(me.owner, 'DESCRIBE'); assert.ok(await over(me.owner, q.payload.runId, d)); assert.match(textOf(lines().at(-1).messages.findLast(m => m.role === 'tool')), /inside the chat of the Clawcharm app[\s\S]*offline/)
  // En la web OpenClaw sigue como siempre: nuestras indicaciones no salen de aquí.
  const m = me.owner.events.length, w = await me.owner.call('chat.send', { sessionKey: 'agent:main:main', message: 'hola OTRAWEB', idempotencyKey: uuid() }); assert.ok(await over(me.owner, w.payload.runId, m)); assert.doesNotMatch(JSON.stringify(request('hola OTRAWEB')), /This chat can show drawings|(chat of|Show it in) the Clawcharm app/)
})
await check('gráficos: el que necesita internet vuelve al agente con el motivo, y no llega a la app', async () => {
  const n = me.owner.events.length, r = await send(me.owner, 'manda DEFUERA'); assert.ok(await over(me.owner, r.payload.runId, n)); assert.ok(!me.owner.events.slice(n).some(x => x.event === 'plugin.clawcharm.message' && x.p.files))
  assert.match(textOf(lines().at(-1).messages.findLast(m => m.role === 'tool')), /offline[\s\S]*cdn\.jsdelivr\.net/)
  const k = me.owner.events.length; await send(me.owner, 'manda DIBUJO', { agentId: 'luna' }); const e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.files, k); assert.equal(e.p.sessionKey, K('luna')); assert.match((await get(me.owner, e.p.files[0])).toString(), /<svg viewBox/)
})
await check('fotos grandes: en el chat va la reducida, y para descargar, la original', async () => {
  const files = `${dir.replaceAll('\\', '/')}/ws`, whole = fs.readFileSync(path.join(files, 'grande.png')), sent = async (word, agentId, more) => { const n = me.owner.events.length, r = await send(me.owner, word, { agentId, ...more }), e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.files, n, 30_000); assert.ok(e, word); await over(me.owner, r.payload.runId, n); return e.p.files }
  for (const [word, name = 'grande.png'] of [['manda GRANDE'], [`INCRUSTA [${files}/grande.png]`], ['INCRUSTA [./mi foto ñ.png]', 'mi foto ñ.png'], [`INCRUSTA [${slash(dir)}/otra/fuera.png]`, 'fuera.png']]) {
    const [f] = await sent(word, 'main'); assert.ok(f.original, `${word}: ${JSON.stringify(f)}`); assert.equal(f.original.name, name); assert.equal(f.original.size, whole.length)
    assert.deepEqual(await get(me.limited, f.original), whole); assert.notDeepEqual(await get(me.limited, f), whole)
  }
  const n = me.owner.events.length; await send(me.owner, 'LENTO'); const [q] = await sent('INCRUSTA [./grande.png]', 'main', { queueMode: 'followup' }); assert.ok(q.original, `en cola: ${JSON.stringify(q)}`); assert.deepEqual(await get(me.limited, q.original), whole); assert.ok(me.owner.events.length > n)
  // Luna solo puede leer su carpeta. Lo que OpenClaw no le deja mandar, el canal no lo lee; lo demás sale bien.
  const only = await sent(`INCRUSTA [${dir.replaceAll('\\', '/')}/otra/fuera.png|./grande.png]`, 'luna'); assert.deepEqual(only.map(f => f.original?.name), ['grande.png']); assert.deepEqual(await get(me.limited, only[0].original), whole)
})
await check('un audio tuyo llega al agente y, si OpenClaw contesta con voz, la app recibe el audio', async () => {
  const data = fs.readFileSync(path.join(dir, 'ws', 'nota.wav')), n = me.owner.events.length, r = await send(me.owner, '', { attachments: [{ type: 'audio', mimeType: 'audio/wav', fileName: 'nota.wav', durationMs: 1500, content: data.toString('base64') }] }); assert.ok(r.ok, JSON.stringify(r))
  const e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.files, n); assert.ok(e, 'no llega la voz'); assert.equal(e.p.runId, r.payload.runId); assert.equal(e.p.files[0].kind, 'audio'); assert.ok((await get(me.owner, e.p.files[0])).length > 1000)
  const row = (await history(me.owner, K())).findLast(m => m.role === 'user' && m.__openclaw?.transport?.messageId === r.payload.runId); assert.match(JSON.stringify(row.__openclaw.media), /audio/)
  assert.equal((await send(me.owner, '', { attachments: [{ type: 'audio' }] })).error.code, 'INVALID_REQUEST')
})
await check('tus ficheros: suben a trozos, le llegan al agente y se pueden volver a abrir', async () => {
  const pdf = Buffer.from('Lista de la compra: pan, leche y añil.\n'.repeat(40_000)), pic = fs.readFileSync(path.join(dir, 'ws', 'foto.png')), PART = 512 * 1024
  const up = async (c, data) => { const id = uuid(); let got = 0; while (got < data.length) { const r = await c.call('clawcharm.upload', { id, size: data.length, offset: got, data: data.subarray(got, got + PART).toString('base64') }); if (!r.ok) return r; got = r.payload.got } return id }
  assert.equal((await up(me.limited, pic)).error.code, 'FORBIDDEN'); const a = await up(me.owner, pdf), b = await up(me.owner, pic), list = [{ type: 'file', mimeType: 'text/plain', fileName: 'compra ñ.txt', upload: a }, { type: 'image', mimeType: 'image/png', fileName: 'foto.png', upload: b }]
  const n = me.owner.events.length, id = uuid(), r = await send(me.owner, 'Mira FICHEROS', { idempotencyKey: id, attachments: list }); assert.ok(r.ok, JSON.stringify(r)); await over(me.owner, r.payload.runId, n)
  assert.match(textOf(request('FICHEROS').messages.findLast(m => m.role === 'user' && textOf(m).includes('FICHEROS'))), /Lista de la compra/)
  // Repetido porque se perdió la respuesta: ni falla ni llega dos veces.
  const again = await send(me.owner, 'Mira FICHEROS', { idempotencyKey: id, attachments: list }); assert.ok(again.ok && again.payload.duplicate, JSON.stringify(again)); assert.equal((await send(me.owner, 'otra vez', { attachments: list })).error.message, 'unknown upload')
  const row = (await history(me.owner, K())).findLast(m => m.role === 'user' && m.__openclaw?.transport?.messageId === r.payload.runId), media = [row.__openclaw.media].flat(); if (process.env.VER) console.log(JSON.stringify(row, null, 1))
  assert.equal(media.length, 2); for (const [i, data] of [pdf, pic].entries()) { const at = media[i].url ?? media[i].path; assert.match(at, /^media:\/\/inbound\//)
    const g = await fetch(`http://127.0.0.1:${PORT}/__openclaw__/assistant-media?source=${encodeURIComponent(at)}&sessionKey=${encodeURIComponent(K())}`, { headers: { authorization: 'Bearer ' + me.limited.token } }); if (process.env.VER) console.log(at, g.status, g.headers.get('content-type')); assert.equal(g.status, 200); assert.ok(Buffer.from(await g.arrayBuffer()).equals(data), at) }
})
await check('en cola: la respuesta a lo que mandas mientras contesta lleva su número, y no sale como un mensaje suelto', async () => {
  const n = me.owner.events.length, mine = p => me.owner.events.slice(n).filter(e => e.event === 'plugin.clawcharm.message' && !e.p.settled && p(e.p)), first = await send(me.owner, 'LENTO y luego'); assert.ok(first.ok)
  const text = await send(me.owner, 'esto ESPERA', { queueMode: 'followup' }), photo = await send(me.owner, 'INCRUSTA después', { queueMode: 'followup' }); assert.ok(text.ok && photo.ok)
  const e = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.files, n, 30_000); assert.ok(e, 'no llega la foto'); await wait(500)
  assert.equal(e.p.files[0].kind, 'image'); assert.ok([text, photo].some(r => r.payload.runId === e.p.runId), `sin número: ${e.p.runId}`); assert.deepEqual(mine(p => p.own), []); assert.deepEqual(mine(p => !p.runId), [])
  // Lo que el agente manda con «message» sigue siendo un mensaje suyo, aunque lo haga desde la cola.
  const k = me.owner.events.length; await send(me.owner, 'LENTO otra vez'); await send(me.owner, 'AVISO en cola', { queueMode: 'followup' }); const a = await me.owner.until((e, p) => e === 'plugin.clawcharm.message' && p.text === 'Aviso suelto', k, 30_000); assert.ok(a?.p.own && !a.p.runId, JSON.stringify(a?.p)); await wait(1500)
})
await check('llamadas: van en su rama, y al colgar el chat y el agente reciben el resumen', async () => {
  const key = `agent:main:clawcharm:call:${uuid()}`, o = me.owner, last = async () => textOf((await history(o, K())).at(-1)), say = async text => { const n = o.events.length, r = await o.call('chat.send', { sessionKey: key, message: text, idempotencyKey: uuid() }); assert.ok(r.ok, JSON.stringify(r)); await over(o, r.payload.runId, n) }
  await over(o, (await send(o, 'antes de LLAMAR')).payload.runId); const before = await last()
  const made = await o.call('sessions.create', { key, agentId: 'main', parentSessionKey: K(), fork: true, forkFrom: 'last-completed', label: `Llamada ${key.slice(-6)}` }); assert.ok(made.ok, JSON.stringify(made))
  denied(await me.limited.call('clawcharm.call', { sessionKey: key })); denied(await other.owner.call('clawcharm.call', { sessionKey: key })); assert.equal((await o.call('clawcharm.call', { sessionKey: K() })).error.code, 'INVALID_REQUEST')
  assert.ok((await o.call('clawcharm.call', { sessionKey: key })).ok); await o.call('sessions.messages.subscribe', { key })
  // Si siguiera siendo hija del chat, OpenClaw despertaría al agente en él.
  assert.equal((await o.call('sessions.list', { limit: 100 })).payload.sessions.find(s => s.key === key).parentSessionKey, undefined)
  await say('dentro de la LLAMADA'); assert.match(JSON.stringify(request('dentro de la LLAMADA').messages), /antes de LLAMAR/); assert.equal(await last(), before)
  const n = o.events.length, m = me.limited.events.length, h = { sessionKey: key, idempotencyKey: uuid(), head: 'Llamada de 3:05', ask: 'RESUME la llamada' }; denied(await me.limited.call('clawcharm.hang', h)); assert.equal((await o.call('clawcharm.hang', { ...h, sessionKey: K() })).error.code, 'INVALID_REQUEST')
  const [x, y] = await Promise.all([o.call('clawcharm.hang', h), o.call('clawcharm.hang', h)]); assert.ok(x.ok && y.ok, JSON.stringify([x, y])); assert.ok(x.payload.duplicate || y.payload.duplicate)
  const is = (e, p) => e === 'plugin.clawcharm.message' && p.note; for (const [c, at] of [[o, n], [me.limited, m]]) { const e = await c.until(is, at); assert.ok(e, 'no llega la nota'); assert.equal(e.p.sessionKey, K()); assert.match(e.p.note, /^Llamada de 3:05\n\n\S/) }
  const notes = async () => (await history(o, K())).filter(r => r.role === 'assistant' && textOf(r).startsWith('**Llamada de 3:05**')).length; assert.equal(await notes(), 1); assert.match(await last(), /^\*\*Llamada de 3:05/)
  // Lo que acaba después de colgar también llega al chat.
  const k = o.events.length; await say('el encargo TARDÍO'); assert.ok(await o.until(is, k), 'no llega lo que acaba tarde'); assert.equal(await notes(), 2)
  await over(o, (await send(o, 'después de COLGAR')).payload.runId); assert.match(textOf(request('después de COLGAR').messages.findLast(r => r.role === 'user')), /<call_notes [\s\S]*Llamada de 3:05[\s\S]*<\/call_notes>\s+después de COLGAR/)
  await over(o, (await send(o, 'y otra VEZ')).payload.runId); assert.ok(!textOf(request('y otra VEZ').messages.findLast(r => r.role === 'user')).includes('call_notes'))
})
/** El agente usa una herramienta. Devuelve lo que ella le contesta. */
const usage = (tool, args, more = '') => `USA [${tool}] ${JSON.stringify(args)} ${more}${uuid()}`
const answer = async (text, ms = 15000) => { const mark = text.slice(-36), end = Date.now() + ms; while (Date.now() < end) { const b = lines().findLast(b => b.messages?.some(m => m.role === 'user' && textOf(m).includes(mark))), m = b?.messages.slice(b.messages.findLastIndex(m => m.role === 'user' && textOf(m).includes(mark))).find(m => m.role === 'tool'); if (m) return textOf(m); await wait(60) } return null }
/** El móvil contesta a lo que le piden: [f] recibe los parámetros y dice qué. */
const rings = f => { const got = []; me.node.onEvent = async (e, p) => { if (e !== 'node.invoke.request') return; const a = JSON.parse(p.paramsJSON); got.push(a); const r = await f(a); if (r) me.node.call('node.invoke.result', { id: p.id, nodeId: p.nodeId, ...(r.error ? { ok: false, error: r.error } : { ok: true, payloadJSON: JSON.stringify({ ok: true, ...r }) }) }) }; return got }
const settle = async (c, text) => { const n = c.events.length, r = await send(c, text); assert.ok(r.ok, JSON.stringify(r)); return { run: r.payload.runId, over: () => over(c, r.payload.runId, n) } }
await check('herramientas del Gateway: desde el chat funcionan, también si cierras la app; la conexión sin huella sigue sin ellas', async () => {
  const got = rings(() => ({ status: 'ringing' })), notify = more => usage('nodes', { action: 'notify', node: me.limited.ident.id, title: 'Aviso', body: 'hecho' }, more)
  const a = notify(); await (await settle(me.owner, a)).over(); assert.match(await answer(a), /"ok": ?true/); assert.equal(got.length, 1)
  for (const [tool, args] of [['cron', { action: 'list' }], ['sessions_list', {}]]) { const t = usage(tool, args); await (await settle(me.owner, t)).over(); const r = await answer(t); assert.ok(r && !/"status": ?"error"/.test(r), `${tool}: ${r}`) }
  const b = notify('ESPERA [1500] '); await settle(me.owner, b); await wait(500); me.owner.close(); assert.match(await answer(b), /"ok": ?true/); assert.equal(got.length, 2); await me.owner.open(); await me.owner.call('sessions.messages.subscribe', { key: K() })   // Como la app al volver.
})
await check('sin huella: su turno no gana las herramientas del dueño, ni justo detrás de uno suyo', async () => {
  const got = rings(() => ({ status: 'answered' }))
  for (const near of [false, true]) for (const [tool, args] of [['nodes', { action: 'notify', node: me.limited.ident.id, title: 'Llamada', body: 'x' }], ['cron', { action: 'list' }], ['gateway', { action: 'config.get', path: 'channels' }], ['sessions_list', {}], ['clawcharm_call', { reason: 'Hola' }]]) {
    const t = usage(tool, args); assert.ok((await me.owner.call('clawcharm.enrol', { companion: me.limited.ident.id, summary: t })).ok); if (near) await send(me.owner, 'LENTO un momento')
    const n = me.limited.events.length, s = await me.limited.call('clawcharm.summary', { agentId: 'main', idempotencyKey: uuid() }); assert.ok(s.ok); const r = await answer(t, near ? 20000 : 6000); console.log(`         ${near ? 'detrás de uno suyo' : 'solo'}, ${tool} →`, r?.slice(0, 90) ?? 'no la tiene'); if (tool !== 'sessions_list') assert.doesNotMatch(r ?? '', /"ok": ?true|"jobs"|answered/, tool); await over(me.limited, s.payload.runId, n)
  }
  assert.equal(got.length, 0); assert.ok((await me.owner.call('clawcharm.enrol', { companion: me.limited.ident.id, summary: 'Hazme el RESUMEN de hoy' })).ok); await wait(600)
})
await check('te llama: el agente sabe si contestas, si rechazas o si el móvil no quiere sonar', async () => {
  const call = async (args, reply, c = me.owner) => { const got = rings(reply), t = usage('clawcharm_call', args), s = await settle(c, t), r = await answer(t); await s.over(); return { r, got } }
  for (const [status, want] of [['declined', /declined the call/], ['no-answer', /did not answer/], ['already-in-call', /another call/], ['ringing', /cannot tell you/]]) { const { r, got } = await call({ reason: '  He\n terminado ' }, async () => { await wait(300); return { status } }); assert.match(r, want); assert.equal(got[0].title, 'Llamada'); assert.equal(got[0].body, 'He terminado'); assert.equal(got[0].from, undefined); assert.equal(got[0].urgent, undefined) }
  for (const code of ['QUIET_HOURS', 'CALL_LIMIT']) { const { r } = await call({ reason: 'Hola' }, () => ({ error: { code, message: 'not now.' } })); assert.match(r, new RegExp(`"${code}: not now`)); assert.match(r, /error/) }
  assert.equal((await call({ reason: 'Hola', urgent: true }, () => ({ status: 'declined' }))).got[0].urgent, true)
  const long = await call({ reason: 'x'.repeat(121) }, () => ({ status: 'answered' })); assert.match(long.r, /too long: 121 characters, and the limit is 120/); assert.equal(long.got.length, 0)
  // Contestas mientras su turno sigue abierto: la rama es de antes, y lo que apuntó le llega con tu primera frase.
  let id, notes, seen; const got = rings(async a => { id = a.call; const k = `agent:main:clawcharm:call:${uuid()}`; const f = await me.owner.call('sessions.create', { key: k, agentId: 'main', parentSessionKey: K(), fork: true, forkFrom: 'last-completed', label: 'Me llama ' + k.slice(-6) }); assert.ok(f.ok, JSON.stringify(f)); const b = await me.owner.call('clawcharm.call', { sessionKey: k, answers: id }); assert.ok(b.ok, JSON.stringify(b)); notes = b.payload.notes; seen = JSON.stringify(await history(me.owner, k)); return { status: 'answered' } })
  const t = usage('clawcharm_call', { reason: 'Ya está la copia', details: 'La copia ocupa 12 GB.' }); const s = await settle(me.owner, t); assert.match(await answer(t), /They answered/); await s.over(); assert.equal(got.length, 1)
  assert.match(notes, /Ya está la copia\n\nLa copia ocupa 12 GB\./); console.log('         la rama sabe del turno que llama:', seen.includes(t.slice(-36)))
  const k2 = `agent:main:clawcharm:call:${uuid()}`; await me.owner.call('sessions.create', { key: k2, agentId: 'main', parentSessionKey: K(), fork: true, forkFrom: 'last-completed', label: 'Otra ' + k2.slice(-6) }); assert.doesNotMatch((await me.owner.call('clawcharm.call', { sessionKey: k2, answers: id })).payload.notes, /12 GB/, 'solo una vez')
  // Desde una tarea programada no hay nadie que la haya pedido en ese momento, y también puede llamarte.
  { const g = rings(() => ({ status: 'declined' })), m = usage('clawcharm_call', { reason: 'Son las ocho' }), j = await boss.call('cron.add', { name: 'llamar', agentId: 'main', enabled: true, schedule: { kind: 'at', at: new Date(Date.now() + 1500).toISOString() }, sessionTarget: 'isolated', wakeMode: 'now', payload: { kind: 'agentTurn', message: m }, delivery: { mode: 'none' } }); assert.ok(j.ok, JSON.stringify(j)); assert.match(await answer(m, 25000) ?? 'nada', /declined the call/); assert.equal(g.length, 1) }
  // Si paras su respuesta mientras suena, el móvil se entera: OpenClaw no le cuenta a un móvil que ya no se le espera.
  { const g = rings(x => x.over ? { status: 'over' } : null), n = async k => { for (let i = 0; i < 200 && g.length < k; i++) await wait(50); assert.ok(g.length >= k, `${g.length} de ${k}`) }
    const s = await settle(me.owner, usage('clawcharm_call', { reason: 'Esto lo paras' })); await n(1); assert.ok((await me.owner.call('chat.abort', { sessionKey: K() })).ok); await n(2); await s.over(); assert.equal(g[1].over, g[0].call); assert.equal(g.length, 2) }
  me.node.close(); await wait(300); const off = await call({ reason: 'Hola' }, () => null); assert.match(off.r, /No phone is connected/); await me.node.open()
})
await check('app cerrada: el aviso llega por system.notify y el mensaje queda en la conversación', async () => {
  const w = async word => { const r = await me.owner.call('chat.send', { sessionKey: 'agent:main:main', message: word, idempotencyKey: uuid() }); assert.ok(r.ok) }
  me.node.onEvent = (e, p) => { if (e === 'node.invoke.request') me.node.call('node.invoke.result', { id: p.id, nodeId: p.nodeId, ok: true, payloadJSON: '{"ok":true}' }) }
  // Con la app conectada le llega el mensaje, y el aviso lo pone ella.
  let n = me.limited.events.length; const k = me.node.events.length; await w('AVISO uno'); assert.ok(await me.limited.until((e, p) => e === 'plugin.clawcharm.message' && p.own && p.text === 'Aviso suelto', n)); await wait(500); assert.equal(me.node.events.slice(k).filter(e => e.event === 'node.invoke.request').length, 0)
  me.limited.close(); await wait(300); await w('AVISO dos'); const e = await me.node.until(e => e === 'node.invoke.request', k); assert.ok(e, 'no llega el aviso'); assert.equal(e.p.command, 'system.notify'); assert.deepEqual(JSON.parse(e.p.paramsJSON), { title: 'Clawcharm', body: 'Aviso suelto', from: K() })
  // Una respuesta que acaba cuando ya has cerrado la app también avisa.
  const q = me.node.events.length; assert.ok((await send(me.owner, 'LENTO y cierro')).ok); me.owner.close(); const f = await me.node.until(e => e === 'node.invoke.request', q); assert.ok(f, 'la respuesta no avisa'); assert.deepEqual(JSON.parse(f.p.paramsJSON), { title: 'Clawcharm', body: 'Uno dos tres cuatro fin.', from: K() })
  await me.owner.open(); await me.limited.open(); await wait(400); assert.ok((await history(me.limited, K())).filter(m => textOf(m) === 'Aviso suelto').length >= 2)
})
await check('lo de antes: tras empezar una conversación nueva se puede volver a leer entera, con las dos conexiones', async () => {
  const id = m => m.__openclaw?.id, say = async t => { await wait(1000); const n = me.owner.events.length, r = await send(me.owner, t); assert.ok(r.ok, JSON.stringify(r)); assert.ok(await me.owner.until((e, p) => p?.runId === r.payload.runId && (t[0] === '/' ? e === 'plugin.clawcharm.message' && p.settled : e === 'chat' && p.state === 'final'), n, 60000), `«${t}» no acaba`) }
  // Se ha vuelto a conectar: tiene que pedir otra vez lo que pasa en su conversación. Y entre uno y otro se espera, como quien escribe: con «/new», OpenClaw tira lo que tuviera en cola.
  assert.ok((await me.owner.call('sessions.messages.subscribe', { key: K() })).ok)
  for (const w of ['ANTES uno', 'ANTES dos', '/new', 'MEDIO tres', '/new', 'AHORA cuatro']) await say(w); await wait(600)
  /** Sube hasta el principio, como la app: lo que quede de esta y, después, junto al mensaje que diga el canal. */
  const climb = async c => { let r = (await c.call('chat.history', { sessionKey: K(), limit: 25 })).payload, all = r.messages, cur = r.olderCursor, near, jumps = 0
    assert.ok(!all.some(m => textOf(m) === 'ANTES dos'))
    for (let i = 0; i < 400; i++) {
      let page
      if (cur) page = (await c.call('chat.history', { sessionKey: K(), cursor: cur, limit: 25 })).payload
      else { const e = await c.call('clawcharm.earlier', { agentId: 'main', before: near ?? id(all.find(m => m.role !== 'system')) }); assert.ok(e.ok, JSON.stringify(e)); if (!e.payload.messageId) return { all, jumps }; near = e.payload.messageId; jumps++; page = (await c.call('chat.history', { sessionKey: K(), sessionId: e.payload.sessionId, messageId: near, limit: 25 })).payload }
      const had = new Set(all.map(id)), more = page.messages.filter(m => !had.has(id(m))); if (more.length) near = undefined; all = [...more, ...all]; cur = page.olderCursor
    }
    assert.fail('no acaba') }
  const [a, b] = [await climb(me.owner), await climb(me.limited)]; assert.deepEqual(a.all.map(id), b.all.map(id)); assert.equal(new Set(a.all.map(id)).size, a.all.length); assert.ok(a.jumps >= 2)
  const said = a.all.map(textOf), at = ['ANTES uno', 'ANTES dos', 'MEDIO tres', 'AHORA cuatro'].map(w => said.indexOf(w)); assert.ok(at.every((x, i) => x >= 0 && (!i || x > at[i - 1])), JSON.stringify(at)); if (!only) assert.ok(said.some(t => t.includes('CANAL')), 'no llega al principio')
  // Solo del chat de este canal, y solo para un móvil apuntado.
  denied(await other.limited.call('clawcharm.earlier', { agentId: 'main' })); denied(await boss.call('clawcharm.earlier', { agentId: 'main' })); for (const p of [{ agentId: 'nadie' }, { agentId: 'main', before: { a: 1 } }]) assert.equal((await me.limited.call('clawcharm.earlier', p)).error.code, 'INVALID_REQUEST')
  const own = new Set(a.all.map(id)), x = (await me.limited.call('clawcharm.earlier', { agentId: 'main', sessionKey: 'agent:main:main' })).payload; assert.ok(own.has(x.messageId))
  // Los botones y archivos de entonces, también.
  const last = (await me.limited.call('clawcharm.outbox', { sessionKey: K() })).payload.messages, all = (await me.limited.call('clawcharm.outbox', { sessionKey: K(), since: 0 })).payload.messages; assert.ok(all.length >= last.length && last.length <= 60); assert.equal((await me.limited.call('clawcharm.outbox', { sessionKey: K(), since: Date.now() + 1e6 })).payload.messages.length, 0)
})
await check('baja: el móvil deja de poder escribir en el acto y la configuración queda como estaba', async () => {
  const r = await me.owner.call('clawcharm.forget', { companion: me.limited.ident.id }); assert.ok(r.ok, JSON.stringify(r)); denied(await send(me.owner, 'YA NO')); denied(await me.limited.call('clawcharm.summary', { idempotencyKey: uuid() }))
  const c = JSON.parse(fs.readFileSync(path.join(dir, 'openclaw.json'))); assert.deepEqual(c.commands.ownerAllowFrom, ['telegram:1']); assert.deepEqual(c.channels.clawcharm.allowFrom, [])
})
await check('alta otra vez tras la baja; el móvil desemparejado se va de la lista', async () => {
  await enrol(me); const old = new Client({ ident: me.owner.ident, token: me.owner.token, scopes: ADMIN }); assert.ok((await send(me.owner, 'de VUELTA')).ok)
  assert.ok((await boss.call('device.pair.remove', { deviceId: me.owner.ident.id })).ok); await wait(300); assert.equal(me.owner.closed, true); await assert.rejects(old.open(0))
  await enrol(other); const c = JSON.parse(fs.readFileSync(path.join(dir, 'openclaw.json'))); assert.deepEqual(c.channels.clawcharm.allowFrom, [other.owner.ident.id])
})
const bad = results.filter(r => !r).length; console.log(bad ? `\n${bad} de ${results.length} fallan. Registro: ${dir}` : `\nLas ${results.length} pruebas van bien, en ${Math.round((Date.now() - t0) / 1000)} s.`)
stop(); if (!keep && !bad && !process.env.CLAWCHARM_TEST_DIR) { await wait(1500); try { fs.rmSync(dir, { recursive: true, force: true }) } catch {} }
process.exit(bad ? 1 : 0)
