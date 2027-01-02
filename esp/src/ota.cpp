// Por qué no puede quedarse sin firmware: la ranura en marcha no se toca nunca; el cambio (esp_ota_set_boot_partition) es lo último
// y solo con la imagen entera, releída de la flash y con el SHA-256 anunciado; y el firmware nuevo arranca «a prueba»
// (ESP_OTA_IMG_PENDING_VERIFY): si se cuelga, se reinicia o nadie lo confirma, el cargador vuelve a la ranura anterior.
#include "ota.h"

#include <Arduino.h>
#include <M5Unified.h>
#include <esp_app_desc.h>
#include <esp_ota_ops.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>

#include "echo.h"
#include "ota_core.h"
#include "voice.h"

// El arranque de Arduino da por bueno el firmware nuevo nada más empezar. Aquí lo decide la app.
extern "C" bool verifyRollbackLater() { return true; }

namespace ota {

static Rx rx;                                       // solo la tarea BLE
static esp_ota_handle_t handle = 0;
static const esp_partition_t* slot = nullptr;       // la ranura libre
static volatile bool trial = false, receiving = false, checking = false;
static volatile uint8_t pct = 0;
static volatile uint32_t lastChunk = 0, restartAt = 0, trialEnds = 0;
static volatile int battery = -1;
static volatile bool usb = false;

static uint16_t left() { const int32_t ms = (int32_t)(trialEnds - millis()); return trial && ms > 0 ? (uint16_t)((ms + 999) / 1000) : 0; }

static void back() {
  Serial.println("ota: vuelvo al firmware anterior"); Serial.flush();
  esp_ota_mark_app_invalid_rollback_and_reboot();
  esp_restart();                                    // si no pudo apuntarlo: el cargador lo descarta igual, porque seguía a prueba
}

// Tarea propia y con prioridad alta: cuenta aunque se cuelguen la pantalla, el audio o el Bluetooth.
static void judge(void*) {
  while (trial) { if ((int32_t)(millis() - trialEnds) >= 0) back(); vTaskDelay(pdMS_TO_TICKS(250)); }
  vTaskDelete(nullptr);
}

void boot() {
  esp_ota_img_states_t s;
  if (esp_ota_get_state_partition(esp_ota_get_running_partition(), &s) != ESP_OK || s != ESP_OTA_IMG_PENDING_VERIFY) return;
  trialEnds = millis() + CONFIRM_S * 1000; trial = true;
  if (xTaskCreate(judge, "ota-juez", 4096, nullptr, 15, nullptr) != pdPASS) back();   // sin juez no hay prueba que valga
}

static Now now() {
  Now n; n.trial = trial; n.call = voice::status().session; n.usb = usb; n.battery = battery; n.slot = slot ? slot->size : 0; return n;
}
static void say(Status s) { uint8_t o[6]; echo::otaNote(o, packAck(o, s, rx.got)); }
static void info() {
  const esp_app_desc_t* a = esp_app_get_description();
  uint8_t o[INFO_MAX]; echo::otaNote(o, packInfo(o, now(), left(), a->app_elf_sha256, a->version));
}
static void drop() { if (handle) { esp_ota_abort(handle); handle = 0; } rx.stop(); receiving = false; checking = false; pct = 0; }

// Lo que cuenta es lo que ha quedado en la flash, no lo que llegó.
static bool matches() {
  static uint8_t b[4096]; Sha256 h;
  for (uint32_t at = 0; at < rx.size; at += sizeof(b)) {
    const size_t k = rx.size - at < sizeof(b) ? rx.size - at : sizeof(b);
    if (esp_partition_read(slot, at, b, k) != ESP_OK) return false;
    h.add(b, k);
    if ((at & 0xFFFF) == 0) vTaskDelay(1);          // que respire el resto
  }
  uint8_t got[SHA]; h.end(got);
  return memcmp(got, rx.sha, SHA) == 0;
}

static void start(const uint8_t* d, size_t n) {
  if (n != 1 + 4 + SHA) return;
  const uint32_t size = echo::get32(d + 1); const uint8_t* sha = d + 5;
  if (!slot) slot = esp_ota_get_next_update_partition(nullptr);
  const bool going = rx.same(size, sha);
  const Status g = slot ? gate(now(), size, going) : FLASH_ERROR;
  if (g != GO) { say(g); return; }
  if (!going) {
    drop();
    // Borra según avanza: borrar la ranura entera de golpe dejaría el enlace parado varios segundos.
    if (esp_ota_begin(slot, OTA_WITH_SEQUENTIAL_WRITES, &handle) != ESP_OK) { handle = 0; say(FLASH_ERROR); return; }
    rx.start(size, sha);
  }
  rx.resume(); lastChunk = millis(); receiving = true; pct = rx.percent();
  say(rx.checked ? CHECKED : GO);
}

static void chunk(const uint8_t* d, size_t n) {
  if (!rx.on) { say(UNKNOWN); return; }
  lastChunk = millis(); receiving = true;
  const Rx::Result r = rx.feed(d, n, [](const uint8_t* b, size_t k) { return esp_ota_write(handle, b, k) == ESP_OK; });
  pct = rx.percent();
  switch (r) {
    case Rx::SAY: case Rx::GAP: say(GO); break;
    case Rx::WRONG: drop(); say(NOT_OURS); break;
    case Rx::FAILED: drop(); say(FLASH_ERROR); break;
    case Rx::FULL: {
      checking = true;
      const esp_err_t e = esp_ota_end(handle); handle = 0;        // cierra y repasa el formato de la imagen
      const bool ok = e == ESP_OK && matches();
      checking = false; lastChunk = millis();
      if (ok) { rx.checked = true; say(CHECKED); } else { Serial.printf("ota: imagen mala (%s)\n", esp_err_to_name(e)); drop(); say(BAD_SHA); }
      break;
    }
    default: break;
  }
}

static void apply() {
  if (!rx.on || !rx.checked) { say(UNKNOWN); return; }
  const Status g = gate(now(), rx.size, true);
  if (g != GO) { say(g); return; }
  if (esp_ota_set_boot_partition(slot) != ESP_OK) { drop(); say(FLASH_ERROR); return; }
  say(RESTARTING);
  restartAt = millis() + 800;                       // que salga la respuesta
}

void onWrite(const uint8_t* d, size_t n) {
  if (n == 0 || restartAt) return;
  switch (d[0]) {
    case INI: start(d, n); break;
    case DATOS: chunk(d, n); break;
    case APLICAR: apply(); break;
    case CANCELAR: drop(); break;
    case INFO: info(); break;
    case CONFIRMAR:
      if (trial && n >= 1 + ID && memcmp(d + 1, esp_app_get_description()->app_elf_sha256, ID) == 0 && esp_ota_mark_app_valid_cancel_rollback() == ESP_OK) { trial = false; Serial.println("ota: firmware confirmado"); }
      info(); break;
    case VOLVER: if (trial) trialEnds = millis(); break;   // lo hace el juez
  }
}

void tick() {
  if (restartAt && (int32_t)(millis() - restartAt) >= 0) { Serial.println("ota: reinicio"); Serial.flush(); esp_restart(); }
  // Solo sin llamada: el chip de la batería comparte bus con el micro y el altavoz.
  static uint32_t last = 0; static bool first = true;
  if (!voice::status().session && (first || millis() - last > 5000)) {
    first = false; last = millis();
    const int b = M5.Power.getBatteryLevel(); battery = b < 0 || b > 100 ? -1 : b;
    usb = M5.Power.getVBUSVoltage() > 4000;
    if (!slot) slot = esp_ota_get_next_update_partition(nullptr);
  }
  // A medias y sin noticias: se deja de enseñar, pero lo recibido se guarda por si vuelve.
  if (receiving && !checking && !restartAt && millis() - lastChunk > 15000) receiving = false;
}

bool busy() { return receiving || restartAt; }
Screen screen() {
  Screen s; s.percent = pct; s.left = left();
  s.view = restartAt ? REINICIA : checking ? COMPRUEBA : receiving ? RECIBE : trial ? A_PRUEBA : NADA;
  return s;
}

}  // namespace ota
