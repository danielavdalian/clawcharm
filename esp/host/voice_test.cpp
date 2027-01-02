// Prueba en el ordenador de src/voice_core.h:
//   g++ -std=c++17 -Wall -Isrc host/voice_test.cpp -o /tmp/voice_test && /tmp/voice_test
#include "voice_core.h"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>
using namespace voice;

int main() {
  // μ-law: valores de referencia G.711 (los mismos que UlawCodecTest.kt en la app)
  assert(ulawEnc(0) == 0xFF && ulawDec(0xFF) == 0);
  assert(ulawEnc(1000) == 0xCE && ulawEnc(-1000) == 0x4E && ulawEnc(32767) == 0x80 && ulawEnc(-32768) == 0x00);
  assert(ulawDec(0xCE) == 988 && ulawDec(0x4E) == -988 && ulawDec(0x80) == 32124);
  for (int v = -32768; v <= 32767; v += 7) {             // ida y vuelta: error relativo < 4 % (o < 40 en silencio)
    int d = ulawDec(ulawEnc((int16_t)v)); int e = std::abs(d - std::min(std::max(v, -32124), 32124));
    assert(e <= std::max(40, std::abs(v) / 24));
  }

  // Ganancia del altavoz: con los valores elegidos no recorta nunca; con más, recorta a 16 bits sin dar la vuelta
  for (int v = -32768; v <= 32767; v++) {
    int16_t s = (int16_t)v;
    for (uint8_t vol : {DEFAULT_VOLUME, (uint8_t)255}) {
      int o = spkOut(s, vol);
      assert(std::abs(o) < 32767 && std::abs(o) <= std::abs(v) && (o == 0 || (o > 0) == (v > 0)));
    }
    int big = spkOut(s, 255, 255);                       // ganancia absurda: mismo signo y nunca menos que la original
    assert(v == 0 ? big == 0 : (big > 0) == (v > 0) && std::abs(big) >= std::abs(v));
  }
  assert(spkOut(32767, 255, 16) == 32767 && spkOut(-32768, 255, 16) == -32768);   // por encima de 8, recorte duro
  assert(spkOut(32767, DEFAULT_VOLUME) > 23000);         // > 70 % de la escala por defecto
  assert(spkOut(32767, 180, 1) < 2100);                  // lo que había antes: ~6 %

  // Diezmado: continua a 1 kHz se queda, 6 kHz se atenúa; 160 muestras por cada 320
  auto tone = [](double f, int n) { std::vector<int16_t> x(n); for (int i = 0; i < n; i++) x[i] = (int16_t)(12000 * sin(2 * M_PI * f * i / 16000)); return x; };
  auto rms = [](const std::vector<int16_t>& y, size_t from) { double s = 0; for (size_t i = from; i < y.size(); i++) s += (double)y[i] * y[i]; return sqrt(s / (y.size() - from)); };
  { Decim2 d; auto x = tone(1000, 3200); std::vector<int16_t> y(1600); d.run(x.data(), 3200, y.data());
    double r = rms(y, 100); assert(r > 8000 && r < 9000); }                     // 12000/√2 = 8485
  { Decim2 d; auto x = tone(6000, 3200); std::vector<int16_t> y(1600); d.run(x.data(), 3200, y.data());
    assert(rms(y, 100) < 400); }                                                // > 20 dB menos
  { Decim2 d; std::vector<int16_t> x(640, 5000), y(320); d.run(x.data(), 640, y.data()); assert(abs(y[300] - 5000) < 30); }  // ganancia continua 1
  { Decim2 a, b; auto x = tone(700, 640); std::vector<int16_t> ya(320), yb(320);      // a trozos de 320 = de golpe
    a.run(x.data(), 640, ya.data()); b.run(x.data(), 320, yb.data()); b.run(x.data() + 320, 320, yb.data() + 160);
    for (int i = 0; i < 320; i++) assert(ya[i] == yb[i]); }

  // Cola: vuelta, todo o nada
  { uint8_t mem[10]; Ring r(mem, 10); uint8_t in[8] = {1,2,3,4,5,6,7,8}, out[8];
    assert(r.push(in, 8) && !r.push(in, 3) && r.size() == 8);
    assert(r.pop(out, 5) == 5 && out[0] == 1 && out[4] == 5 && r.free() == 7);
    assert(r.push(in, 7) && r.size() == 10);           // da la vuelta
    assert(r.pop(out, 8) == 8 && out[0] == 6 && out[2] == 8 && out[3] == 1 && out[7] == 5);
    r.clear(); assert(r.size() == 0); }

  // Semidúplex
  { Duplex d; uint32_t t = 1000;
    assert(d.tick(t, 0, false, 0) == Duplex::LISTEN);
    assert(d.tick(t += 20, 160, false, 20) == Duplex::LISTEN);            // 20 ms de audio, falta colchón
    assert(d.tick(t += 20, 800, false, 20) == Duplex::SPEAK);             // 100 ms: suena
    assert(d.tick(t += 20, 0, true, 20) == Duplex::SPEAK);                // el altavoz aún tiene cola
    assert(d.tick(t += 20, 0, false, 40) == Duplex::SPEAK);               // acabó, pero esperamos la cola de 300 ms
    assert(d.tick(t += 200, 0, false, 240) == Duplex::SPEAK);
    assert(d.tick(t += 79, 0, false, 340) == Duplex::SPEAK);   // 299 ms desde el último sonido
    assert(d.tick(t += 2, 0, false, 342) == Duplex::LISTEN);              // 301 ms después: micro
    // Un trozo corto (<100 ms) suena al pasar STALE_MS sin más audio
    assert(d.tick(t += 20, 320, false, 20) == Duplex::LISTEN);
    assert(d.tick(t += 200, 320, false, 220) == Duplex::SPEAK);
    // Llega más audio durante la cola: sigue sonando, sin abrir el micro
    assert(d.tick(t += 250, 0, false, 250) == Duplex::SPEAK);
    assert(d.tick(t += 20, 800, false, 0) == Duplex::SPEAK);
    assert(d.tick(t += 290, 0, true, 100) == Duplex::SPEAK);
    // Pausa: deja de alimentar y, al vaciarse el altavoz y pasar la cola, el micro vuelve aunque quede audio en el búfer
    d.setPaused(true);
    assert(!d.shouldFeed(800, false, 500));
    assert(d.tick(t += 20, 800, true, 20) == Duplex::SPEAK);
    assert(d.tick(t += 20, 800, false, 40) == Duplex::SPEAK);
    assert(d.tick(t += 301, 800, false, 341) == Duplex::LISTEN);
    assert(d.tick(t += 20, 800, false, 361) == Duplex::LISTEN);           // y no vuelve a sonar estando en pausa
    d.setPaused(false);
    assert(d.tick(t += 20, 800, false, 381) == Duplex::SPEAK);            // se reanuda con lo que quedaba
  }
  puts("ok");
}
