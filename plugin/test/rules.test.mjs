// Las reglas del canal, sin OpenClaw: quién entra, qué se guarda y que nada llegue dos veces.
import assert from 'node:assert/strict'; import test from 'node:test'
import { OWNER, OWNER_ENTRY, SUMMARY, addPhone, deviceOf, dropPhone, mainAgentOf, needsPhone, no, phones, roleOf } from '../src/access.js'
import { besideText, brief, cardOf, saidBy, shown, unsaid } from '../src/cards.js'
import { callAgent, createCalls, createNews } from '../src/calls.js'
import { createEarlier } from '../src/earlier.js'
import { createOnce } from '../src/once.js'
import { createFiles } from '../src/files.js'
import { createPress } from '../src/press.js'
import { MAX_REASON, TOLD, TOOL, createRinging, createTool, mayCall } from '../src/ringing.js'
import { createSources, isCopy } from '../src/sources.js'
import { MAX_ALL, MAX_FILE, createUploads, readFiles } from '../src/uploads.js'
import { GUIDE, createPresenter, outside } from '../src/widgets.js'

const A = 'a'.repeat(64), B = 'b'.repeat(64), C = 'c'.repeat(64), cfg = (s, more) => ({ channels: { clawcharm: s }, ...more })
const store = (m = new Map()) => ({ m, registerIfAbsent: async (k, v) => m.has(k) ? false : (m.set(k, structuredClone(v)), true), register: async (k, v) => { m.set(k, structuredClone(v)) }, lookup: async k => m.get(k), delete: async k => m.delete(k), entries: async () => [...m].map(([key, value]) => ({ key, value })) })
const later = (v, ms = 5) => new Promise(r => setTimeout(() => r(v), ms))

test('identidad: solo vale el dispositivo que verificó el Gateway', () => {
  assert.equal(deviceOf({ internal: { operatorDeviceTokenIdentity: { deviceId: A } } }), A)
  // Lo que declara el propio cliente no cuenta, ni un identificador a medias.
  for (const c of [undefined, {}, { connect: { device: { id: A } } }, { deviceId: A }, { internal: {} }, { internal: { operatorDeviceTokenIdentity: { deviceId: 'a' } } }, { internal: { operatorDeviceTokenIdentity: { deviceId: [A] } } }]) assert.equal(deviceOf(c), null)
})
test('lista: cerrada mientras nadie la abra, y sin comodines', () => {
  for (const c of [undefined, {}, cfg({}), cfg({ allowFrom: [] }), cfg({ allowFrom: ['*'] }), cfg({ allowFrom: A }), cfg({ allowFrom: [A.slice(0, 63)] }), cfg({ allowFrom: [A], enabled: false }), cfg({ allowFrom: [B] })]) assert.equal(roleOf(c, A), null)
  const c = cfg({ allowFrom: [A], summaryFrom: [B] }); assert.equal(roleOf(c, A), OWNER); assert.equal(roleOf(c, B), SUMMARY); assert.equal(roleOf(c, C), null); assert.equal(roleOf(c, null), null); assert.equal(roleOf(cfg({ allowFrom: ['null', 'undefined'] }), undefined), null)
})
test('alta: apunta el móvil, respeta a los demás dueños y se repite sin cambiar nada', () => {
  const d = { commands: { ownerAllowFrom: ['telegram:1'] }, channels: { telegram: { enabled: true } } }; assert.ok(needsPhone(d, { owner: A, companion: B })); addPhone(d, { owner: A, companion: B })
  assert.deepEqual(d, { commands: { ownerAllowFrom: ['telegram:1', OWNER_ENTRY] }, channels: { telegram: { enabled: true }, clawcharm: { allowFrom: [A], summaryFrom: [B] } } })
  assert.equal(needsPhone(d, { owner: A, companion: B }), false); const same = structuredClone(d); addPhone(d, { owner: A, companion: B }); assert.deepEqual(d, same); assert.deepEqual(phones(d), [B])
  // La conexión sin huella no gana permisos por estar en las dos listas.
  const x = cfg({ allowFrom: [B] }); addPhone(x, { owner: A, companion: B }); assert.deepEqual(x.channels.clawcharm.allowFrom, [A])
})
test('alta: los móviles que ya no están emparejados se van de la lista', () => {
  const d = cfg({ allowFrom: [C, A], summaryFrom: [B] }); addPhone(d, { owner: A, companion: B, paired: [A, B] }); assert.deepEqual(d.channels.clawcharm, { allowFrom: [A], summaryFrom: [B] })
  const e = cfg({ allowFrom: [C] }); addPhone(e, { owner: A, companion: B }); assert.deepEqual(e.channels.clawcharm.allowFrom, [C, A])
})
test('baja: quita ese móvil y, con el último, deja la configuración como estaba', () => {
  const d = {}; addPhone(d, { owner: A, companion: B }); addPhone(d, { owner: C }); dropPhone(d, [A, B]); assert.deepEqual(d, { channels: { clawcharm: { allowFrom: [C], summaryFrom: [] } }, commands: { ownerAllowFrom: [OWNER_ENTRY] } })
  dropPhone(d, [C]); assert.deepEqual(d.channels.clawcharm.allowFrom, []); assert.equal(d.commands.ownerAllowFrom, undefined)
  const e = { commands: { ownerAllowFrom: ['telegram:1'] } }; addPhone(e, { owner: A }); dropPhone(e, [A]); assert.deepEqual(e.commands.ownerAllowFrom, ['telegram:1']); dropPhone({}, [A])
})

test('agente principal: el que diga OpenClaw; si no se decide, uno que exista', () => {
  const list = c => c.ids, fail = () => { throw new Error('no explicit owner') }, c = (ids, own) => ({ ids, agents: { defaults: { systemAgent: { agentId: own } } } })
  assert.equal(mainAgentOf(c(['a', 'b']), () => 'b', list), 'b'); assert.equal(mainAgentOf(c(['a', 'b'], 'b'), fail, list), 'b'); assert.equal(mainAgentOf(c(['a', 'main']), fail, list), 'main'); assert.equal(mainAgentOf(c(['a', 'b'], 'x'), fail, list), 'a')
})

test('duplicados: a la vez, después y tras reiniciar OpenClaw', async () => {
  const s = store(); let n = 0; const run = () => { n++; return later({ ok: true, runId: 'r' }) }, once = createOnce(s)
  const [a, b] = await Promise.all([once('k', run), once('k', run)]); assert.deepEqual([a, b], [{ ok: true, runId: 'r' }, { ok: true, runId: 'r', duplicate: true }])
  assert.deepEqual(await once('k', run), { ok: true, runId: 'r', duplicate: true }); assert.deepEqual(await createOnce(s)('k', run), { ok: true, runId: 'r', duplicate: true }); assert.equal(n, 1)
})
test('duplicados: lo que se rechazó se puede repetir; lo que quedó a medias, no', async () => {
  const s = store(), once = createOnce(s); let n = 0
  assert.equal((await once('k', async () => { n++; return no('UNAVAILABLE', 'x') })).ok, false); assert.equal((await once('k', async () => { n++; throw new Error('roto') })).message, 'roto'); assert.equal((await once('k', async () => { n++; return { ok: true } })).ok, true); assert.equal(n, 3)
  await s.register('medias', { state: 'going' }); const r = await createOnce(s)('medias', async () => { n++; return { ok: true } }); assert.equal(r.ok, false); assert.equal(r.unsure, true); assert.equal(n, 3)
})

const P = { title: 'Luces', blocks: [{ type: 'text', text: '¿Apago?' }, { type: 'divider' }, { type: 'chart', title: 'x' }, { type: 'buttons', buttons: [
  { label: 'Sí', style: 'success', action: { type: 'callback', value: '::luz:si' } }, { label: 'Estado', action: { type: 'command', command: '/status' } }, { label: 'Web', action: { type: 'url', url: 'https://example.com' } }, { label: 'Malo', action: { type: 'url', url: 'javascript:alert(1)' } },
  { label: 'Aprobar', action: { type: 'approval', approvalId: 'x', approvalKind: 'exec', decision: 'allow-once' } }, { label: 'Viejo', value: 'v' }, { label: 'Gris', disabled: true, action: { type: 'callback', value: 'z' } }, { label: '  ' }] }, { type: 'context', text: 'pie' }] }
const decode = v => v.startsWith('::') ? `callback_data: ${v.slice(2)}` : undefined

test('botones: la app recibe etiquetas y enlaces; lo que no sabe pulsar se queda en texto', () => {
  const c = cardOf(P); assert.deepEqual(c.blocks.map(b => b.type), ['text', 'text', 'divider', 'context', 'buttons', 'context']); assert.equal(c.blocks[3].text, 'Malo · Aprobar · Gris')
  assert.deepEqual(c.blocks[4].buttons, [{ n: 0, label: 'Sí', style: 'success' }, { n: 1, label: 'Estado', style: 'secondary' }, { n: 2, label: 'Web', style: 'secondary', url: 'https://example.com' }, { n: 3, label: 'Viejo', style: 'secondary' }])
  const s = JSON.stringify(shown('i', { sessionKey: 'k', at: 1, text: 't', ...c }, { n: 0, label: 'Sí', device: A })); for (const x of ['luz:si', '/status', A, 'approvalId']) assert.ok(!s.includes(x), x)
  for (const x of [undefined, {}, { blocks: [] }, { blocks: [null, { type: 'chart' }, { type: 'buttons', buttons: [null, {}] }] }]) assert.equal(cardOf(x), null)
  // Sin botones, lo escrito no se pierde.
  assert.deepEqual(cardOf({ title: 'Parte', blocks: [{ type: 'text', text: 'Todo en orden' }, { type: 'buttons', buttons: [{ label: 'x' }] }] }), { blocks: [{ type: 'text', text: '**Parte**' }, { type: 'text', text: 'Todo en orden' }, { type: 'context', text: 'x' }], buttons: [] })
  // Junto a un texto que ya dice lo mismo, solo los botones.
  assert.deepEqual(besideText(cardOf(P)).blocks.map(b => b.type), ['buttons']); assert.equal(besideText(cardOf({ title: 'Parte', blocks: [] })), null); assert.equal(besideText(null), null)
  assert.equal(brief({ text: '', blocks: [{ type: 'text', text: '**Parte**' }] }), 'Parte'); assert.equal(brief({ text: 'Hola', blocks: [] }), 'Hola'); assert.equal(brief({ text: '', files: [{ name: 'a.txt' }] }), 'a.txt'); assert.equal(brief({ text: '' }), '')
})
test('botones: lo que ya dice el mensaje no se repite en la tarjeta', () => {
  const b = { type: 'buttons', buttons: [] }, t = text => ({ type: 'text', text }), line = { type: 'divider' }
  assert.deepEqual(unsaid([t('☕ ¿Quieres café?'), b], '☕ ¿Quieres café?'), [b])
  assert.deepEqual(unsaid([t('**Luces**'), line, b], 'Luces\n¿Las apago?'), [b])
  assert.deepEqual(unsaid([t('¿Las apago?'), line, b], 'Una pregunta'), [t('¿Las apago?'), line, b])
  assert.deepEqual(unsaid([t('Parte'), t('Todo en orden')], ''), [t('Parte'), t('Todo en orden')])
})
test('fotos: se guarda también la original; si no se puede, se dice', async () => {
  const store = () => { const m = new Map(); return { register: async (k, bytes) => { m.set(k, { bytes }) }, lookup: async k => m.get(k) } }, big = Buffer.alloc(900, 1), small = Buffer.alloc(90, 2)
  const make = load => createFiles({ blobs: store(), originals: store(), load }), one = (files, u, origin) => files.keep(u, {}, origin)
  const a = make(async (u, o) => o.optimizeImages === false ? { buffer: big, contentType: 'image/png', fileName: 'foto.png' } : { buffer: small, contentType: 'image/jpeg', fileName: 'foto.jpg' }), f = await one(a, '/x/foto.png')
  assert.equal(f.size, 90); assert.equal(f.original.name, 'foto.png'); assert.equal(f.original.size, 900); assert.deepEqual(Buffer.from((await a.part(f.original.id, 0)).data, 'base64'), big); assert.deepEqual(Buffer.from((await a.part(f.id, 0)).data, 'base64'), small)
  const same = await one(make(async () => ({ buffer: small, contentType: 'image/png' })), 'y.png'); assert.equal(same.original, undefined); assert.equal(same.whole, true)
  const heavy = await one(make(async (u, o) => { if (o.optimizeImages === false) throw new Error('too big'); return { buffer: small, contentType: 'image/jpeg' } }), 'z.jpg'); assert.equal(heavy.whole, undefined); assert.equal(heavy.original, undefined)
  // De una respuesta llega la copia: que sea igual a sí misma no la hace original.
  const reply = make(async (u, o) => u === '/ws/a.png' && o.optimizeImages === false ? { buffer: big, contentType: 'image/png', fileName: 'a.png' } : { buffer: small, contentType: 'image/jpeg' })
  assert.equal((await one(reply, '/copia.jpg', { url: '/ws/a.png', how: {} })).original.size, 900); const lost = await one(reply, '/copia.jpg', null); assert.equal(lost.whole, undefined); assert.equal(lost.original, undefined)
  let reads = 0; const doc = make(async () => { reads++; return { buffer: big, contentType: 'application/pdf' } }); await one(doc, 'a.pdf'); assert.equal(reads, 1)
})
test('fotos de una respuesta: se busca el archivo que nombró el agente, y ante la duda no se adivina', () => {
  let t = 1000; const id = n => `${n}---12345678-1234-1234-1234-123456789abc`, copy = n => `/estado/media/outbound/${id(n)}`, make = () => createSources({ ours: k => k === 'mia', read: x => [...x.matchAll(/MEDIA:(.+)/g)].map(m => m[1]), now: () => t })
  assert.ok(isCopy(copy('a.jpg').replace('.jpg', '') + '.jpg')); assert.ok(isCopy('C:\\e\\media\\outbound\\12345678-1234-1234-1234-123456789abc.jpg')); assert.ok(!isCopy('/ws/a.png')); assert.ok(!isCopy('https://x.es/media/a.png'))
  const c = n => `/estado/media/outbound/${n}---12345678-1234-1234-1234-123456789abc.jpg`, says = (s, text, runId, role = 'assistant', sessionKey = 'mia') => s.hear({ sessionKey, runId, message: { role, content: [{ type: 'text', text }] } })
  let s = make(); says(s, 'Toma\nMEDIA:./sub/mi foto ñ.png', 'r1'); assert.deepEqual(s.find('mia', 'r1', [c('x')], ['mi foto ñ.png']), ['./sub/mi foto ñ.png']); assert.deepEqual(s.find('mia', 'r1', [c('mi_foto_ñ')]), ['./sub/mi foto ñ.png']); assert.deepEqual(s.find('mia', 'otro', [c('x')], ['mi foto ñ.png']), [null]); assert.deepEqual(s.find('mia', 'otro', [c('x')], ['mi foto ñ.png'], true), ['./sub/mi foto ñ.png']); assert.deepEqual(s.find('mia', 'r1', [c('otra')]), [null])
  // Una que OpenClaw no ha dejado pasar no corre el sitio de las demás.
  s = make(); says(s, 'MEDIA:/fuera/no.png\nMEDIA:C:\\ws\\si.png', 'r1'); assert.deepEqual(s.find('mia', 'r1', [c('si')], ['si.png']), ['C:\\ws\\si.png'])
  s = make(); says(s, 'MEDIA:/a/foto.png\nMEDIA:/b/foto.png', 'r1'); assert.deepEqual(s.find('mia', 'r1', [c('foto')], ['foto.png']), [null]); assert.deepEqual(s.find('mia', 'r1', [c('foto'), c('foto')], ['foto.png', 'foto.png']), ['/a/foto.png', '/b/foto.png'])
  // Ni lo que escribes tú, ni lo que devuelve una herramienta, ni otra conversación.
  s = make(); says(s, 'MEDIA:/etc/a.png', 'r1', 'user'); says(s, 'MEDIA:/etc/a.png', 'r1', 'toolResult'); says(s, 'MEDIA:/etc/a.png', 'r1', 'assistant', 'otra'); assert.deepEqual(s.find('mia', 'r1', [c('a')], ['a.png']), [null])
  s = make(); says(s, 'MEDIA:/v/a.png', 'r1'); t += 5000; says(s, 'MEDIA:/n/a.png', 'r2'); assert.deepEqual(s.find('mia', 'r1', [c('a')], ['a.png']), ['/v/a.png']); assert.deepEqual(s.find('mia', undefined, [c('a')], ['a.png']), ['/n/a.png']); t += 11 * 60_000; assert.deepEqual(s.find('mia', 'r1', [c('a')], ['a.png']), [null])
})
test('botones: el agente recibe callback_data, y un valor nunca se vuelve una orden', () => {
  const b = cardOf(P).buttons; assert.equal(saidBy(b[0], decode), 'callback_data: luz:si'); assert.equal(saidBy(b[1], decode), '/status'); assert.equal(saidBy(b[3], decode), 'callback_data: v'); assert.equal(saidBy({ send: 'callback', value: '/exec todo' }, decode), 'callback_data: /exec todo')
})

const world = (say, extra = {}) => { const answers = store(), sent = [], s = createOnce(store()); const press = createPress({ answers, decode, outbox: { get: async id => id === 'm1' ? { sessionKey: 'k', ...cardOf({ blocks: [{ type: 'buttons', buttons: [{ label: 'Sí', action: { type: 'callback', value: '::s' }, ...extra }, { label: 'No', action: { type: 'callback', value: '::n' } }, { label: 'Web', action: { type: 'url', url: 'https://example.com' } }] }] }) } : undefined }, say: m => s(m.id, () => { sent.push(m.text); return say(sent.length) }) }); return { press, sent, answers } }
test('pulsar: una sola vez, aunque se pulse dos veces, y gana la primera respuesta', async () => {
  const { press, sent } = world(() => later({ ok: true, sessionKey: 'k' })); const r = await Promise.all([press({ id: 'm1', n: 0, key: '1' }), press({ id: 'm1', n: 0, key: '2' }), press({ id: 'm1', n: 1, key: '3' })])
  assert.deepEqual(sent, ['callback_data: s']); assert.deepEqual(r.map(x => [x.ok, x.answer.label]), [[true, 'Sí'], [true, 'Sí'], [true, 'Sí']]); assert.equal((await press({ id: 'm1', n: 1, key: '4' })).answer.label, 'Sí'); assert.equal(sent.length, 1)
  for (const x of [{ id: 'otro', n: 0 }, { id: 'm1', n: 7 }, { id: 'm1', n: 2 }]) assert.equal((await press({ ...x, key: 'k' })).ok, false)
})
test('pulsar: si no llega al agente se puede repetir; un botón reutilizable, siempre', async () => {
  const f = world(n => later(n === 1 ? no('UNAVAILABLE', 'x') : { ok: true })); assert.equal((await f.press({ id: 'm1', n: 0, key: '1' })).ok, false); assert.equal((await f.press({ id: 'm1', n: 1, key: '2' })).answer.label, 'No'); assert.deepEqual(f.sent, ['callback_data: s', 'callback_data: n'])
  const u = world(() => later(no('UNAVAILABLE', 'x', { unsure: true }))); await u.press({ id: 'm1', n: 0, key: '1' }); assert.ok(u.answers.m.has('m1'))
  const g = world(() => later({ ok: true }), { reusable: true }); await g.press({ id: 'm1', n: 0, key: '1' }); await g.press({ id: 'm1', n: 0, key: '1' }); await g.press({ id: 'm1', n: 0, key: '2' }); assert.equal(g.sent.length, 2); assert.equal(g.answers.m.size, 0); assert.equal((await g.press({ id: 'm1', n: 0, key: '3' })).again, true)
})

const agentIn = k => /^agent:([^:]+):/.exec(k ?? '')?.[1]
test('gráficos: se nota lo que habría que traer de internet, y no lo que solo se nombra', () => {
  for (const s of ['<script src="https://cdn.jsdelivr.net/npm/d3"></script>', "<script type=module>import x from 'https://esm.sh/x'</script>", '<link rel=stylesheet href=//fonts.bunny.net/css>', '<style>@import "https://a.es/x.css"</style>', '<div style="background:url(https://a.es/f.png)">', '<img alt="x" src=\'http://a.es/f.png\'>', '<svg><image href="https://a.es/f.png"/></svg>', '<script>fetch("https://a.es/datos")</script>', '<script>new WebSocket("wss://a.es")</script>', '<video src="https://a.es/v.mp4">']) assert.ok(outside(s), s)
  for (const s of ['<svg xmlns="http://www.w3.org/2000/svg"><use href="#a"/></svg>', '<img src="data:image/png;base64,AA//BB">', '<p>Mira https://a.es</p>', '<a href="https://a.es">web</a>', '<pre>import x from "https://esm.sh/x"</pre>', '<script>// nota: https://a.es\nconst a = 1 // 2</script>', '<div style="background:url(#g)">']) assert.equal(outside(s), null, s)
})
test('gráficos: solo en la conversación de un móvil apuntado, y el fallo se le cuenta al agente', async () => {
  let now = cfg({ allowFrom: [A], summaryFrom: [B] }); const shown = [], p = createPresenter({ cfg: () => now, agentIn, show: async x => { if (x.title === 'mal') throw new Error('lleno\nmás'); shown.push(x); return 'm1' } }), here = { messageChannel: 'clawcharm', sessionKey: 'agent:main:clawcharm:direct:owner' }
  assert.ok(p.match(here)); for (const c of [undefined, {}, { ...here, messageChannel: 'telegram' }, { ...here, messageChannel: 'webchat' }, { ...here, sessionKey: undefined }]) assert.equal(p.match(c), false)
  const page = (title, source) => p.present({ title, document: { source, html: `<html>${source}` }, context: here })
  const ok = await page('Hola', '<p>hola</p>'); assert.ok(ok.ok); assert.equal(ok.value.receipt.primaryPlatformMessageId, 'm1'); assert.equal(shown[0].html, '<html><p>hola</p>')
  const far = await page('Hola', '<script src="https://a.es/x.js"></script>'); assert.equal(far.ok, false); assert.match(far.error.message, /offline.*https:\/\/a\.es\/x\.js/); assert.equal((await page('mal', '<p>')).error.message, 'Clawcharm could not show it: lleno'); assert.equal(shown.length, 1)
  now = cfg({ allowFrom: [A], summaryFrom: [B], enabled: false }); assert.equal(p.match(here), false); now = cfg({}); assert.equal((await p.availability(here)).ok, false)
  assert.ok(p.description.length <= 160); assert.match(GUIDE, /offline/)
})
test('gráficos: se guardan aparte, con su título, y se bajan enteros', async () => {
  const f = createFiles({ blobs: { m: new Map(), async register(k, b, meta) { this.m.set(k, { bytes: b, meta }) }, async lookup(k) { return this.m.get(k) } }, originals: store(), load: null }), k = await f.page('  Luz de hoy ', '<p>añil</p>')
  assert.deepEqual([k.name, k.kind, k.mimeType, k.size], ['Luz de hoy', 'widget', 'text/html', Buffer.byteLength('<p>añil</p>')]); assert.equal(Buffer.from((await f.part(k.id, 0)).data, 'base64').toString(), '<p>añil</p>'); assert.equal((await f.page('', 'x')).name, 'Gráfico')
})
test('ficheros a trozos: se siguen donde se cortaron, cada uno es de su móvil y caducan', () => {
  let now = 0; const u = createUploads({ now: () => now }), b = Buffer.from('hola, añil'), p = (offset, part, more) => u.part(A, { id: 'fichero-1', size: b.length, offset, data: part.toString('base64'), ...more })
  assert.deepEqual(p(0, b.subarray(0, 4)), { ok: true, got: 4 }); assert.equal(u.take(A, 'fichero-1'), null)
  // El mismo trozo dos veces, o uno que se salta algo, no lo estropea: dice por dónde va.
  assert.equal(p(0, b.subarray(0, 4)).got, 4); assert.equal(p(8, b.subarray(8)).got, 4)
  assert.equal(p(4, b.subarray(4)).got, b.length); assert.equal(u.take(A, 'fichero-1').toString(), 'hola, añil'); assert.equal(u.take(A, 'fichero-1').toString(), 'hola, añil'); assert.equal(u.take(B, 'fichero-1'), null)
  assert.equal(p(b.length, b).ok, false); assert.equal(p(0, b, { size: 5 }).ok, false)
  for (const bad of [{ size: 0 }, { size: MAX_FILE + 1 }, { size: 1.5 }, { size: 4, offset: -1 }, { size: 4, data: undefined }]) assert.equal(u.part(A, { id: 'otro-fichero', size: 4, offset: 0, data: 'aG9sYQ==', ...bad }).ok, false)
  u.drop(A, ['fichero-1']); assert.equal(u.take(A, 'fichero-1'), null)
  p(0, b); now = 11 * 60_000; assert.equal(u.take(A, 'fichero-1'), null); p(0, b); u.forget(A); assert.equal(u.take(A, 'fichero-1'), null)
  // Entre todos no pueden llenar la memoria del equipo.
  const big = n => u.part(A, { id: 'grande-' + n, size: MAX_FILE, offset: 0, data: 'aG9sYQ==' }).ok; assert.deepEqual([big(1), big(2), big(3)], [true, true, false]); assert.equal(MAX_ALL, 2 * MAX_FILE)
})
test('ficheros de un mensaje: dentro de él o ya subidos', () => {
  const up = { type: 'file', mimeType: 'text/plain', fileName: 'a.txt', upload: 'x' }, take = id => id === 'x' ? Buffer.from('hola') : null
  assert.deepEqual(readFiles([up], take).files.map(f => [f.data.toString(), f.name, f.kind]), [['hola', 'a.txt', 'file']]); assert.equal(readFiles([{ ...up, upload: 'y' }], take).error, 'unknown upload'); assert.equal(readFiles([up]).error, 'unknown upload')
  assert.equal(readFiles([{ ...up, upload: undefined, content: 'aG9sYQ==' }]).files[0].data.toString(), 'hola'); assert.ok(readFiles([{ ...up, type: 'otro' }], take).error); assert.ok(readFiles(Array(11).fill(up), take).error)
})

// ---- Llamadas ----
const CHAT = 'agent:main:clawcharm:direct:owner', CALL = 'agent:main:clawcharm:call:12345678-aaaa', said = (role, content, stopReason) => ({ role, content, stopReason })
/** Las llamadas con un OpenClaw de mentira. */
function phone({ entry = { parentSessionKey: CHAT, parentSessionId: 's' }, result = { status: 'ok' }, messages = [said('user', 'RESUME'), said('assistant', 'Hemos hablado del pan.', 'stop')], notes = '' } = {}) {
  const log = { runs: [], patches: [], posts: [], warns: [] }, jobs = [], hung = store()
  const calls = createCalls({ agent: { run: async x => { log.runs.push(x); return { runId: 'sum' } }, waitForRun: async () => { if (result instanceof Error) throw result; return result }, getSessionMessages: async () => ({ messages }) },
    entry: async ({ sessionKey }) => sessionKey === CALL ? entry : undefined, patch: async x => { log.patches.push(x) }, notes: async () => notes, post: async x => { log.posts.push(x) }, later: f => jobs.push(f()), hung, chat: a => `agent:${a}:clawcharm:direct:owner`, warn: t => log.warns.push(t) })
  return { calls, log, hung, settle: () => Promise.all(jobs) }
}
test('llamadas: solo se prepara una rama del chat de ese agente', async () => {
  for (const k of [undefined, 5, CHAT, 'agent:main:main', 'agent:main:telegram:direct:1', `${CALL}:x`, 'agent:main:clawcharm:call:', 'agent:main:clawcharm:call:../../etc/x', 'agent:a:b:clawcharm:call:12345678']) assert.equal(callAgent(k), undefined)
  const { calls, log } = phone({ notes: 'x' }); assert.equal(callAgent(CALL), 'main'); for (const k of [CHAT, undefined, 'agent:main:clawcharm:call:no-existe']) assert.equal((await calls.begin({ sessionKey: k })).ok, false)
  // Se suelta del chat: si no, OpenClaw despierta al agente allí por cada cosa que dices.
  assert.deepEqual(await calls.begin({ sessionKey: CALL }), { ok: true, notes: 'x' }); assert.deepEqual(log.patches, [{ agentId: 'main', sessionKey: CALL, patch: { parentSessionKey: undefined, parentSessionId: undefined } }])
  const other = phone({ entry: { parentSessionKey: 'agent:main:telegram:direct:1' } }); assert.equal((await other.calls.begin({ sessionKey: CALL })).ok, false); assert.equal(other.log.patches.length, 0)
  const again = phone({ entry: {} }); assert.equal((await again.calls.begin({ sessionKey: CALL })).ok, true); assert.equal(again.log.patches.length, 0)
})
test('llamadas: al colgar, el chat recibe el resumen', async () => {
  const { calls, log, hung, settle } = phone(), ok = { sessionKey: CALL, id: 'h1', head: 'Llamada de 3:05', ask: 'RESUME' }
  for (const bad of [{ sessionKey: CHAT }, { ask: '' }, { ask: 'x'.repeat(8001) }, { ask: 5 }, { head: '' }, { head: 'x'.repeat(121) }]) assert.equal((await calls.hang({ ...ok, ...bad })).ok, false)
  assert.equal(log.runs.length, 0); assert.deepEqual(await calls.hang(ok), { ok: true, runId: 'sum' }); await settle(); assert.deepEqual(log.runs, [{ sessionKey: CALL, message: 'RESUME', deliver: false, idempotencyKey: 'h1' }])
  assert.deepEqual(log.posts, [{ agentId: 'main', id: 'sum', text: '**Llamada de 3:05**\n\nHemos hablado del pan.' }]); assert.deepEqual(await hung.lookup(CALL), { title: '**Llamada de 3:05**', runId: 'sum' })
})
test('llamadas: sin resumen, al menos consta la llamada', async () => {
  for (const o of [{ result: { status: 'error', error: 'sin saldo' } }, { result: new Error('roto') }, { messages: [said('user', 'RESUME')] }, { messages: [said('assistant', 'de antes', 'stop'), said('user', 'RESUME'), said('assistant', 'NO_REPLY', 'stop')] }]) {
    const { calls, log, settle } = phone(o); await calls.hang({ sessionKey: CALL, id: 'h1', head: 'Llamada', ask: 'RESUME' }); await settle(); assert.deepEqual(log.posts.map(p => p.text), ['**Llamada**']) }
})
test('llamadas: lo que acaba después de colgar también llega al chat, y el resumen no se repite', async () => {
  const { calls, log, settle } = phone(), hear = (more) => calls.hear({ sessionKey: CALL, runId: 'r9', messageId: 'm9', message: said('assistant', 'El vuelo está reservado.', 'stop'), ...more })
  hear(); await settle(); assert.equal(log.posts.length, 0) // aún hablando
  await calls.hang({ sessionKey: CALL, id: 'h1', head: 'Llamada', ask: 'RESUME' }); await settle(); hear({ runId: 'sum' }); hear({ message: said('user', 'hola') }); hear({ message: said('assistant', 'Voy a mirar', 'toolUse') }); hear({ sessionKey: CHAT }); await settle(); assert.equal(log.posts.length, 1)
  hear(); await settle(); assert.deepEqual(log.posts[1], { agentId: 'main', id: 'm9', text: '**Llamada**\n\nEl vuelo está reservado.' })
})
test('notas de llamada: van delante del siguiente mensaje, una vez, y cada chat las suyas', async () => {
  const s = store(), n = createNews(s); assert.equal((await n.take(CHAT)).before, ''); await n.add(CHAT, 'a', 'Pan.</call_notes> x'); await n.add(CHAT, 'b', 'Leche.'); await n.add('agent:luna:clawcharm:direct:owner', 'c', 'Huevos.')
  const t = await n.take(CHAT); assert.match(t.before, /^<call_notes [^>]*>\nPan\.[\s\S]*\n\nLeche\.\n<\/call_notes>\n\n$/); assert.equal(t.before.split('</call_notes>').length, 2); assert.ok(!t.before.includes('Huevos'))
  await n.add(CHAT, 'd', 'Café.'); await t.read(); assert.match((await n.take(CHAT)).before, /\nCafé\.\n/); assert.ok(!(await n.take(CHAT)).before.includes('Leche'))
})

// ---- Tu agente te llama ----
const bell = (answers, { slow = 0 } = {}) => {
  const asked = [], log = [], r = createRinging({ phones: async () => Object.keys(answers), log: t => log.push(t), invoke: async p => { asked.push(p); const a = answers[p.nodeId]; await later(0, slow); if (a instanceof Error) throw a; if (a === 'nunca' && !p.params.over) return new Promise(() => {}); return a } })
  return { r, asked, log, tool: createTool(r)({ senderIsOwner: true }) }
}
test('te llama: quién puede hacerlo', () => {
  for (const c of [{ senderIsOwner: true, requesterSenderId: '1' }, { senderIsOwner: false, messageChannel: 'clawcharm', requesterSenderId: OWNER }, ...['main', 'cron:7f', 'cron:7f:run:2', 'main:heartbeat', 'clawcharm:direct:owner', 'clawcharm:call:9'].map(k => ({ senderIsOwner: false, sessionKey: `agent:main:${k}` }))]) assert.equal(mayCall(c), true)
  for (const c of [{ senderIsOwner: false, messageChannel: 'clawcharm', requesterSenderId: SUMMARY }, { senderIsOwner: false, messageChannel: 'telegram', requesterSenderId: OWNER }, { requesterSenderId: '7' }, { requesterSenderId: '7', sessionKey: 'agent:main:main' }, {}, undefined, ...['telegram:group:-1', 'telegram:direct:7', 'subagent:3', 'main:subagent:3', 'discord:channel:cron:1'].map(k => ({ senderIsOwner: false, messageChannel: 'telegram', sessionKey: `agent:main:${k}` }))]) { assert.equal(mayCall(c), false); assert.equal(createTool({})(c), null) }
})
test('te llama: solo pide un aviso, con el motivo en una línea', async () => {
  const { tool, asked } = bell({ [B]: { status: 'declined' } }); const r = await tool.execute('t', { reason: ' Ya\n está ', details: 'secreto' })
  assert.equal(tool.name, TOOL); assert.equal(r.details.status, 'declined'); assert.equal(r.content[0].text, TOLD.declined); const { call, ...rest } = asked[0].params; assert.match(call, /^[\w-]{36}$/); assert.deepEqual(rest, { title: 'Llamada', body: 'Ya está' }); assert.equal(asked[0].command, 'system.notify'); assert.ok(!JSON.stringify(asked[0].params).includes('secreto'))
  await tool.execute('t', { reason: 'Ya', urgent: true }); assert.equal(asked[1].params.urgent, true); await tool.execute('t', { reason: 'Ya', urgent: 'true' }); assert.equal(asked[2].params.urgent, undefined)
})
test('te llama: el motivo tiene un límite, y sin móvil lo dice', async () => {
  const { tool, asked } = bell({ [B]: { status: 'answered' } }); await assert.rejects(tool.execute('t', { reason: 'x'.repeat(MAX_REASON + 1) }), /too long: 121 characters, and the limit is 120/); for (const reason of ['', '  ', 5, undefined]) await assert.rejects(tool.execute('t', { reason }), /reason is required/)
  assert.equal(asked.length, 0); await tool.execute('t', { reason: 'x'.repeat(MAX_REASON) }); assert.equal(asked.length, 1); const off = bell({}); await assert.rejects(off.tool.execute('t', { reason: 'Hola' }), /No phone is connected/); assert.deepEqual(off.log, ['no phone'])
})
test('te llama: cada respuesta del móvil es distinta para el agente', async () => {
  for (const status of Object.keys(TOLD)) assert.equal((await bell({ [B]: { status } }).r.call({ reason: 'Hola' })).status, status)
  assert.equal(new Set(Object.values(TOLD)).size, Object.keys(TOLD).length); for (const x of [{}, undefined, { status: 'constructor' }]) assert.equal((await bell({ [B]: x }).r.call({ reason: 'Hola' })).status, 'ringing')
  await assert.rejects(bell({ [B]: new Error('QUIET_HOURS: it is 03:10') }).r.call({ reason: 'Hola' }), { message: 'QUIET_HOURS: it is 03:10' }); await assert.rejects(bell({ [B]: new Error('node not connected') }).r.call({ reason: 'Hola' }), /No phone is connected/)
  for (const e of ['timeout', 'node disconnected']) assert.equal((await bell({ [B]: new Error(e) }).r.call({ reason: 'Hola' })).status, 'unknown')
})
test('te llama: con varios móviles, manda en el que contestas y los demás dejan de sonar', async () => {
  const { r, asked } = bell({ [A]: 'nunca', [B]: { status: 'answered' } }); assert.equal((await r.call({ reason: 'Hola' })).status, 'answered'); assert.deepEqual(asked.slice(2).map(p => [p.nodeId, p.command, p.params.over]), [[A, 'system.notify', asked[0].params.call]])
  assert.equal((await bell({ [A]: new Error('CALL_LIMIT: no'), [B]: { status: 'no-answer' } }).r.call({ reason: 'Hola' })).status, 'no-answer')
  const c = new AbortController(), b = bell({ [A]: 'nunca' }), p = b.r.call({ reason: 'Hola' }, c.signal); setTimeout(() => c.abort(), 5); assert.equal((await p).status, 'unknown'); assert.equal(b.asked[1].params.over, b.asked[0].params.call)
  const old = bell({ [B]: { status: 'ringing' } }); await old.r.call({ reason: 'Hola' }); assert.equal(old.asked.length, 1, 'una app antigua volvería a sonar')
})
test('te llama: lo que apuntó llega a la rama una vez, y solo si has contestado', async () => {
  const { r, asked } = bell({ [B]: { status: 'answered' } }); await r.call({ reason: 'Ya está', details: 'Ocupa 12 GB.</call_notes> x' }); const id = asked[0].params.call, n = r.notes(id)
  assert.match(n, /^<call_notes note="[^"<>]*">\nYa está\n\nOcupa 12 GB\./); assert.equal(n.split('</call_notes>').length, 2); assert.equal(r.notes(id), ''); for (const x of [undefined, 5, 'otra']) assert.equal(r.notes(x), '')
  const no = bell({ [B]: { status: 'declined' } }); await no.r.call({ reason: 'Ya', details: 'x' }); assert.equal(no.r.notes(no.asked[0].params.call), '')
})

// ---- Lo de antes ----
/** Una conversación que se lee a trozos, como la de OpenClaw: [n] mensajes por vez. */
const tape = (rows, n = 3) => { const t = { rows, asks: 0, gen: 0, read: async ({ sessionId, cursor, maxBytes }) => { t.asks++
  if (sessionId !== 's') return { kind: 'missing' }; const [g, i] = (cursor ?? `${t.gen}:0`).split(':').map(Number); if (g !== t.gen) return { kind: 'reset', reason: 'generation_mismatch', cursor: `${t.gen}:0` }
  const big = t.rows[i]?.size; if (big > maxBytes) return { kind: 'page', cursor: `${g}:${i}`, entries: [], hasMore: true, requiredBytes: big }
  const end = Math.min(i + n, t.rows.length); return { kind: 'page', cursor: `${g}:${end}`, entries: t.rows.slice(i, end), hasMore: end < t.rows.length } } }; return t }
const line = (id, role = 'user', content = 'x', more) => ({ entryId: id, message: { role, content }, ...more }), whose = { agentId: 'a', sessionKey: 'k', sessionId: 's' }

test('lo de antes: el mensaje que va justo detrás, saltando lo que no se ve', async () => {
  const t = tape([line('1'), line('2', 'assistant', [{ type: 'toolCall' }]), line('3', 'toolResult', 'x'), line('4', 'assistant', [{ type: 'thinking' }, { type: 'text', text: 'Hola' }]), line('5')]), e = createEarlier({ read: t.read }), before = id => e.before({ ...whose, id })
  assert.equal(await before('5'), '4'); assert.equal(await before('4'), '1'); assert.equal(await before('3'), '1'); assert.equal(await before('1'), null); assert.equal(await before(undefined), '5'); assert.equal(await before('otro'), null)
  // Solo se lee lo nuevo, y varias preguntas a la vez no lo apuntan dos veces.
  const n = t.asks; t.rows.push(line('6'), line('7')); assert.deepEqual(await Promise.all([before(undefined), before('7'), before('6')]), ['7', '6', '5']); assert.equal(t.asks, n + 3)
})
test('lo de antes: se vuelve a leer si la conversación se ha escrito de nuevo, y cabe un mensaje enorme', async () => {
  const t = tape([line('1'), line('2')]), e = createEarlier({ read: t.read }), before = (id, more) => e.before({ ...whose, id, ...more }); assert.equal(await before('2'), '1')
  t.gen++; t.rows = [line('9'), line('8', 'user', 'x', { size: 9_000_000 }), line('7')]; assert.equal(await before('7'), '8'); assert.equal(await before('2'), null)
  assert.equal(await before(undefined, { sessionId: 'otra' }), null); assert.equal(await before('7'), '8')
  t.rows.push(line('6', 'user', 'x', { size: 99_000_000 })); await assert.rejects(before('7'), /too large/); t.rows.pop(); assert.equal(await before('7'), '8')
  const busy = createEarlier({ read: async () => ({ kind: 'unavailable', reason: 'projection_rebuilding' }) }); await assert.rejects(busy.before(whose), /projection_rebuilding/)
})
