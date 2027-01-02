// Prueba en el ordenador de src/pic_core.h, de ButtonTx (frame.h) y de los límites de volumen (voice_core.h):
//   g++ -std=c++17 -Wall -Isrc host/pic_test.cpp -o /tmp/pic_test && /tmp/pic_test
#include "pic_core.h"
#include "voice_core.h"
#include <cassert>
#include <cstdio>
#include <vector>
using namespace pics;

static std::vector<uint8_t> chunk(uint8_t id, uint32_t at, const uint8_t* d, size_t n) {
  std::vector<uint8_t> f(CHUNK_HEADER + n); f[0] = echo::IMG; f[1] = id; echo::put32(&f[2], at); memcpy(&f[6], d, n); return f;
}

int main() {
  // CRC-32: el valor de referencia, y encadenado
  const uint8_t* ref = (const uint8_t*)"123456789";
  assert(crc32(ref, 9) == 0xCBF43926u && crc32(ref + 4, 5, crc32(ref, 4)) == 0xCBF43926u && crc32(ref, 0) == 0);

  // Una imagen de 20x15 en trozos de 64, con un hueco en medio y un corte de enlace
  const int w = 20, h = 15; std::vector<uint8_t> img(w * h * 2), buf(img.size());
  for (size_t i = 0; i < img.size(); i++) img[i] = (uint8_t)(i * 31 + (i >> 3));
  const uint32_t crc = crc32(img.data(), img.size());
  Rx rx; assert(rx.feed(chunk(1, 0, img.data(), 10).data(), 16) == Rx::IGNORED);   // nada empezado
  rx.start(buf.data(), w, h, crc); rx.resume(7);
  auto send = [&](uint8_t id, uint32_t at) { size_t n = std::min<size_t>(64, img.size() - at); auto f = chunk(id, at, &img[at], n); return rx.feed(f.data(), f.size()); };
  assert(send(6, 0) == Rx::IGNORED);                       // id de otra
  assert(send(7, 0) == Rx::MORE && send(7, 64) == Rx::MORE && rx.got == 128);
  assert(send(7, 256) == Rx::GAP && send(7, 320) == Rx::IGNORED && rx.got == 128);   // un solo aviso por hueco
  assert(send(7, 64) == Rx::IGNORED);                      // repetida, aún sin recuperar
  assert(send(7, 128) == Rx::MORE && send(7, 192) == Rx::MORE && send(7, 256) == Rx::MORE && send(7, 320) == Rx::ACK);   // confirma cada 6
  assert(rx.same(w, h, crc) && !rx.same(w, h, crc + 1)); rx.resume(8);               // vuelve el enlace: sigue en 384
  assert(rx.got == 384 && send(7, 384) == Rx::IGNORED && send(8, 384) == Rx::MORE && send(8, 448) == Rx::MORE && send(8, 512) == Rx::MORE && send(8, 576) == Rx::COMPLETE);
  assert(memcmp(buf.data(), img.data(), img.size()) == 0);
  // Un byte estropeado: se nota y se vuelve a empezar
  rx.start(buf.data(), w, h, crc); rx.resume(9);
  for (uint32_t at = 0; at < 576; at += 64) send(9, at);
  auto bad = chunk(9, 576, &img[576], 24); bad[10] ^= 1; assert(rx.feed(bad.data(), bad.size()) == Rx::CORRUPT && rx.got == 0);
  // Un trozo que se sale no escribe fuera
  rx.start(buf.data(), 2, 2, 1); rx.resume(1); assert(rx.feed(chunk(1, 0, img.data(), 9).data(), 15) == Rx::GAP && rx.got == 0);

  // Mapa de estados
  uint8_t cmd[Map::SIZE]; cmd[0] = echo::MASCOTA; const uint32_t v[6] = {0xA1, 0xB2, 0xA1, 0, 0x01020304, 0xA1};
  for (int i = 0; i < 6; i++) echo::put32(cmd + 1 + 4 * i, v[i]);
  Map m; assert(!m.parse(cmd, Map::SIZE - 1) && m.parse(cmd, Map::SIZE) && m.crc[4] == 0x01020304 && !m.empty());
  assert(m.missing([](uint32_t c) { return c == 0xA1; }) == 0b010010 && m.uses(0xB2) && !m.uses(0) && !m.uses(5));
  assert(Map().empty() && Map() == Map() && !(m == Map()));

  // Los mismos bytes que escribe la app (BoardTest.kt)
  const uint8_t gold[] = {0x06, 0x07, 0x04, 0x03, 0x02, 0x01, 0xAA, 0xBB};
  auto g = chunk(7, 0x01020304, gold + 6, 2); assert(g.size() == 8 && memcmp(g.data(), gold, 8) == 0);
  const uint8_t px[] = {0xA3, 0x18}; assert(crc32(px, 2) == 0xD79F6583u);

  // Cabecera de archivo
  uint8_t fh[FILE_HEADER]; int fw, fh2; uint32_t fc; fileHeader(fh, 135, 150, 0xCAFEBABE);
  assert(readHeader(fh, fw, fh2, fc) && fw == 135 && fh2 == 150 && fc == 0xCAFEBABE); fh[4] = 200; assert(!readHeader(fh, fw, fh2, fc));

  // Botón: una pulsación a la vez, se repite hasta que la confirman, se rinde tras 4
  { echo::ButtonTx b; b.seed(254);
    assert(b.press(echo::C_NONE, 1000) && b.n() == 255 && b.want() == 1 && !b.press(echo::C_NONE, 1001));
    assert(b.due(1000) && !b.due(1100) && b.due(1700)); b.ack(3); assert(b.pending()); b.ack(255); assert(!b.pending() && !b.due(9999));
    assert(b.press(echo::C_ON, 2000) && b.n() == 1 && b.want() == 0);          // da la vuelta sin pasar por el 0
    int sent = 0; for (uint32_t t = 2000; t < 9000; t += 5) sent += b.due(t); assert(sent == 4 && b.failed() && !b.pending());
    assert(b.press(echo::C_CALLING, 9000) && b.want() == 0); b.cancel(); assert(!b.pending());
    assert(b.press(echo::C_PHONE, 9000) && b.want() == 0); b.cancel(); assert(b.press(echo::C_FAIL, 9000) && b.want() == 1); }

  // Volumen: el máximo no recorta; con más ganancia se limita; el botón sube desde donde lo dejó la app
  using namespace voice;
  static_assert(MAX_VOLUME == 255, "con ganancia 8 cabe toda la escala"); static_assert(DEFAULT_VOLUME == 220, "");
  assert(spkOut(32767, MAX_VOLUME) < 32767 && maxCleanVolume(16) < 200 && spkOut(32767, maxCleanVolume(16), 16) < 32767 && spkOut(32767, maxCleanVolume(16) + 1, 16) == 32767);
  assert(limitVolume(0) == 0 && limitVolume(255) == 255 && nextVolume(0) == 70 && nextVolume(150) == 170 && nextVolume(220) == 255 && nextVolume(255) == 70);
  puts("ok");
}
