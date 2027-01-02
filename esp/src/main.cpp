// Clawcharm ESP — M5Stack StickS3 como micro, altavoz y pantalla de la llamada (docs/esp-voz.md).
//   hito 1  grabar y reproducir 4 s (botón A MANTENIDO con la placa SIN conectar, o 'r' por USB-CDC): valida micro y altavoz
//   hito 2  eco BLE para medir caudal y latencia (echo.cpp)
//   hito 3  voz: micro → BLE y BLE → altavoz, semidúplex (voice.cpp), y el Pet en pantalla (pet.cpp)
// Botón A (frontal), pulsación corta: empieza o termina la llamada en el móvil (la app decide; 'a' por USB-CDC hace lo mismo).
// Botón lateral (B): PTT en llamada; fuera de llamada, toque = volumen, 5 s = olvidar móvil.
// emparejado y queda lista para otro (bond.cpp).
#include <M5Unified.h>

#include "bond.h"
#include "echo.h"
#include "ota.h"
#include "pet.h"
#include "pics.h"
#include "voice.h"
#include "ptt.h"

static constexpr uint32_t SAMPLE_RATE = 16000;            // = MicFormat.RATE en la app
static constexpr size_t FRAME = 320;                      // 20 ms, = MicFormat.FRAME
static constexpr uint32_t REC_SECONDS = 4;
static constexpr size_t TOTAL = SAMPLE_RATE * REC_SECONDS; // muestras; 128 KB
static constexpr uint8_t TEST_VOLUME = 96;

static int16_t* pcm = nullptr;

static int peak(const int16_t* d, size_t n) {
  int p = 0;
  for (size_t i = 0; i < n; i++) { int v = d[i] < 0 ? -d[i] : d[i]; if (v > p) p = v; }
  return p;
}

// Prueba del hito 1. Solo con la placa sin conectar: con una sesión de voz, micro y altavoz son de la tarea de audio.
static void selfTest() {
  if (!pcm) return;
  pet::suspend(true);
  M5.Display.fillScreen(TFT_BLACK); M5.Display.setTextSize(2); M5.Display.setTextColor(TFT_RED, TFT_BLACK);
  M5.Display.setCursor(4, 8); M5.Display.print("Grabando...");
  M5.Speaker.end();
  if (M5.Mic.begin()) {
    memset(pcm, 0, TOTAL * sizeof(int16_t));
    for (size_t at = 0; at + FRAME <= TOTAL; at += FRAME) if (!M5.Mic.record(pcm + at, FRAME, SAMPLE_RATE)) break;
    while (M5.Mic.isRecording()) delay(1);
    M5.Mic.end();
    Serial.printf("grabado: %u muestras, pico %d\n", (unsigned)TOTAL, peak(pcm, TOTAL));
    if (M5.Speaker.begin()) {
      M5.Speaker.setVolume(TEST_VOLUME);
      M5.Display.fillScreen(TFT_BLACK); M5.Display.setTextColor(TFT_GREEN, TFT_BLACK); M5.Display.setCursor(4, 8); M5.Display.print("Reproduciendo");
      M5.Speaker.playRaw(pcm, TOTAL, SAMPLE_RATE, false, 1, 0, true);
      while (M5.Speaker.isPlaying()) delay(10);
      M5.Speaker.end();
    }
  } else Serial.println("Mic: begin fallo");
  pet::suspend(false);
}

void setup() {
  ota::boot();   // lo primero: si este firmware está a prueba, la cuenta atrás corre aunque lo de abajo se cuelgue
  auto cfg = M5.config();
  M5.begin(cfg);
  Serial.begin(115200);
  pet::begin();
  Serial.printf("placa: %d, PSRAM libre: %u\n", (int)M5.getBoard(), (unsigned)ESP.getFreePsram());
  pcm = (int16_t*)heap_caps_malloc(TOTAL * sizeof(int16_t), MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
  if (!pcm) Serial.println("sin memoria para la prueba de grabacion (no afecta a la voz)");
  voice::loadVolume();
  voice::begin();
  pics::begin();
  pet::setBleReady(echo::begin());
}

static voice::PttButton buttonB;

void loop() {
  M5.update();
  const auto state = echo::callState();
  const bool inCall = voice::inSession() || echo::callPending() || state == echo::C_CALLING || state == echo::C_ON || state == echo::C_PHONE;
  const auto b = buttonB.update(M5.BtnB.isPressed(), inCall, millis());
  if (b.down) voice::pushToTalk(true);
  if (b.up) voice::pushToTalk(false);
  if (b.volume) { voice::stepVolume(); echo::sendVolume(); }
  if (b.forget) { bond::forget(); pet::hint("movil olvidado"); }
  if (b.countdown) { char t[24]; snprintf(t, sizeof(t), "olvidar movil en %u", (unsigned)b.countdown); pet::hint(t); }
  bool test = M5.BtnA.wasHold(), call = M5.BtnA.wasClicked();
  while (Serial.available()) { int c = Serial.read(); if (c == 'r') test = true; else if (c == 'a') call = true; }
  if (test && !echo::connected() && !voice::inSession() && !ota::busy()) selfTest();
  else if (call && ota::busy()) pet::hint("actualizando");
  else if (call) { if (echo::connected()) echo::pressCall(); else pet::hint(bond::owned() ? "sin movil cerca" : "vinculala en la app"); }
  echo::tickCall();
  bond::tick();
  if (bond::refused()) pet::hint("ocupada: manten B 5s");
  ota::tick();
  voice::saveVolume();
  if (!ota::busy()) pics::tick();
  pet::tick();
  delay(5);
}
