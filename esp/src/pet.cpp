// StickS3: adaptador M5GFX para la pantalla del Pet.
#include "pet.h"

#include <M5Unified.h>
#include <atomic>

#include "bond.h"
#include "echo.h"
#include "ota.h"
#include "pet_screen.h"
#include "pics.h"
#include "voice.h"

namespace pet {

static M5Canvas canvas(&M5.Display);
static bool ready = false, suspended = false, bleOk = true;
static int W = petui::W, H = petui::H;

static std::atomic<uint16_t> petState{echo::P_IDLE}; // mood y flags llegan juntos desde BLE
static std::atomic<bool> wantedSession{false};
static uint32_t lastDraw = 0;
static char tip[24] = "";
static uint32_t tipAt = 0;
static int battery = -1;
static bool charging = false;

void begin() {
  // StickS3 es vertical (135x240); si M5GFX la entrega apaisada, se gira.
  if (M5.Display.width() > M5.Display.height()) M5.Display.setRotation((M5.Display.getRotation() + 1) & 3);
  W = M5.Display.width(); H = M5.Display.height();
  M5.Display.setBrightness(120);
  M5.Display.fillScreen(TFT_BLACK);
  canvas.setPsram(true);
  canvas.setColorDepth(16);
  ready = canvas.createSprite(W, H) != nullptr;
  if (!ready) { canvas.setPsram(false); canvas.setColorDepth(8); ready = canvas.createSprite(W, H) != nullptr; }
  if (ready) canvas.setTextDatum(top_left);
}

void setMood(uint8_t m, uint8_t f) {
  petState.store((m < echo::P_MOODS ? m : uint8_t(echo::P_IDLE)) | (uint16_t(f) << 8), std::memory_order_relaxed);
}
void setLink(bool c, bool s) { wantedSession.store(c && s, std::memory_order_relaxed); }
void setBleReady(bool ok) { bleOk = ok; }
void hint(const char* t) { snprintf(tip, sizeof(tip), "%s", t); tipAt = millis(); }
void suspend(bool on) { suspended = on; }

static uint16_t rgb(uint8_t r, uint8_t g, uint8_t b) { return canvas.color565(r, g, b); }

static void center(const char* s, int y, int size, uint16_t c) { canvas.setTextSize(size); canvas.setTextColor(c, petui::BG); canvas.setCursor((W - canvas.textWidth(s)) / 2, y); canvas.print(s); }

// El código para emparejar, a pantalla completa: es lo único que importa en ese momento.
static bool pairing() {
  const uint32_t code = bond::code();
  if (code == bond::NO_CODE) return false;
  char s[12]; snprintf(s, sizeof(s), "%03u %03u", (unsigned)(code / 1000), (unsigned)(code % 1000));
  canvas.fillSprite(petui::BG);
  center("Vincular", 40, 2, TFT_WHITE);
  center(s, 96, 3, rgb(240, 200, 60));
  center("Escribe este codigo", 146, 1, TFT_WHITE); center("en tu movil", 158, 1, TFT_WHITE);
  return true;
}

// Firmware nuevo. Mientras llega y se comprueba, a pantalla completa; a prueba, solo una franja (ver draw()).
static bool updating(const ota::Screen& o) {
  if (o.view == ota::NADA || o.view == ota::A_PRUEBA) return false;
  canvas.fillSprite(petui::BG);
  center("Actualizando", 40, 1, TFT_WHITE);
  char s[8]; snprintf(s, sizeof(s), "%u%%", (unsigned)o.percent);
  center(o.view == ota::RECIBE ? s : o.view == ota::COMPRUEBA ? "..." : "OK", 84, 4, rgb(240, 200, 60));
  canvas.drawRect(11, 134, W - 22, 12, rgb(90, 90, 110)); canvas.fillRect(13, 136, (W - 26) * o.percent / 100, 8, rgb(90, 220, 120));
  center(o.view == ota::RECIBE ? "recibiendo" : o.view == ota::COMPRUEBA ? "comprobando" : "reiniciando", 158, 1, TFT_WHITE);
  center("no la apagues", 200, 1, rgb(160, 160, 176));
  return true;
}

static void samplePower(uint32_t now) {
  static bool sampled = false;
  static uint32_t lastPower = 0;
  if (sampled && now - lastPower < 1000) return;
  sampled = true;
  lastPower = now;
  battery = petui::percent(M5.Power.getBatteryLevel());
  // StickS3 reports its CHG_STAT via M5Unified; being plugged in is not the same as charging.
  charging = M5.Power.isCharging();
}

static void draw(uint32_t ms) {
  const ota::Screen fresh = ota::screen();
  if (pairing() || updating(fresh)) return;

  samplePower(ms);
  const uint16_t p = petState.load(std::memory_order_relaxed);
  const auto audio = voice::screenAudio();
  petui::Input a;
  a.bleOk = bleOk;
  a.secure = echo::connected();
  a.link = echo::linkPresent();
  a.owned = bond::owned();
  a.pending = echo::callPending();
  a.call = echo::callState();
  a.session = wantedSession.load(std::memory_order_relaxed);
  a.mood = p & 255;
  a.flags = p >> 8;
  a.micOpen = audio.micOpen;
  a.speakerPlaying = audio.speakerPlaying;
  a.audioError = audio.error;
  a.micPeak = audio.micPeak;
  a.speakerPeak = audio.speakerPeak;
  a.volume = voice::currentVolume();
  a.battery = battery;
  a.charging = charging;

  char secondary[24];
  const char* notice = "";
  if (fresh.view == ota::A_PRUEBA) {
    snprintf(secondary, sizeof(secondary), "Confirmar: %us", (unsigned)fresh.left);
    notice = secondary;
  } else if (*tip && ms - tipAt < 2000) {
    notice = tip;
  } else if (pics::receiving()) {
    snprintf(secondary, sizeof(secondary), "Mascota %u%%", (unsigned)pics::progress());
    notice = secondary;
  }
  canvas.startWrite();
  petui::draw(canvas, a, ms, notice, [](uint8_t mood, int cx, int cy) {
    const auto* img = pics::of(mood);
    if (!img) return false;
    canvas.pushImage(cx - img->w/2, cy - img->h/2, img->w, img->h,
                     reinterpret_cast<const lgfx::rgb565_t*>(img->px));
    return true;
  });
  canvas.endWrite();
}

void tick() {
  if (!ready || suspended) return;
  const uint32_t now = millis();
  if (now - lastDraw < 66) return;
  lastDraw = now;
  draw(now);
  canvas.pushSprite(0, 0);
}

}  // namespace pet
