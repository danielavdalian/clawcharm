// Dos tareas: la de BLE añade imágenes al almacén y deja el mapa nuevo en espera; loop() lo estrena cuando está completo
// (así nunca se ve media mascota), libera lo que sobra y lo escribe en flash. El cerrojo cubre el almacén y los mapas.
// Solo loop() libera imágenes, así que lo que devuelve of() vale hasta el siguiente tick().
#include "pics.h"

#include <Arduino.h>
#include <LittleFS.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>

#include "echo.h"
#include "pic_core.h"
#include "voice.h"

namespace pics {

static SemaphoreHandle_t lk;
struct Lock { Lock() { xSemaphoreTake(lk, portMAX_DELAY); } ~Lock() { xSemaphoreGive(lk); } };

static constexpr int SLOTS = 3 * MOODS;     // la puesta, la que llega y una que se quedó a medias
static Pic pool[SLOTS];                     // px == nullptr: hueco libre
static Map active, pending;
static bool hasPending = false;
static bool fsOk = false, dirty = false;
static uint32_t dirtyAt = 0;

static Rx rx;                               // solo la tarea BLE
static volatile uint8_t pct = 0;
static volatile uint32_t lastChunk = 0;

static Pic* find(uint32_t crc) { if (crc) for (Pic& p : pool) if (p.px && p.crc == crc) return &p; return nullptr; }
static bool put(const Pic& n) { if (find(n.crc)) return false; for (Pic& p : pool) if (!p.px) { p = n; return true; } return false; }
static uint8_t* room(size_t n) { return (uint8_t*)heap_caps_malloc(n, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT); }

static void ack(uint8_t id, ImgStatus s, uint32_t next) {
  uint8_t o[7] = {echo::IMG_ACK, id, s};
  echo::put32(o + 3, next);
  echo::note(o, sizeof(o));
}

void onMap(const uint8_t* d, size_t n) {
  Map m;
  if (!m.parse(d, n)) return;
  uint8_t miss;
  {
    Lock l;
    miss = m.missing([](uint32_t c) { return find(c) != nullptr; });
    pending = m; hasPending = !(m == active);
  }
  uint8_t o[2] = {echo::MASCOTA_FALTA, miss};
  echo::note(o, sizeof(o));
}

void onStart(const uint8_t* d, size_t n) {
  if (n < 8) return;
  const uint8_t id = d[1]; const int w = d[2], h = d[3]; const uint32_t crc = echo::get32(d + 4), size = (uint32_t)w * h * 2;
  bool have, asked;
  { Lock l; have = find(crc) != nullptr; asked = hasPending ? pending.uses(crc) : active.uses(crc); }
  if (have) { ack(id, DONE, size); return; }
  if (!asked || !sizeOk(w, h)) { ack(id, REFUSED, 0); return; }
  if (!rx.same(w, h, crc)) {
    if (rx.buf) { free(rx.buf); rx.buf = nullptr; }
    uint8_t* b = room(size);
    if (!b) { ack(id, REFUSED, 0); return; }
    rx.start(b, w, h, crc);
  }
  rx.resume(id);
  lastChunk = millis();
  ack(id, GO, rx.got);
}

void onChunk(const uint8_t* d, size_t n) {
  if (!rx.buf) { if (n > 1) ack(d[1], UNKNOWN, 0); return; }
  lastChunk = millis();
  switch (rx.feed(d, n)) {
    case Rx::ACK: case Rx::GAP: ack(rx.id, GO, rx.got); break;
    case Rx::CORRUPT: ack(rx.id, BAD_CRC, 0); break;
    case Rx::COMPLETE: {
      Pic p{rx.crc, rx.w, rx.h, rx.buf};
      bool in; { Lock l; in = put(p); }
      if (!in) free(rx.buf);                 // ya estaba, o no cabe: lo segundo lo verá la app al volver a preguntar
      else if (!hasPending) { dirtyAt = millis(); dirty = true; }   // faltaba una de la mascota puesta: se guarda también
      rx.buf = nullptr;                      // ahora es del almacén
      ack(rx.id, DONE, rx.size);
      break;
    }
    default: break;
  }
  pct = rx.buf && rx.size ? (uint8_t)(rx.got * 100 / rx.size) : 100;
}

bool receiving() { return hasPending && millis() - lastChunk < 3000; }
uint8_t progress() { return pct; }

const Pic* of(uint8_t mood) {
  Lock l;
  if (active.empty()) return nullptr;
  Pic* p = mood < MOODS ? find(active.crc[mood]) : nullptr;
  return p ? p : find(active.crc[echo::P_IDLE]);
}

bool drawn(uint8_t mood) {
  Lock l;
  return mood < MOODS && active.crc[mood] != active.crc[echo::P_IDLE] && find(active.crc[mood]);
}

// ---- Flash (LittleFS en la partición «spiffs», 1,5 MB) ----
static void path(char* o, size_t n, uint32_t crc) { snprintf(o, n, "/pet/%08lx", (unsigned long)crc); }

static bool load(uint32_t crc) {
  char f[24]; path(f, sizeof(f), crc);
  if (!LittleFS.exists(f)) return false;
  File x = LittleFS.open(f, "r");
  uint8_t head[FILE_HEADER]; int w, h; uint32_t c;
  if (!x || x.read(head, sizeof(head)) != sizeof(head) || !readHeader(head, w, h, c) || c != crc) return false;
  const size_t size = (size_t)w * h * 2;
  uint8_t* b = room(size);
  if (!b) return false;
  if (x.read(b, size) != size || crc32(b, size) != crc) { free(b); return false; }
  Pic p{crc, (uint8_t)w, (uint8_t)h, b};
  if (!put(p)) free(b);
  return true;
}

static bool store(const Pic& p) {
  char f[24]; path(f, sizeof(f), p.crc);
  const size_t size = (size_t)p.w * p.h * 2;
  if (LittleFS.exists(f)) { File x = LittleFS.open(f, "r"); if (x && x.size() == size + FILE_HEADER) return true; }
  File x = LittleFS.open(f, "w");
  if (!x) return false;
  uint8_t head[FILE_HEADER]; fileHeader(head, p.w, p.h, p.crc);
  return x.write(head, sizeof(head)) == sizeof(head) && x.write(p.px, size) == size;
}

// El mapa se escribe aparte y se cambia de nombre: un apagón a mitad deja la mascota anterior, no una rota.
static bool storeMap(const Map& m) {
  uint8_t o[Map::SIZE]; o[0] = 1;
  for (int i = 0; i < MOODS; i++) echo::put32(o + 1 + 4 * i, m.crc[i]);
  const uint32_t sum = crc32(o, Map::SIZE);
  File x = LittleFS.open("/pet/map.new", "w");
  if (!x) return false;
  uint8_t s[4]; echo::put32(s, sum);
  const bool ok = x.write(o, Map::SIZE) == Map::SIZE && x.write(s, 4) == 4;
  x.close();
  return ok && LittleFS.rename("/pet/map.new", "/pet/map");
}

static bool loadMap(Map& m) {
  if (!LittleFS.exists("/pet/map")) return false;
  File x = LittleFS.open("/pet/map", "r");
  uint8_t o[Map::SIZE + 4];
  if (!x || x.read(o, sizeof(o)) != sizeof(o) || crc32(o, Map::SIZE) != echo::get32(o + Map::SIZE)) return false;
  return m.parse(o, Map::SIZE);
}

// Borra de la flash las imágenes que ya no usa nadie. Se apuntan antes: no se borra mientras se recorre la carpeta.
static void sweep(const Map& m) {
  uint32_t old[16]; int n = 0;
  File dir = LittleFS.open("/pet");
  for (File f = dir.openNextFile(); f && n < 16; f = dir.openNextFile()) {
    const char* name = f.name(); char* end;
    const char* base = strrchr(name, '/'); base = base ? base + 1 : name;
    uint32_t c = strtoul(base, &end, 16);
    if (*end == 0 && end - base == 8 && !m.uses(c)) old[n++] = c;
  }
  dir.close();
  for (int i = 0; i < n; i++) { char f[24]; path(f, sizeof(f), old[i]); LittleFS.remove(f); }
}

// Una cosa por vuelta, para que la pantalla no se quede parada varios segundos. True cuando no queda nada.
static bool saveStep() {
  static uint32_t done[MOODS]; static int n = 0; static Map doing;
  Map m; { Lock l; m = active; }
  if (!(m == doing)) { doing = m; n = 0; }
  for (uint32_t c : m.crc) {
    bool ready = c == 0; for (int i = 0; i < n; i++) ready |= done[i] == c;
    if (ready) continue;
    Pic* p; { Lock l; p = find(c); }
    if (!p || !store(*p)) { Serial.println("pet: no se pudo guardar una imagen"); dirtyAt = millis() + 30000; return false; }
    done[n++] = c; return false;
  }
  if (!storeMap(m)) { Serial.println("pet: no se pudo guardar el mapa"); dirtyAt = millis() + 30000; return false; }
  sweep(m); n = 0; doing = Map();
  Serial.println("pet: mascota guardada");
  return true;
}

void begin() {
  lk = xSemaphoreCreateMutex();
  fsOk = LittleFS.begin(true);              // la primera vez da formato a la partición
  if (!fsOk) { Serial.println("pet: sin LittleFS, la mascota no sobrevivira al reinicio"); return; }
  if (!LittleFS.exists("/pet")) LittleFS.mkdir("/pet");
  Map m;
  if (!loadMap(m)) return;
  int ok = 0; for (uint32_t c : m.crc) if (c && (find(c) || load(c))) ok++;
  active = m;                               // si falta alguna, la app la vuelve a mandar al conectar
  Serial.printf("pet: %d de %d imagenes cargadas\n", ok, MOODS);
}

void tick() {
  {
    Lock l;
    if (hasPending && pending.missing([](uint32_t c) { return find(c) != nullptr; }) == 0) {
      active = pending; hasPending = false; dirty = true; dirtyAt = millis();
    }
    for (Pic& p : pool) if (p.px && !active.uses(p.crc) && !(hasPending && pending.uses(p.crc))) { free(p.px); p.px = nullptr; }
  }
  // Escribir en flash para los dos núcleos un momento: nunca con el micro o el altavoz en marcha.
  if (dirty && fsOk && (int32_t)(millis() - dirtyAt) > 1000 && !voice::status().session) if (saveStep()) dirty = false;
}

}  // namespace pics
