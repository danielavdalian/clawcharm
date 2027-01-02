// Hito 3 — lógica pura de la voz (sin Arduino, para probarla en el ordenador: esp/host/voice_test.cpp).
//   · μ-law G.711 (el mismo que UlawDown.kt / SoundFormat.wide de la app)
//   · Diezmado 16 kHz → 8 kHz con filtro paso bajo (micro)
//   · Cola de bytes para el búfer de jitter del altavoz
//   · Semidúplex: cuándo suena el altavoz y cuándo se escucha
#pragma once
#include <math.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

namespace voice {

// ---- Tiempos y tamaños (8 kHz, μ-law: 1 byte = 1 muestra = 0,125 ms) ----
constexpr uint32_t RATE = 8000;
constexpr size_t FRAME_BYTES = 160;              // 20 ms: lo que lleva cada trama BLE
constexpr size_t FRAME_MS = 20;
constexpr size_t PREFILL_BYTES = 5 * FRAME_BYTES;  // 100 ms de búfer de jitter antes de empezar a sonar
constexpr uint32_t STALE_MS = 200;                 // si llega menos que PREFILL y no viene más, suena igualmente
constexpr uint32_t TAIL_MS = 300;                  // el micro sigue callado este tiempo tras el último sonido
constexpr size_t RING_BYTES = 16 * 1024;           // 2 s de audio: sobra para una ráfaga de la app

// ---- μ-law ----
inline uint8_t ulawEnc(int16_t pcm) {
  int s = pcm;
  int sign = (s >> 8) & 0x80;
  if (sign) s = -s;
  if (s > 32635) s = 32635;
  s += 0x84;
  int e = 7;
  for (int m = 0x4000; e > 0 && (s & m) == 0; m >>= 1) e--;
  int mant = (s >> (e + 3)) & 0x0F;
  return (uint8_t) ~(sign | (e << 4) | mant);
}
inline int16_t ulawDec(uint8_t u) {
  u = ~u;
  int t = (((u & 0x0F) << 3) + 0x84) << ((u & 0x70) >> 4);
  return (int16_t)((u & 0x80) ? (0x84 - t) : (t - 0x84));
}
constexpr uint8_t ULAW_SILENCE = 0xFF;

// ---- Ganancia del altavoz ----
// Ganancia del altavoz. Salida = muestra × SPK_MAGNIFICATION × 0,123 × (volumen/255)². M5Unified trae 1 para la
// StickS3: ni a volumen 255 pasa del 12 % de la escala (−18 dBFS). Con 8, el volumen 255 es la escala completa sin
// recortar (0,984). Por encima de 8 sigue subiendo, pero los picos se recortan a 16 bits (distorsión, no desborde).
// Si distorsiona o la placa se reinicia con batería: bajar a 4 (−6 dB).
constexpr uint8_t SPK_MAGNIFICATION = 8;
constexpr uint8_t DEFAULT_VOLUME = 220;  // −2,7 dBFS con SPK_MAGNIFICATION 8

// La cuenta de M5Unified 0.3.3 (Speaker_Class.inl, salida estéreo, volumen de canal 255), para probarla en el ordenador:
// muestra × 2·magnification × volumen² × 255² / 2^36, recortada a 16 bits. No se usa en la placa: allí lo hace M5Unified.
constexpr int16_t spkOut(int16_t s, uint8_t vol, uint8_t mag = SPK_MAGNIFICATION) {
  int64_t v = (int64_t)s * 2 * mag * vol * vol * 255 * 255 / ((int64_t)1 << 36);
  return (int16_t)(v > 32767 ? 32767 : v < -32768 ? -32768 : v);
}

// El volumen más alto que no recorta con esa ganancia: lo que pidan la app o el botón por encima se queda aquí.
constexpr uint8_t maxCleanVolume(uint8_t mag = SPK_MAGNIFICATION) {
  for (int v = 255; v > 0; v--) if (spkOut(32767, (uint8_t)v, mag) < 32767) return (uint8_t)v;
  return 0;
}
constexpr uint8_t MAX_VOLUME = maxCleanVolume();   // 255 con SPK_MAGNIFICATION 8
constexpr uint8_t limitVolume(uint8_t v) { return v > MAX_VOLUME ? MAX_VOLUME : v; }
// Botón lateral: al siguiente escalón por encima del volumen actual (que la app puede haber dejado en medio) y vuelta a empezar.
constexpr uint8_t nextVolume(uint8_t now) {
  constexpr uint8_t levels[] = {70, 120, 170, 220, 255};
  for (uint8_t l : levels) if (limitVolume(l) > now) return limitVolume(l);
  return limitVolume(levels[0]);
}

// ---- Diezmado 16 kHz → 8 kHz ----
// FIR de 31 coeficientes (seno cardinal con ventana de Hamming, corte a 3,6 kHz): deja pasar la voz
// y quita lo que al bajar a 8 kHz se colaría como siseo. Guarda la cola entre llamadas.
class Decim2 {
 public:
  static constexpr int TAPS = 31;
  Decim2() {
    float sum = 0;
    for (int i = 0; i < TAPS; i++) {
      float k = i - TAPS / 2, x = 2 * 3600.0f / 16000.0f;
      float sinc = k == 0 ? x : sinf((float)M_PI * x * k) / ((float)M_PI * k);
      h_[i] = sinc * (0.54f - 0.46f * cosf(2 * (float)M_PI * i / (TAPS - 1)));
      sum += h_[i];
    }
    for (int i = 0; i < TAPS; i++) h_[i] /= sum;
    memset(hist_, 0, sizeof(hist_));
  }
  // n muestras de entrada (n par) → n/2 de salida
  void run(const int16_t* in, size_t n, int16_t* out) {
    for (size_t o = 0; o < n / 2; o++) {
      // entra el par in[2o], in[2o+1]
      push(in[2 * o]); push(in[2 * o + 1]);
      float y = 0;
      for (int k = 0; k < TAPS; k++) y += h_[k] * hist_[(pos_ - 1 - k + 2 * TAPS) % TAPS];
      out[o] = (int16_t)(y > 32767 ? 32767 : y < -32768 ? -32768 : y);
    }
  }
 private:
  void push(int16_t v) { hist_[pos_] = v; pos_ = (pos_ + 1) % TAPS; }
  float h_[TAPS];
  int16_t hist_[TAPS];
  int pos_ = 0;
};

// ---- Cola de bytes (un productor y un consumidor; quien la use pone el cerrojo) ----
class Ring {
 public:
  Ring(uint8_t* buf, size_t cap) : b_(buf), cap_(cap) {}
  size_t size() const { return n_; }
  size_t free() const { return cap_ - n_; }
  // Todo o nada: si no cabe, no entra nada y devuelve false.
  bool push(const uint8_t* d, size_t n) {
    if (n > free()) return false;
    for (size_t i = 0; i < n; i++) { b_[w_] = d[i]; w_ = (w_ + 1) % cap_; }
    n_ += n; return true;
  }
  size_t pop(uint8_t* out, size_t n) {
    if (n > n_) n = n_;
    for (size_t i = 0; i < n; i++) { out[i] = b_[r_]; r_ = (r_ + 1) % cap_; }
    n_ -= n; return n;
  }
  void clear() { r_ = w_ = n_ = 0; }
 private:
  uint8_t* b_; size_t cap_; size_t r_ = 0, w_ = 0, n_ = 0;
};

// ---- Semidúplex ----
// LISTEN: micro abierto, altavoz cerrado. SPEAK: altavoz abierto, micro cerrado (y hasta TAIL_MS después).
// El micro y el altavoz no suenan a la vez: el altavoz está a pocos cm del micro y no hay cancelador de eco.
class Duplex {
 public:
  enum Mode : uint8_t { LISTEN, SPEAK };
  Mode mode() const { return mode_; }
  void setPaused(bool p) { paused_ = p; }
  bool paused() const { return paused_; }
  void reset() { mode_ = LISTEN; quietSince_ = 0; }

  // ¿Hay que alimentar ya al altavoz? Con el altavoz ocioso hace falta el colchón de jitter (o que la tanda haya acabado).
  bool shouldFeed(size_t ringBytes, bool speakerBusy, uint32_t ageMs) const {
    if (paused_ || ringBytes == 0) return false;
    return speakerBusy || ringBytes >= PREFILL_BYTES || ageMs >= STALE_MS;
  }

  // ageMs: ms desde que llegó el último audio de la app. Devuelve el modo tras mirar el estado.
  Mode tick(uint32_t nowMs, size_t ringBytes, bool speakerBusy, uint32_t ageMs) {
    if (mode_ == LISTEN) {
      if (shouldFeed(ringBytes, speakerBusy, ageMs)) { mode_ = SPEAK; quietSince_ = nowMs; }
    } else {
      if (speakerBusy || shouldFeed(ringBytes, speakerBusy, ageMs)) quietSince_ = nowMs;
      else if (nowMs - quietSince_ >= TAIL_MS) mode_ = LISTEN;
    }
    return mode_;
  }
 private:
  Mode mode_ = LISTEN;
  bool paused_ = false;
  uint32_t quietSince_ = 0;
};

}  // namespace voice
