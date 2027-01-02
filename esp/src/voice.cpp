// Voz semidúplex: la tarea de audio es la única que toca el micro y el altavoz.
// B habilita la captura hasta que se suelta o llega audio para el altavoz. Fuera de PTT no hay tramas MIC.
#include "voice.h"

#include <Arduino.h>
#include <atomic>
#include <M5Unified.h>
#include <Preferences.h>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <freertos/task.h>

#include "echo.h"
#include "ptt.h"
#include "voice_core.h"

namespace voice {

static constexpr uint32_t MIC_RATE = 16000;
static constexpr size_t REC_N = 160;            // 10 ms por petición al micro; dos hacen una trama
static constexpr size_t PLAY_N = 320;           // 40 ms por petición al altavoz (hay 2 ranuras: ≤80 ms en cola)

static uint8_t ringMem[RING_BYTES];
static Ring ring(ringMem, RING_BYTES);
static SemaphoreHandle_t lk;
static Duplex duplex;                           // se toca con el cerrojo (pausa) o desde la tarea de audio

static std::atomic<bool> wantSession{false};
static std::atomic<bool> released{true};
static PttGate ptt;  // bajo el mismo cerrojo que Duplex y el búfer
static uint32_t epoch = 0, pressEpoch = 0;
static uint32_t micEpoch = 0;  // solo tarea de audio
static volatile bool flushReq = false;
static volatile uint8_t volume = DEFAULT_VOLUME;

// Con cerrojo: lo escribe la tarea de eco (BLE), lo lee la tarea de audio.
static uint32_t lastRxMs = 0;
static bool haveSeq = false;
static uint32_t nextSeq = 0;

static Status st;
static std::atomic<uint32_t> audioUI{0};

// Solo la tarea de audio.
static bool micOn = false, spkOn = false;
static uint8_t speakerPeak = 0;
static int16_t rec[4][REC_N];
static int16_t acc[2 * REC_N];
static size_t accN = 0;
static uint32_t submitted = 0;
static int16_t play[3][PLAY_N];
static int playK = 0;
static uint32_t micSeq = 0;
static Decim2 dec;
static float dcPrevX = 0, dcPrevY = 0;

struct Lock { Lock() { xSemaphoreTake(lk, portMAX_DELAY); } ~Lock() { xSemaphoreGive(lk); } };

static void sendMic(const uint8_t* ulaw) {
  {
    Lock l;
    if (released || micEpoch != pressEpoch || !ptt.capture(!wantSession || duplex.mode() == Duplex::SPEAK || ring.size() != 0)) return;
  }
  uint8_t out[echo::HEADER + FRAME_BYTES];
  echo::write(out, echo::Header{echo::MIC, micSeq++, 0, (uint32_t)esp_timer_get_time()});
  memcpy(out + echo::HEADER, ulaw, FRAME_BYTES);
  if (released || !wantSession) return;
  echo::sendAudio(out, sizeof(out));
  st.micFrames++;
}

static void openMic() {
  if (micOn) return;
  if (spkOn) { M5.Speaker.stop(); M5.Speaker.end(); spkOn = false; }
  micOn = M5.Mic.begin();
  submitted = 0; accN = 0; dec = Decim2(); st.micPeak = 0; dcPrevX = dcPrevY = 0;
  if (!micOn) { Serial.println("voz: Mic.begin fallo"); vTaskDelay(pdMS_TO_TICKS(200)); }
}

static void openSpeaker() {
  if (micOn) { M5.Mic.end(); micOn = false; }
  if (spkOn) return;
  spkOn = M5.Speaker.begin();
  if (spkOn) M5.Speaker.setVolume(volume); else Serial.println("voz: Speaker.begin fallo");
}

static void closeAll() {
  if (micOn) { M5.Mic.end(); micOn = false; }
  if (spkOn) { M5.Speaker.stop(); M5.Speaker.end(); spkOn = false; }
}

// Una petición de micro; cuando vuelve, la de hace dos peticiones ya está completa (hay 2 ranuras y record() espera a que haya una libre).
static void micStep() {
  if (!micOn) { vTaskDelay(pdMS_TO_TICKS(20)); return; }
  uint32_t k = submitted;
  if (!M5.Mic.record(rec[k & 3], REC_N, MIC_RATE)) { vTaskDelay(pdMS_TO_TICKS(5)); return; }
  submitted++;
  if (submitted < 3) return;
  const int16_t* done = rec[(k - 2) & 3];
  for (size_t i = 0; i < REC_N; i++) {  // quita la componente continua del micro
    float x = done[i], y = x - dcPrevX + 0.995f * dcPrevY; dcPrevX = x; dcPrevY = y;
    acc[accN + i] = (int16_t)(y > 32767 ? 32767 : y < -32768 ? -32768 : y);
  }
  accN += REC_N;
  if (accN < 2 * REC_N) return;
  accN = 0;
  int16_t half[REC_N]; uint8_t u[FRAME_BYTES]; int peak = 0;
  dec.run(acc, 2 * REC_N, half);
  for (size_t i = 0; i < FRAME_BYTES; i++) { u[i] = ulawEnc(half[i]); int a = half[i] < 0 ? -half[i] : half[i]; if (a > peak) peak = a; }
  st.micPeak = (uint8_t)(peak * 100 / 32768);
  sendMic(u);
}

static uint32_t idleSince = 0;
static bool wasBusy = false;

// Alimenta al altavoz con trozos de 40 ms mientras haya sitio y audio.
static void speakStep(uint32_t now) {
  if (!spkOn) { vTaskDelay(pdMS_TO_TICKS(20)); return; }
  for (int guard = 0; guard < 2 && M5.Speaker.isPlaying(0) < 2; guard++) {
    uint8_t buf[PLAY_N];
    size_t n = 0;
    {
      Lock l;
      size_t rb = ring.size(); uint32_t age = now - lastRxMs;
      bool busy = M5.Speaker.isPlaying(0) > 0;
      if (!duplex.shouldFeed(rb, busy, age)) break;
      if (rb < PLAY_N && age < 40) break;   // el resto de este trozo está a punto de llegar
      n = ring.pop(buf, PLAY_N);
    }
    if (n == 0) break;
    if (!wasBusy && idleSince && now - idleSince < TAIL_MS) st.underruns++;   // el audio llegó tras un hueco corto
    int16_t* p = play[playK]; playK = (playK + 1) % 3;
    int peak = 0;
    for (size_t i = 0; i < n; i++) {
      p[i] = ulawDec(buf[i]);
      const int magnitude = p[i] < 0 ? -p[i] : p[i];
      if (magnitude > peak) peak = magnitude;
    }
    speakerPeak = (uint8_t)(spkOut(peak < 32768 ? peak : 32767, volume) * 100 / 32768);
    M5.Speaker.playRaw(p, n, RATE, false, 1, 0, false);
    wasBusy = true;
  }
  if (wasBusy && M5.Speaker.isPlaying(0) == 0) { wasBusy = false; idleSince = now; }


}

static void publishAudio(bool mic, bool spk, bool failure) {
  const uint32_t flags = (mic ? 1u : 0u) | (spk ? 2u : 0u) | (failure ? 4u : 0u);
  const uint32_t micLevel = mic ? st.micPeak : 0;
  const uint32_t spkLevel = spk ? speakerPeak : 0;
  audioUI.store(flags | (micLevel << 8) | (spkLevel << 16), std::memory_order_relaxed);
}

ScreenAudio screenAudio() {
  const uint32_t p = audioUI.load(std::memory_order_relaxed);
  return {bool(p & 1), bool(p & 2), bool(p & 4), uint8_t(p >> 8), uint8_t(p >> 16)};
}

static void audioTask(void*) {
  uint32_t seen = 0;
  for (;;) {
    uint32_t now = millis();
    bool open;
    uint32_t current;
    { Lock l; current = epoch; open = wantSession; }
    if (seen != current) {
      closeAll(); seen = current;
      publishAudio(false, false, false);
      st.session = open; st.speaking = false; wasBusy = false; idleSince = 0; micSeq = 0;
    }
    if (!open) { vTaskDelay(pdMS_TO_TICKS(5)); continue; }
    if (flushReq) {
      flushReq = false;
      { Lock l; ring.clear(); }
      if (spkOn) M5.Speaker.stop();
      speakerPeak = 0;
      wasBusy = false; idleSince = 0;
    }

    Duplex::Mode m;
    bool capture;
    uint32_t press;
    {
      Lock l;
      bool busy = spkOn && M5.Speaker.isPlaying(0) > 0;
      m = duplex.tick(now, ring.size(), busy, now - lastRxMs);
      capture = ptt.capture(m == Duplex::SPEAK || ring.size() != 0) && !released;
      press = pressEpoch;
      st.bufferMs = (uint16_t)(ring.size() / (RATE / 1000));
      st.paused = duplex.paused();
    }
    if (m == Duplex::SPEAK) {
      if (!spkOn) { openSpeaker(); st.speaking = true; }
      speakStep(now);
      publishAudio(false, spkOn && M5.Speaker.isPlaying(0) > 0, !spkOn);
      vTaskDelay(pdMS_TO_TICKS(4));
    } else if (capture && !released && wantSession) {
      if (micEpoch != press) closeAll();
      micEpoch = press; openMic();
      st.speaking = false; wasBusy = false;
      if (!released) micStep();
      publishAudio(micOn && !released, false, !micOn && !released);
    } else {
      closeAll();
      st.speaking = false; wasBusy = false;
      publishAudio(false, false, false);
      vTaskDelay(pdMS_TO_TICKS(5));
    }
  }
}

void begin() {
  lk = xSemaphoreCreateMutex();
  auto spk = M5.Speaker.config();   // después de M5.begin() y antes de Speaker.begin(), que es cuando se aplica
  spk.magnification = SPK_MAGNIFICATION;
  M5.Speaker.config(spk);
  xTaskCreatePinnedToCore(audioTask, "voz", 6144, nullptr, 6, nullptr, 1);
}

bool inSession() { return wantSession; }

void pushToTalk(bool down) {
  if (!down) released = true;
  Lock l;
  ++pressEpoch;
  ptt.press(down, !wantSession || duplex.mode() == Duplex::SPEAK || ring.size() != 0);
  released = !down;
}

void session(bool on) {
  Lock l;
  if (wantSession == on) return;
  wantSession = on; released = true; ++epoch; ++pressEpoch;
  ptt.press(false, false);
  ring.clear(); duplex.reset(); duplex.setPaused(false); haveSeq = false; lastRxMs = millis();
}

void onSpeaker(const uint8_t* ulaw, size_t n, uint32_t seq) {
  if (n == 0) return;
  Lock l;
  if (!wantSession) return;
  ptt.capture(true);
  st.spkFrames++;
  if (haveSeq) {
    int32_t d = (int32_t)(seq - nextSeq);
    if (d < 0) return;                          // repetida o atrasada: GATT va en orden, no debería pasar
    if (d > 0) {
      st.spkGaps += d;
      // Una pérdida pequeña se rellena con silencio para no acortar la frase; si es grande, es otra tanda.
      for (int32_t i = 0; i < d && d <= 5; i++) {
        uint8_t z[FRAME_BYTES]; memset(z, ULAW_SILENCE, sizeof(z));
        if (!ring.push(z, sizeof(z))) break;
      }
    }
  }
  haveSeq = true; nextSeq = seq + 1;
  lastRxMs = millis();
  if (!ring.push(ulaw, n)) st.overflows++;
}

void flush() { { Lock l; ring.clear(); } flushReq = true; }
void pause(bool on) { Lock l; duplex.setPaused(on); }
// El volumen vive en la placa: se aplica al momento y se guarda en flash (NVS) cuando lleva un rato quieto, para no gastarla al arrastrar.
static Preferences prefs;
static bool prefsOk = false;
static volatile uint32_t volumeAt = 0;
static uint8_t volumeSaved = DEFAULT_VOLUME;

void setVolume(uint8_t v) {
  v = limitVolume(v);
  volume = v; volumeAt = millis();
  if (spkOn) M5.Speaker.setVolume(v);
}
uint8_t currentVolume() { return volume; }
uint8_t stepVolume() { setVolume(nextVolume(volume)); return volume; }
void loadVolume() {
  prefsOk = prefs.begin("clawcharm", false);
  if (prefsOk) volume = limitVolume(prefs.getUChar("vol", DEFAULT_VOLUME)); else Serial.println("voz: sin NVS, el volumen no se guardara");
  volumeSaved = volume;
}
void saveVolume() {
  uint8_t v = volume;
  if (!prefsOk || v == volumeSaved || millis() - volumeAt < 1500) return;
  if (prefs.putUChar("vol", v)) volumeSaved = v; else volumeAt = millis();   // si falla, otra vez dentro de un rato
}
Status status() { Status c = st; c.volume = volume; return c; }

}  // namespace voice
