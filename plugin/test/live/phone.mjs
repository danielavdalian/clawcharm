// Un «móvil» de mentira: crea sus llaves y firma la conexión igual que Gw.kt e Ident.kt.
import crypto from 'node:crypto'
const b64 = b => Buffer.from(b).toString('base64url')
export const PORT = Number(process.env.CLAWCHARM_TEST_PORT ?? 18999), TOKEN = 'prueba-local-emulador'
export const ADMIN = ['operator.admin', 'operator.read', 'operator.write'], LIMITED = ['operator.read', 'operator.write']
export const wait = ms => new Promise(r => setTimeout(r, ms))
export class Ident {
  constructor(pem) { this.priv = pem ? crypto.createPrivateKey(pem) : crypto.generateKeyPairSync('ed25519').privateKey; const raw = crypto.createPublicKey(this.priv).export({ type: 'spki', format: 'der' }).subarray(-32); this.pub = b64(raw); this.id = crypto.createHash('sha256').update(raw).digest('hex') }
  sign(s) { return b64(crypto.sign(null, Buffer.from(s), this.priv)) }
}
export class Client {
  constructor(o) { Object.assign(this, { role: 'operator', scopes: [], caps: ['model-run-output', 'tool-events', 'no-question-input'], commands: [], events: [], ...o }); this.n = 0; this.waits = new Map() }
  /** Recién arrancado, OpenClaw pide que se vuelva a probar enseguida. */
  async open(left = 40) { try { return await this.dial() } catch (e) { if (!e.e?.retryable || !left) throw e; this.close(); await wait(e.e.retryAfterMs ?? 500); return this.open(left - 1) } }
  dial() { return new Promise((ok, no) => {
    const ws = this.ws = new WebSocket(`ws://127.0.0.1:${PORT}`); this.closed = false
    ws.onclose = e => { this.closed = true; this.why = `${e.code} ${e.reason}`; for (const w of this.waits.values()) w({ ok: false, error: { code: 'CLOSED', message: this.why } }); this.waits.clear(); no(new Error(this.why)) }
    ws.onmessage = async m => {
      const j = JSON.parse(m.data)
      if (j.type === 'res') { this.waits.get(j.id)?.(j); this.waits.delete(j.id); return }
      if (j.event !== 'connect.challenge') { this.events.push({ at: Date.now(), event: j.event, p: j.payload }); this.onEvent?.(j.event, j.payload); return }
      const { nonce, ts } = j.payload, me = this.ident, token = this.token ?? this.shared, mode = this.role === 'node' ? 'node' : this.mode ?? 'ui'
      const p = { minProtocol: 4, maxProtocol: 4, client: { id: 'gateway-client', displayName: 'Prueba', version: '1.0', platform: 'android', deviceFamily: 'Android', mode }, role: this.role, caps: this.caps, scopes: this.scopes }
      if (this.commands.length) p.commands = this.commands
      if (token) p.auth = { token }
      if (me) p.device = { id: me.id, publicKey: me.pub, signedAt: ts, nonce, signature: me.sign(['v3', me.id, 'gateway-client', mode, this.role, this.scopes.join(','), ts, token ?? '', nonce, 'android', 'android'].join('|')) }
      const r = await this.call('connect', p); if (r.ok) { this.token = r.payload.auth?.deviceToken ?? this.token; this.hello = r.payload; ok(r.payload) } else no(Object.assign(new Error(r.error?.message), { e: r.error }))
    } }) }
  call(method, params = {}, ms = 30000) { return new Promise(r => { if (this.closed) return r({ ok: false, error: { code: 'CLOSED', message: this.why } }); const id = String(++this.n); const t = setTimeout(() => { this.waits.delete(id); r({ ok: false, error: { code: 'TIMEOUT', message: method } }) }, ms); this.waits.set(id, v => { clearTimeout(t); r(v) }); this.ws.send(JSON.stringify({ type: 'req', id, method, params })) }) }
  /** Espera un evento que cumpla [f], contando desde [from]. */
  async until(f, from = 0, ms = 15000) { const end = Date.now() + ms; while (Date.now() < end) { const e = this.events.slice(from).find(e => f(e.event, e.p)); if (e) return e; await wait(40) } return null }
  close() { this.ws?.close() }
}
/** La conexión del propio equipo, con la clave general: es quien aprueba. */
export async function boss() { const b = new Client({ shared: TOKEN, mode: 'backend', scopes: [...ADMIN, 'operator.pairing'] }); await b.open(); return b }
/** Empareja un dispositivo nuevo: lo pide y el dueño lo aprueba. */
export async function pair(boss, o) {
  const c = new Client({ ...o, shared: TOKEN })
  try { await c.open() } catch (e) { const id = e.e?.details?.requestId; if (!id) throw e; const a = await boss.call('device.pair.approve', { requestId: id }); if (!a.ok) throw new Error('no aprobado: ' + a.error.message); await wait(200); await c.open() }
  if (!c.token) throw new Error('sin llave propia'); c.close(); await wait(150); c.shared = undefined; await c.open(); return c
}
/** Un móvil entero: la conexión de propietario, la limitada y la de avisos, estas dos con la misma llave. */
export async function phone(boss, { node = false } = {}) {
  const a = new Ident(), b = new Ident(), p = { owner: await pair(boss, { ident: a, scopes: ADMIN }), limited: await pair(boss, { ident: b, scopes: LIMITED }) }
  if (node) p.node = await pair(boss, { ident: b, role: 'node', caps: ['device'], commands: ['system.notify'] })
  return p
}
/** Lo apunta y espera, preguntando, a que esté activo. */
export async function enrol(p, summary = 'Hazme un resumen', ms = 60000) {
  const t = Date.now(), r = await p.owner.call('clawcharm.enrol', { companion: p.limited.ident.id, summary }); if (!r.ok) throw new Error(r.error.message)
  let pause = 1000   // Cada vez más despacio, como la app: OpenClaw espera a un momento sin peticiones para aplicarlo.
  while (Date.now() - t < ms) { const [a, b] = await Promise.all([p.owner, p.limited].map(c => c.call('clawcharm.who'))); if (a.payload?.role === 'owner' && a.payload.owner && b.payload?.role === 'summary') return Date.now() - t; await wait(pause); pause = Math.min(pause * 1.5, 3000) }
  throw new Error('el alta no se ha aplicado')
}
/** Espera hasta que OpenClaw atiende de verdad: puerto, complemento y agentes preparados. */
export async function ready(ms = 60000, agents = ['main', 'luna']) {
  const end = Date.now() + ms
  while (Date.now() < end) { let b; try { b = await Promise.race([boss(), wait(3000).then(() => { throw 0 })]); const r = await Promise.all([b.call('clawcharm.who'), ...agents.map(a => b.call('chat.history', { sessionKey: `agent:${a}:main`, limit: 1 }))]); if (r[0].error?.code === 'FORBIDDEN' && r.slice(1).every(x => x.ok)) return b } catch {} b?.close(); await wait(500) }
  throw new Error('OpenClaw no está listo')
}
