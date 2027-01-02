// Quién es el dueño lo dice un registro propio en NVS («bond/dueno»), no la lista de la pila: así un móvil nuevo no entra por
// el hecho de haberse emparejado, y con un dueño puesto nadie más puede emparejarse hasta mantener pulsado el botón lateral.
#include "bond.h"

#include <Arduino.h>
#include <Preferences.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <host/ble_gap.h>
#include <host/ble_hs.h>
#include <host/ble_store.h>

#include "ota_core.h"

namespace bond {

struct Owner { uint8_t type; uint8_t addr[6]; uint8_t hasKey; uint8_t key[32]; };
static_assert(sizeof(Owner) == 40, "va tal cual a NVS");

static SemaphoreHandle_t lk;
struct Lock { Lock() { xSemaphoreTake(lk, portMAX_DELAY); } ~Lock() { xSemaphoreGive(lk); } };

static constexpr uint16_t NO_CONN = 0xFFFF;
static constexpr uint32_t KNOWN_MS = 15000;    // lo que tiene el dueño para cifrar
static constexpr uint32_t PAIR_MS = 90000;     // y uno nuevo para escribir el código

static Owner owner;                            // con cerrojo
static volatile bool has = false, isSecure = false, dirty = false;
static volatile uint16_t conn = NO_CONN;
static volatile uint32_t since = 0, shown = NO_CODE;
static volatile bool kick = false;             // recado para loop(): desconectar
static volatile bool refusedOne = false;
static BTAddress stranger; static volatile bool dropStranger = false;   // y borrar lo que dejó guardado la pila
static void (*ready)() = nullptr;

static bool isOwner(const BTAddress& a) { Lock l; return has && memcmp(owner.addr, a.data(), 6) == 0 && (owner.type & 1) == ((uint8_t)a.type() & 1); }

// ¿Se emparejó a la antigua (sin Secure Connections)? Lo sabe la ficha que guarda la pila.
static bool legacy(const BTAddress& a) {
  ble_store_key_sec k = {}; ble_store_value_sec v = {};
  k.peer_addr.type = (uint8_t)a.type() & 1; memcpy(k.peer_addr.val, a.data(), 6);
  return ble_store_read_peer_sec(&k, &v) == 0 && !v.sc;
}

static void authenticated(const BLEConnInfo& c, bool ok) {
  shown = NO_CODE;
  if (c.getHandle() != conn) return;
  const BTAddress id = c.getIdAddress();
  const Link l{c.isEncrypted(), c.isAuthenticated(), c.isBonded(), c.getSecurityKeySize(), legacy(id)};
  const bool mine = isOwner(id);
  if (ok && allowed(l, has, mine)) {
    if (!has) { Lock k; memset(&owner, 0, sizeof(owner)); owner.type = (uint8_t)id.type() & 1; memcpy(owner.addr, id.data(), 6); has = true; dirty = true; }
    isSecure = true;
    Serial.println("BLE: enlace seguro");
    if (ready) ready();
    return;
  }
  // Cifrado y con las claves aún en camino: la pila avisa otra vez al guardarlas. Si no llegan, lo corta tick().
  if (ok && !has && l.encrypted && l.authenticated && !l.bonded) return;
  Serial.printf("BLE: rechazado (ok=%d cifrado=%d codigo=%d guardado=%d clave=%d antiguo=%d)\n", ok, l.encrypted, l.authenticated, l.bonded, l.keySize, l.legacy);
  if (!mine && l.bonded) { stranger = id; dropStranger = true; }
  kick = true;
}

bool begin() {
  lk = xSemaphoreCreateMutex();
  Preferences p;
  if (p.begin("bond", true)) { has = p.getBytesLength("dueno") == sizeof(owner) && p.getBytes("dueno", &owner, sizeof(owner)) == sizeof(owner); p.end(); }

  BLESecurity s = BLE.getSecurity();
  if (!s) return false;
  s.setIOCapability(BLEIOCapability::DisplayOnly);      // la placa enseña el código y el móvil lo escribe
  s.setAuthenticationMode(true, true, true);            // guardar, con código, Secure Connections
  s.setRandomPassKey(); s.regenPassKeyOnConnect(true);  // uno distinto cada vez
  ble_hs_cfg.sm_sc_only = 1;                            // sin vuelta al emparejado antiguo
  s.onPassKeyDisplay([](const BLEConnInfo& c, uint32_t code) {
    // Con dueño, el código no se enseña a nadie: se corta. Quien quiera entrar tiene que tener la placa en la mano.
    if (has || c.getHandle() != conn) { kick = true; refusedOne = true; return; }
    since = millis(); shown = code;
  });
  s.onAuthenticationComplete(authenticated);

  // La pila y el registro tienen que decir lo mismo; si no, se empieza de cero (se vuelve a emparejar).
  bool found = false;
  for (const BTAddress& a : s.getBondedDevices()) { if (isOwner(a)) found = true; else s.deleteBond(a); }
  if (has && !found) { Serial.println("BLE: el emparejado guardado no esta completo, se olvida"); has = false; dirty = true; }
  return true;
}

void connected(const BLEConnInfo& c) {
  conn = c.getHandle(); isSecure = false; kick = false; shown = NO_CODE; since = millis();
  // No se le pide que cifre: lo hace solo en cuanto la app escribe y la pila le contesta que así no. Pedírselo a un móvil que ya no
  // tiene su parte le sacaría un «¿vincular?» sin código.
}
void disconnected(uint16_t h) { if (h != conn) return; conn = NO_CONN; isSecure = false; kick = false; shown = NO_CODE; }
void onSecure(void (*f)()) { ready = f; }
bool secure() { return isSecure; }
bool owned() { return has; }
uint32_t code() { return shown; }
bool refused() { const bool r = refusedOne; refusedOne = false; return r; }

size_t prove(const uint8_t* nonce, size_t n, uint8_t* out) {
  Lock l;
  if (!isSecure || !has || !owner.hasKey || n < 16) return 0;
  ota::proof(owner.key, nonce, 16, out); return ota::SHA;
}
bool takeKey(const uint8_t* key, size_t n) {
  Lock l;
  if (!isSecure || !has || n != 32) return false;
  if (owner.hasKey) return memcmp(owner.key, key, 32) == 0;   // la misma otra vez: se perdió la respuesta
  memcpy(owner.key, key, 32); owner.hasKey = 1; dirty = true; return true;
}

static void hangUp() { const uint16_t c = conn; if (c != NO_CONN) ble_gap_terminate(c, BLE_ERR_REM_USER_CONN_TERM); }

void forget() {
  { Lock l; has = false; isSecure = false; memset(&owner, 0, sizeof(owner)); }
  Preferences p; if (p.begin("bond", false)) { p.clear(); p.end(); }
  dirty = false;
  hangUp();
  BLE.getSecurity().deleteAllBonds();
  Serial.println("BLE: movil olvidado");
}

void tick() {
  if (dirty) {
    Owner o; bool h; { Lock l; o = owner; h = has; dirty = false; }
    Preferences p; if (p.begin("bond", false)) { if (h) p.putBytes("dueno", &o, sizeof(o)); else p.clear(); p.end(); }
  }
  if (dropStranger) { dropStranger = false; if (!isOwner(stranger)) BLE.getSecurity().deleteBond(stranger); }
  if (conn == NO_CONN || isSecure) return;
  if (kick || millis() - since > (has ? KNOWN_MS : PAIR_MS)) { kick = false; since = millis(); hangUp(); }
}

}  // namespace bond

// Un móvil que dice ser el dueño y pide emparejarse otra vez (ha perdido su parte, o alguien copia su dirección). La librería de
// Arduino borraría el emparejado bueno y aceptaría; aquí no se le hace caso mientras haya dueño. Enlazado con --wrap (platformio.ini).
extern "C" int __real_ble_gap_repeat_pairing_event(const struct ble_gap_repeat_pairing* rp);
extern "C" int __wrap_ble_gap_repeat_pairing_event(const struct ble_gap_repeat_pairing* rp) {
  if (bond::owned()) { bond::kick = true; bond::refusedOne = true; return BLE_GAP_REPEAT_PAIRING_IGNORE; }
  return __real_ble_gap_repeat_pairing_event(rp);
}
