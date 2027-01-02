// Hito 2 — GATT de eco. La app escribe en RX; la placa lo devuelve por notificación en TX.
// Lo escrito entra en una cola desde el callback de la pila BLE (que no debe bloquearse)
// y una tarea propia lo contesta. Todo el estado lo toca solo esa tarea.
#include "echo.h"
#include "bond.h"
#include "ota.h"
#include "pet.h"
#include "pics.h"
#include "voice.h"

#include <Arduino.h>
#include <BLE.h>
#include <esp_random.h>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include <freertos/queue.h>
#include <freertos/task.h>

namespace echo {

// UUIDs propios (aleatorios, v4). Mismos valores en la app: EchoUuids.kt.
static const BLEUUID SVC_UUID("6f1c0001-3b5a-4c8e-9d27-c1a4e5b0a001");
static const BLEUUID RX_UUID("6f1c0002-3b5a-4c8e-9d27-c1a4e5b0a001");   // app → placa: Write / WriteNR
static const BLEUUID TX_UUID("6f1c0003-3b5a-4c8e-9d27-c1a4e5b0a001");   // placa → app: Notify
static const BLEUUID CTL_UUID("6f1c0004-3b5a-4c8e-9d27-c1a4e5b0a001");  // control: Write + Notify
static const BLEUUID OTA_UUID("6f1c0005-3b5a-4c8e-9d27-c1a4e5b0a001");  // firmware nuevo: Write / WriteNR + Notify (ota_core.h)
// Android guarda esta tabla del móvil emparejado: al cambiar de firmware no se quitan, añaden ni reordenan características.

static constexpr uint16_t WANT_MTU = 247;          // carga útil por notificación = MTU - 3 = 244
static constexpr size_t MAXF = 244;
static constexpr uint16_t NO_CONN = 0xFFFF;

enum Channel : uint8_t { DATA, CONTROL, FIRMWARE };
struct Item {
  Channel to;
  uint16_t len;
  uint32_t tRx;          // µs al llegar al callback
  uint8_t d[MAXF];
};

static QueueHandle_t q;
static BLECharacteristic rx, tx, ctl, fw;
static BLEServer server;

static volatile uint16_t conn = NO_CONN;
static volatile uint16_t mtuNow = 23, intervalNow = 0;
static volatile bool isStreaming = false;
static volatile uint8_t modeNow = 0;   // 0 eco puro, 1 medida, 2 voz
static volatile uint32_t audioTx = 0, audioFail = 0;   // de la tarea de audio (no toca `st`)

// Solo la tarea escribe estos; la pantalla los lee (lecturas de 32 bits, sin riesgo real).
static Stats st;
static GapCounter gaps;
static uint32_t flowSeq = 0;
static uint8_t flowLen = 160;
static uint32_t flowEveryMs = 20;
static int64_t flowNext = 0;

// Botón A: lo pulsa loop() y lo confirma la tarea de eco. `ackN` y `dropBtn` son los recados de una a otra.
static ButtonTx button;
static volatile uint8_t callNow = C_NONE, ackN = 0;
static volatile bool dropBtn = false, btnPending = false;

// Con quién se habla: nadie, mientras el enlace no sea del dueño y esté cifrado. Suscribirse a las notificaciones no exige nada
// en esta pila, así que es aquí donde se evita que el micro o el botón le lleguen a otro.
static inline uint16_t peer() { return bond::secure() ? conn : NO_CONN; }

static inline uint32_t nowUs() { return (uint32_t)esp_timer_get_time(); }

static bool sendTx(const uint8_t* d, size_t n) {
  uint16_t c = peer();
  if (c == NO_CONN) return false;
  BTStatus s = tx.notify(c, d, n);
  if (s) { st.txFrames++; return true; }
  st.txFail++;   // cola de la pila llena o sin suscripción: es justo lo que se quiere medir
  return false;
}

static void resetStats() { uint16_t m = st.mtu, i = st.interval; st = Stats(); st.mtu = m; st.interval = i; gaps.reset(); flowSeq = 0; }

static void sendStats() {
  uint8_t o[STATS_SIZE];
  st.seqLost = gaps.lost; st.mtu = mtuNow; st.interval = intervalNow;
  packStats(o, st);
  uint16_t c = peer();
  if (c != NO_CONN) ctl.notify(c, o, sizeof(o));
}

bool note(const uint8_t* d, size_t n) {
  uint16_t c = peer();
  return c != NO_CONN && (bool)ctl.notify(c, d, n);
}
void otaNote(const uint8_t* d, size_t n) { uint16_t c = peer(); if (c != NO_CONN) fw.notify(c, d, n); }
void sendVolume() { uint8_t o[2] = {VOLUMEN_ES, voice::currentVolume()}; note(o, sizeof(o)); }

bool pressCall() {
  if (!connected() || !button.press(callNow, millis())) return false;
  btnPending = true; return true;
}
void tickCall() {
  if (dropBtn) { dropBtn = false; button.cancel(); }
  if (ackN) { button.ack(ackN); ackN = 0; }
  if (button.due(millis())) { uint8_t o[3] = {BOTON, button.n(), button.want()}; note(o, sizeof(o)); }
  btnPending = button.pending();
  if (button.failed()) { button.cancel(); pet::hint("el movil no contesta"); }
}
uint8_t callState() { return callNow; }
bool callPending() { return btnPending; }

static void onControl(const Item& it) {
  if (it.len == 0) return;
  switch (it.d[0]) {
    case MODO: if (it.len >= 2) { modeNow = it.d[1] ? 1 : 0; resetStats(); } break;
    case RESET: resetStats(); break;
    case FLUJO_ON:
      if (it.len >= 4) {
        flowLen = it.d[1] < 1 ? 1 : (it.d[1] > MAXF - HEADER ? MAXF - HEADER : it.d[1]);
        flowEveryMs = it.d[2] | (it.d[3] << 8); if (flowEveryMs < 5) flowEveryMs = 5;
        flowSeq = 0; flowNext = esp_timer_get_time(); isStreaming = true;
      }
      break;
    case FLUJO_OFF: isStreaming = false; break;
    case STATS: sendStats(); break;
    case NUEVA: isStreaming = false; modeNow = 0; callNow = C_NONE; dropBtn = true; resetStats(); voice::session(false); pet::setMood(P_IDLE, 0); pet::setLink(true, false); break;
    case SESION: // Un APK antiguo nunca puede abrir el micro.
      if (it.len < 2 || it.d[1] != 0) break;
      if (modeNow == MODO_VOZ) modeNow = 0;
      voice::session(false); pet::setLink(peer() != NO_CONN, false);
      break;
    case PTT_SESSION:
      if (it.len != 3 || it.d[2] == 0) break;
      if (it.d[1] == 1) {
        if (ota::busy()) break;
        isStreaming = false; modeNow = MODO_VOZ; resetStats(); voice::session(true); pet::setLink(true, true);
        const uint8_t reply[] = {PTT_READY, it.d[2]}; note(reply, sizeof(reply));
      } else if (it.d[1] == 0) {
        if (modeNow == MODO_VOZ) modeNow = 0;
        voice::session(false); pet::setLink(peer() != NO_CONN, false);
      }
      break;
    case PET: if (it.len >= 2) pet::setMood(it.d[1], it.len >= 3 ? it.d[2] : 0); break;
    case FLUSH: voice::flush(); break;
    case PAUSA: voice::pause(it.len >= 2 && it.d[1]); break;
    case VOLUMEN: if (it.len >= 2) voice::setVolume(it.d[1]); sendVolume(); break;
    case LLAMADA: if (it.len >= 3) { callNow = it.d[1] < C_STATES ? it.d[1] : C_NONE; ackN = it.d[2]; } break;
    case PRUEBA: { uint8_t o[33] = {PRUEBA_ES}; note(o, 1 + bond::prove(it.d + 1, it.len - 1, o + 1)); break; }
    case CLAVE: { uint8_t o[2] = {CLAVE_ES, bond::takeKey(it.d + 1, it.len - 1)}; note(o, sizeof(o)); break; }
    case MASCOTA: pics::onMap(it.d, it.len); break;
    case IMG_INI: pics::onStart(it.d, it.len); break;
  }
}

static void onData(const Item& it) {
  if (it.d[0] == IMG) { pics::onChunk(it.d, it.len); return; }   // imagen del Pet: en cualquier modo, sin contar como tráfico de medida
  st.rxFrames++; st.rxBytes += it.len;
  if (modeNow == MODO_VOZ) {                 // voz: solo cuenta el audio para el altavoz; el resto se ignora
    Header v;
    if (parse(it.d, it.len, v) && v.kind == SPK && it.len > HEADER) voice::onSpeaker(it.d + HEADER, it.len - HEADER, v.seq);
    return;
  }
  if (modeNow == 0) { sendTx(it.d, it.len); return; }   // eco puro: los mismos bytes
  Header h;
  if (!parse(it.d, it.len, h) || h.kind != ECO) { sendTx(it.d, it.len); return; }
  gaps.see(h.seq);
  uint8_t out[MAXF];
  memcpy(out, it.d, it.len);
  h.kind = ECO_RESP; h.tEsp = it.tRx;
  write(out, h);
  sendTx(out, it.len);
}

static void sendFlow() {
  uint8_t out[HEADER + MAXF];
  Header h{FLUJO, flowSeq++, 0, nowUs()};
  write(out, h);
  for (size_t i = 0; i < flowLen; i++) out[HEADER + i] = (uint8_t)(i * 7 + h.seq);   // relleno reconocible
  sendTx(out, HEADER + flowLen);
}

static void task(void*) {
  static Item it;
  for (;;) {
    TickType_t wait = portMAX_DELAY;
    if (isStreaming) {
      int64_t left = flowNext - esp_timer_get_time();
      wait = left <= 0 ? 0 : pdMS_TO_TICKS((left + 999) / 1000);
    }
    if (xQueueReceive(q, &it, wait) == pdTRUE) { if (it.to == CONTROL) onControl(it); else if (it.to == FIRMWARE) ota::onWrite(it.d, it.len); else onData(it); }
    if (isStreaming && esp_timer_get_time() >= flowNext) {
      sendFlow();
      flowNext += (int64_t)flowEveryMs * 1000;
      if (flowNext < esp_timer_get_time() - 5 * (int64_t)flowEveryMs * 1000) flowNext = esp_timer_get_time();  // si se atrasa, no acumula ráfagas
    }
  }
}

static void push(BLECharacteristic& chr, Channel to) {
  if (peer() == NO_CONN) return;
  size_t n = 0;
  const uint8_t* d = chr.getValue(&n);
  if (!d || n == 0) return;
  static Item it;   // el callback de la pila es una sola tarea
  it.to = to; it.len = n > MAXF ? MAXF : n; it.tRx = nowUs();
  memcpy(it.d, d, it.len);
  if (xQueueSend(q, &it, 0) != pdTRUE) st.qDrops++;
}

bool begin() {
  button.seed((uint8_t)esp_random());
  q = xQueueCreate(24, sizeof(Item));
  xTaskCreate(task, "echo", 8192, nullptr, 5, nullptr);

  BTStatus s = BLE.begin("Clawcharm-ESP");
  if (!s) { Serial.printf("BLE: ERROR begin fallo (%s)\n", s.toString()); return false; }
  BLE.setMTU(WANT_MTU);
  if (!bond::begin()) { Serial.println("BLE: ERROR sin emparejado seguro. NO se anuncia."); return false; }
  bond::onSecure([] {
    Item it{}; it.to = CONTROL; it.len = 1; it.d[0] = NUEVA; xQueueSend(q, &it, 0);
    // Pedimos 7,5-15 ms, sin latencia esclava: el central tiene la última palabra.
    server.updateConnParams(conn, BLEConnParams{6, 12, 0, 400});
  });

  server = BLE.createServer();
  server.onConnect([](BLEServer, const BLEConnInfo& c) {
    conn = c.getHandle(); mtuNow = c.getMTU(); intervalNow = c.getInterval();
    bond::connected(c);   // hasta que no se identifique no cuenta como conectado
    Serial.printf("BLE: conectado %s mtu=%u\n", c.getAddress().toString().c_str(), (unsigned)c.getMTU());
  });
  server.onDisconnect([](BLEServer, const BLEConnInfo& c, uint8_t reason) {
    bond::disconnected(c.getHandle());
    conn = NO_CONN; isStreaming = false; callNow = C_NONE; dropBtn = true;
    voice::session(false); pet::setLink(false, false);
    Serial.printf("BLE: desconectado (0x%02X)\n", reason);
    BLE.startAdvertising();
  });
  server.onMtuChanged([](BLEServer&, const BLEConnInfo&, uint16_t mtu) { mtuNow = mtu; Serial.printf("BLE: mtu=%u\n", (unsigned)mtu); });
  server.onConnParamsUpdate([](BLEServer&, const BLEConnInfo& c) { intervalNow = c.getInterval(); Serial.printf("BLE: intervalo=%u (x1,25 ms)\n", (unsigned)c.getInterval()); });

  BLEService svc = server.createService(SVC_UUID);
  // Permisos coherentes con las propiedades: solo Notify => sin permiso de lectura
  // (la pila crea sola el CCCD); Write/WriteNR => WriteAuthenticated: cifrado y emparejado con código.
  rx = svc.createCharacteristic(RX_UUID, BLEProperty::Write | BLEProperty::WriteNR, BLEPermission::WriteAuthenticated);
  tx = svc.createCharacteristic(TX_UUID, BLEProperty::Notify, BLEPermission::None);
  ctl = svc.createCharacteristic(CTL_UUID, BLEProperty::Write | BLEProperty::Notify, BLEPermission::WriteAuthenticated);
  fw = svc.createCharacteristic(OTA_UUID, BLEProperty::Write | BLEProperty::WriteNR | BLEProperty::Notify, BLEPermission::WriteAuthenticated);
  // La pila devuelve una característica vacía si la valida mal (y solo lo dice con log_e):
  // sin este control el firmware seguiría y anunciaría un servicio incompleto.
  {
    const bool okRx = (bool)rx, okTx = (bool)tx, okCtl = (bool)ctl, okFw = (bool)fw;
    if (!okRx || !okTx || !okCtl || !okFw) {
      Serial.printf("BLE: ERROR caracteristica(s) rechazada(s) por la pila:%s%s%s%s. NO se anuncia.\n",
                    okRx ? "" : " RX", okTx ? "" : " TX", okCtl ? "" : " CTL", okFw ? "" : " OTA");
      return false;
    }
  }
  rx.onWrite([](BLECharacteristic& c, const BLEConnInfo&) { push(c, DATA); });
  ctl.onWrite([](BLECharacteristic& c, const BLEConnInfo&) { push(c, CONTROL); });
  fw.onWrite([](BLECharacteristic& c, const BLEConnInfo&) { push(c, FIRMWARE); });

  s = server.start();
  if (!s) { Serial.printf("BLE: ERROR server.start fallo (%s)\n", s.toString()); return false; }
  BLEAdvertising adv = BLE.getAdvertising();
  adv.addServiceUUID(SVC_UUID);
  adv.setScanResponse(true);
  s = adv.start();
  if (!s) { Serial.printf("BLE: ERROR adv.start fallo (%s)\n", s.toString()); return false; }
  Serial.printf("BLE: anunciando como %s\n", BLE.getDeviceName().c_str());
  return true;
}

bool sendAudio(const uint8_t* d, size_t n) {
  uint16_t c = peer();
  if (c == NO_CONN) return false;
  BTStatus s = tx.notify(c, d, n);
  if (s) { audioTx = audioTx + 1; return true; }
  audioFail = audioFail + 1;
  return false;
}

bool connected() { return peer() != NO_CONN; }
bool linkPresent() { return conn != NO_CONN; }
bool streaming() { return isStreaming; }
uint8_t mode() { return modeNow; }
Stats stats() { Stats c = st; c.txFrames += audioTx; c.txFail += audioFail; c.seqLost = gaps.lost; c.mtu = mtuNow; c.interval = intervalNow; return c; }

}  // namespace echo
