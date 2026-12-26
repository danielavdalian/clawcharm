// Las reglas del canal, sin OpenClaw: quién entra, qué se guarda y que nada llegue dos veces.
import assert from 'node:assert/strict'; import test from 'node:test'
import { OWNER, OWNER_ENTRY, SUMMARY, addPhone, deviceOf, dropPhone, mainAgentOf, needsPhone, no, phones, roleOf } from '../src/access.js'
import { besideText, brief, cardOf, saidBy, shown, unsaid } from '../src/cards.js'
import { createOnce } from '../src/once.js'
import { createFiles } from '../src/files.js'
import { createPress } from '../src/press.js'
import { createSources, isCopy } from '../src/sources.js'

const A = 'a'.repeat(64), B = 'b'.repeat(64), C = 'c'.repeat(64), cfg = (s, more) => ({ channels: { clawcharm: s }, ...more })
const store = (m = new Map()) => ({ m, registerIfAbsent: async (k, v) => m.has(k) ? false : (m.set(k, structuredClone(v)), true), register: async (k, v) => { m.set(k, structuredClone(v)) }, lookup: async k => m.get(k), delete: async k => m.delete(k) })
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
