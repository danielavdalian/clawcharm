// Prueba en el ordenador de src/ota_core.h (SHA, prueba de identidad, recepción por trozos, permisos):
//   g++ -std=c++17 -Wall -Isrc host/ota_test.cpp -o /tmp/ota_test && /tmp/ota_test [firmware.bin]
#include "ota_core.h"
#include <algorithm>
#include <cassert>
#include <cstdio>
#include <string>
#include <vector>
using namespace ota;
using Bytes = std::vector<uint8_t>;

static std::string hex(const uint8_t* d, size_t n) { std::string s; char b[3]; for (size_t i = 0; i < n; i++) { snprintf(b, 3, "%02x", d[i]); s += b; } return s; }
static std::string sha(const Bytes& d, size_t step) { Sha256 h; for (size_t i = 0; i < d.size(); i += step) h.add(&d[i], std::min(step, d.size() - i)); uint8_t o[SHA]; h.end(o); return hex(o, SHA); }

// Una imagen con la cabecera que esperan la placa y la app (FirmwareTest.kt hace la misma)
static Bytes image(size_t n, const char* project = PROJECT) {
  Bytes b(n); for (size_t i = 0; i < n; i++) b[i] = (uint8_t)(i * 31 + (i >> 8));
  memset(&b[0], 0, 32 + 256); b[0] = 0xE9; b[12] = 9; echo::put32(&b[32], 0xABCD5432);
  strcpy((char*)&b[48], "9.9"); strcpy((char*)&b[80], project); for (int i = 0; i < 32; i++) b[176 + i] = 0xA0 + i;
  return b;
}
static Bytes chunk(uint32_t at, const Bytes& img, size_t n) { Bytes f(DATA_HEADER + n); f[0] = DATOS; echo::put32(&f[1], at); memcpy(&f[5], &img[at], n); return f; }

int main(int argc, char** argv) {
  // SHA-256: valores de FIPS 180-4, también a trozos
  assert(sha({}, 1) == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
  const char* m = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"; Bytes two(m, m + 56);
  for (size_t k : {1, 7, 55, 56, 64}) assert(sha(two, k) == "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1");
  assert(sha(Bytes(1000000, 'a'), 4096) == "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0");
  // Prueba de identidad: el mismo resultado que BoardProof (app)
  uint8_t key[32], nonce[16], p[SHA]; for (int i = 0; i < 32; i++) key[i] = i; for (int i = 0; i < 16; i++) nonce[i] = 16 + i;
  proof(key, nonce, 16, p); assert(hex(p, SHA) == "a18ac87d942ba1c9c08029aa8b7b5b93e61700fd4aa8741689e9e3a1e2ca1bff");

  // ¿Es nuestro?
  Bytes img = image(100000); assert(ours(img.data(), HEAD) && !ours(img.data(), HEAD - 1));
  assert(!ours(image(1000, "arduino-lib-builder").data(), HEAD) && !ours(image(1000, "clawcharm-sticks3x").data(), HEAD));
  { Bytes o = img; o[12] = 0; assert(!ours(o.data(), HEAD)); o = img; o[0] = 0; assert(!ours(o.data(), HEAD)); }
  if (argc > 1) { FILE* f = fopen(argv[1], "rb"); Bytes h(HEAD); assert(f && fread(h.data(), 1, HEAD, f) == HEAD); fclose(f); assert(ours(h.data(), HEAD)); puts("el .bin real lleva el nombre bueno"); }

  // Recepción: a trozos de 239, con un hueco, una repetición y un corte
  Bytes flash; uint8_t s[SHA]; { Sha256 h; h.add(img.data(), img.size()); h.end(s); }
  auto write = [&](const uint8_t* d, size_t n) { flash.insert(flash.end(), d, d + n); return true; };
  Rx rx; auto send = [&](uint32_t at) { size_t n = std::min<size_t>(239, img.size() - at); Bytes f = chunk(at, img, n); return rx.feed(f.data(), f.size(), write); };
  assert(send(0) == Rx::IGNORED);                             // nada empezado
  rx.start(img.size(), s); assert(rx.same(img.size(), s) && !rx.same(img.size() + 1, s));
  assert(send(0) == Rx::MORE && send(239) == Rx::MORE && send(478) == Rx::MORE && send(717) == Rx::SAY);   // confirma cada 4
  assert(send(1195) == Rx::GAP && send(1434) == Rx::IGNORED && send(0) == Rx::IGNORED && rx.got == 956 && flash.size() == 956);
  rx.resume(); assert(rx.got == 956);                         // vuelve el enlace: sigue donde estaba
  Rx::Result r = Rx::MORE; while (rx.got < img.size()) { r = send(rx.got); assert(r == Rx::MORE || r == Rx::SAY || r == Rx::FULL); }
  assert(r == Rx::FULL && flash == img && rx.percent() == 100); rx.checked = true; assert(send(0) == Rx::IGNORED);
  // Trozos de un byte al principio: la cabecera se mira igual
  flash.clear(); rx.start(img.size(), s); for (uint32_t i = 0; i < HEAD; i++) { Bytes f = chunk(i, img, 1); r = rx.feed(f.data(), f.size(), write); assert(r == Rx::MORE || r == Rx::SAY); }
  // Un programa ajeno se para en cuanto se ve su nombre, antes de escribir ese trozo
  Bytes other = image(100000, "arduino-lib-builder"); flash.clear(); rx.start(other.size(), s); { Bytes f = chunk(0, other, 239); assert(rx.feed(f.data(), f.size(), write) == Rx::WRONG && flash.empty()); }
  // No escribe más de lo anunciado, y si la flash falla no avanza
  rx.start(300, s); { Bytes f = chunk(0, img, 239); rx.feed(f.data(), f.size(), write); f = chunk(239, img, 62); assert(rx.feed(f.data(), f.size(), write) == Rx::GAP && rx.got == 239); }
  rx.start(img.size(), s); { Bytes f = chunk(0, img, 239); assert(rx.feed(f.data(), f.size(), [](const uint8_t*, size_t) { return false; }) == Rx::FAILED && rx.got == 0); }

  // ¿Se puede ahora?
  Now ok; ok.battery = 30; ok.slot = 0x330000; const uint32_t n = 1100000;
  assert(gate(ok, n, false) == GO && gate(ok, 0x330000, false) == GO && gate(ok, 0x330001, false) == BAD_SIZE && gate(ok, 1000, false) == BAD_SIZE);
  { Now x = ok; x.trial = true; assert(gate(x, n, false) == ON_TRIAL); x = ok; x.call = true; assert(gate(x, n, true) == IN_CALL); }
  { Now x = ok; x.battery = 29; assert(gate(x, n, false) == LOW_BATTERY && gate(x, n, true) == GO); x.battery = 19; assert(gate(x, n, true) == LOW_BATTERY); x.usb = true; assert(gate(x, n, false) == GO); }
  { Now x = ok; x.battery = -1; assert(gate(x, n, false) == LOW_BATTERY); x.usb = true; assert(gate(x, n, false) == GO); }

  // Los mismos bytes que espera la app (OtaTest.kt)
  uint8_t o[INFO_MAX], id[ID] = {1, 2, 3, 4, 5, 6, 7, 8};
  assert(packAck(o, LOW_BATTERY, 0x01020304) == 6 && hex(o, 6) == "b00404030201");
  { Now x = ok; x.trial = true; x.battery = 87; x.usb = true; assert(hex(o, packInfo(o, x, 180, id, "3.15.1-1")) == "b101b400570101020304050607080000330033" "2e31352e312d31"); x.battery = -1; packInfo(o, x, 0, id, ""); assert(o[4] == 255); }
  assert(packInfo(o, ok, 0, id, "0123456789012345678901234567890123456789") == INFO_MAX);

  // ¿Con quién se habla?
  bond::Link l{true, true, true, 16, false};
  assert(bond::allowed(l, false, false) && bond::allowed(l, true, true) && !bond::allowed(l, true, false));   // con dueño, solo él
  for (int i = 0; i < 5; i++) { bond::Link x = l; if (i == 0) x.encrypted = false; if (i == 1) x.authenticated = false; if (i == 2) x.bonded = false; if (i == 3) x.keySize = 7; if (i == 4) x.legacy = true; assert(!bond::allowed(x, false, false) && !bond::allowed(x, true, true)); }
  puts("ok");
}
