// Actualización por BLE y prueba de identidad — lógica pura (sin Arduino, se prueba en el ordenador: esp/host/ota_test.cpp).
// Ver docs/esp-voz.md §8. Los mismos números están en la app: esp/domain/OtaProtocol.kt. Todo en little-endian.
//
//   app → placa (característica OTA)
//     30 INI        [tamaño u32][sha256 32]     empieza, o sigue si es la misma imagen
//     31 DATOS      [posición u32][bytes…]      sin respuesta; hasta 239 B con MTU 247
//     32 APLICAR    (nada)                      cambia de ranura y reinicia; solo con la imagen ya comprobada
//     33 CANCELAR
//     34 INFO       pregunta cómo está
//     35 CONFIRMAR  [id 8]                      el firmware nuevo va bien: se queda. id = el del que está en marcha
//     36 VOLVER     vuelve al firmware anterior; solo mientras el nuevo está a prueba
//   placa → app (notificación en la misma característica)
//     B0 ACK        [estado][siguiente u32]
//     B1 INFO       [a prueba][segundos u16][batería, 255 = no se sabe][USB][id 8][ranura u32][versión, ASCII]
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#include "frame.h"

namespace ota {

enum Op : uint8_t { INI = 0x30, DATOS = 0x31, APLICAR = 0x32, CANCELAR = 0x33, INFO = 0x34, CONFIRMAR = 0x35, VOLVER = 0x36, ACK = 0xB0, INFO_ES = 0xB1 };
enum Status : uint8_t {
  GO = 0,            // sigue desde ahí
  CHECKED = 1,       // entera y comprobada: se puede aplicar
  BAD_SHA = 2,       // lo escrito no es lo anunciado: hay que empezar de cero
  BAD_SIZE = 3,
  LOW_BATTERY = 4,
  IN_CALL = 5,
  NOT_OURS = 6,      // no es un firmware de esta placa
  FLASH_ERROR = 7,
  UNKNOWN = 8,       // no hay nada empezado
  ON_TRIAL = 9,      // el firmware de ahora está sin confirmar: no se toca la otra ranura, que es la de vuelta atrás
  RESTARTING = 10,
};

constexpr size_t SHA = 32, ID = 8, DATA_HEADER = 5;
constexpr int ACK_EVERY = 4;               // la app tiene como mucho 16 trozos en vuelo (en la cola caben 24)
constexpr uint32_t CONFIRM_S = 180;        // sin confirmar en este tiempo, vuelve sola al anterior
constexpr int MIN_BATTERY = 30;            // % para empezar
constexpr int MIN_BATTERY_ON = 20;         // % para seguir o aplicar
constexpr uint32_t MIN_IMAGE = 64 * 1024;
constexpr const char* PROJECT = "clawcharm-sticks3";   // el mismo que en app_desc.c

// ---- SHA-256 (FIPS 180-4) y HMAC ----
class Sha256 {
 public:
  void add(const uint8_t* d, size_t n) {
    total_ += n;
    while (n) {
      size_t k = 64 - fill_; if (k > n) k = n;
      memcpy(buf_ + fill_, d, k); fill_ += k; d += k; n -= k;
      if (fill_ == 64) { block(buf_); fill_ = 0; }
    }
  }
  void end(uint8_t* out) {
    const uint64_t bits = total_ * 8; const uint8_t one = 0x80, zero = 0;
    add(&one, 1); while (fill_ != 56) add(&zero, 1);
    uint8_t l[8]; for (int i = 0; i < 8; i++) l[i] = (uint8_t)(bits >> (56 - 8 * i));
    add(l, 8);
    for (int i = 0; i < 8; i++) for (int j = 0; j < 4; j++) out[4 * i + j] = (uint8_t)(h_[i] >> (24 - 8 * j));
  }
 private:
  uint32_t h_[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
  uint8_t buf_[64]; size_t fill_ = 0; uint64_t total_ = 0;
  static uint32_t r(uint32_t x, int n) { return x >> n | x << (32 - n); }
  void block(const uint8_t* p) {
    static const uint32_t K[64] = {
      0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
      0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
      0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
      0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2};
    uint32_t w[64];
    for (int i = 0; i < 16; i++) w[i] = (uint32_t)p[4*i] << 24 | (uint32_t)p[4*i+1] << 16 | (uint32_t)p[4*i+2] << 8 | p[4*i+3];
    for (int i = 16; i < 64; i++) w[i] = w[i-16] + (r(w[i-15], 7) ^ r(w[i-15], 18) ^ w[i-15] >> 3) + w[i-7] + (r(w[i-2], 17) ^ r(w[i-2], 19) ^ w[i-2] >> 10);
    uint32_t a = h_[0], b = h_[1], c = h_[2], d = h_[3], e = h_[4], f = h_[5], g = h_[6], h = h_[7];
    for (int i = 0; i < 64; i++) {
      const uint32_t t1 = h + (r(e, 6) ^ r(e, 11) ^ r(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i];
      const uint32_t t2 = (r(a, 2) ^ r(a, 13) ^ r(a, 22)) + ((a & b) ^ (a & c) ^ (b & c));
      h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
    }
    h_[0] += a; h_[1] += b; h_[2] += c; h_[3] += d; h_[4] += e; h_[5] += f; h_[6] += g; h_[7] += h;
  }
};

// HMAC-SHA256 con clave de 32 bytes.
inline void hmac(const uint8_t* key, const uint8_t* a, size_t an, const uint8_t* b, size_t bn, uint8_t* out) {
  uint8_t k[64]; memset(k, 0, sizeof(k)); memcpy(k, key, 32);
  uint8_t pad[64], in[SHA];
  for (int i = 0; i < 64; i++) pad[i] = k[i] ^ 0x36;
  Sha256 x; x.add(pad, 64); x.add(a, an); x.add(b, bn); x.end(in);
  for (int i = 0; i < 64; i++) pad[i] = k[i] ^ 0x5c;
  Sha256 y; y.add(pad, 64); y.add(in, SHA); y.end(out);
}

// Lo que la placa contesta para demostrar que es la tuya (orden PRUEBA de frame.h).
constexpr const char* WHO = "clawcharm-placa";
inline void proof(const uint8_t* key, const uint8_t* nonce, size_t n, uint8_t* out) { hmac(key, (const uint8_t*)WHO, strlen(WHO), nonce, n, out); }

// ---- ¿Es un firmware de esta placa? ----
// Sin esto, cualquier programa de ESP32-S3 pasaría: un Arduino normal se da por bueno solo al arrancar y ya no habría vuelta atrás.
constexpr size_t HEAD = 32 + 144;          // cabecera de imagen (24) + de segmento (8) + esp_app_desc_t hasta idf_ver
inline bool ours(const uint8_t* d, size_t n) {
  if (n < HEAD || d[0] != 0xE9 || (d[12] | d[13] << 8) != 9 /* ESP32-S3 */) return false;
  if (echo::get32(d + 32) != 0xABCD5432) return false;
  return strncmp((const char*)d + 32 + 48, PROJECT, 32) == 0;
}

// ---- ¿Se puede ahora? ----
struct Now { bool trial = false, call = false, usb = false; int battery = -1; uint32_t slot = 0; };
inline bool powered(const Now& s, int min) { return s.usb || s.battery >= min; }   // si no se sabe la batería, solo con USB
inline Status gate(const Now& s, uint32_t size, bool going) {
  if (s.trial) return ON_TRIAL;
  if (size < MIN_IMAGE || size > s.slot) return BAD_SIZE;
  if (s.call) return IN_CALL;
  return powered(s, going ? MIN_BATTERY_ON : MIN_BATTERY) ? GO : LOW_BATTERY;
}

// ---- Recepción ----
// Recibe en orden. Lo que llega fuera de sitio no se escribe: se contesta por dónde va y la app sigue desde ahí.
// Si se corta el enlace, lo escrito se queda; al volver a pedir la misma imagen sigue donde estaba.
class Rx {
 public:
  enum Result : uint8_t { IGNORED, MORE, SAY, GAP, FULL, WRONG, FAILED };
  bool on = false, checked = false;
  uint32_t size = 0, got = 0;
  uint8_t sha[SHA] = {0};

  bool same(uint32_t n, const uint8_t* s) const { return on && size == n && memcmp(sha, s, SHA) == 0; }
  void start(uint32_t n, const uint8_t* s) { *this = Rx(); on = true; size = n; memcpy(sha, s, SHA); }
  void resume() { since_ = 0; gap_ = false; }
  void stop() { *this = Rx(); }

  // Trama DATOS entera. write(bytes, n) los escribe en la flash, seguidos; falso si no pudo.
  template <class Write> Result feed(const uint8_t* d, size_t n, Write write) {
    if (!on || checked || n <= DATA_HEADER) return IGNORED;
    const uint32_t at = echo::get32(d + 1); const size_t k = n - DATA_HEADER; d += DATA_HEADER;
    if (at != got || k > size - got) { if (gap_) return IGNORED; gap_ = true; return GAP; }   // solo un aviso por hueco
    gap_ = false;
    if (got < HEAD) {                        // el principio se mira antes de dar nada por bueno
      const size_t m = k < HEAD - got ? k : HEAD - got;
      memcpy(head_ + got, d, m);
      if (got + m == HEAD && !ours(head_, HEAD)) return WRONG;
    }
    if (!write(d, k)) return FAILED;
    got += k;
    if (got == size) return FULL;
    if (++since_ >= ACK_EVERY) { since_ = 0; return SAY; }
    return MORE;
  }
  int percent() const { return size ? (int)((uint64_t)got * 100 / size) : 0; }
 private:
  uint8_t head_[HEAD];
  int since_ = 0;
  bool gap_ = false;
};

inline size_t packAck(uint8_t* o, Status s, uint32_t next) { o[0] = ACK; o[1] = s; echo::put32(o + 2, next); return 6; }
constexpr size_t INFO_MIN = 18, INFO_MAX = INFO_MIN + 31;
inline size_t packInfo(uint8_t* o, const Now& s, uint16_t left, const uint8_t* id, const char* version) {
  o[0] = INFO_ES; o[1] = s.trial; o[2] = left; o[3] = left >> 8; o[4] = s.battery < 0 ? 255 : s.battery; o[5] = s.usb;
  memcpy(o + 6, id, ID); echo::put32(o + 14, s.slot);
  size_t n = strnlen(version, 31); memcpy(o + INFO_MIN, version, n); return INFO_MIN + n;
}

}  // namespace ota

// ---- Quién puede hablar con la placa (bond.cpp) ----
namespace bond {
struct Link { bool encrypted = false, authenticated = false, bonded = false; int keySize = 0; bool legacy = false; };
// Solo vale un enlace cifrado, emparejado con el código de la pantalla y con LE Secure Connections…
inline bool strong(const Link& l) { return l.encrypted && l.authenticated && l.bonded && l.keySize == 16 && !l.legacy; }
// …y del móvil que ya es su dueño. Una placa sin dueño se queda con el primero que acierte el código.
inline bool allowed(const Link& l, bool owned, bool isOwner) { return strong(l) && (!owned || isOwner); }
}  // namespace bond
