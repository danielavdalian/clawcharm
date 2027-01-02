// El Pet de la app en la placa — lógica pura (sin Arduino, se prueba en el ordenador: esp/host/pic_test.cpp).
// Ver docs/esp-voz.md §7. Una imagen se identifica por su contenido: el CRC-32 de sus bytes RGB565 little-endian.
// Ese número hace de nombre, de suma de comprobación y de «¿ha cambiado?».
//
//   Trozo (RX):  [0] 0x06  [1] id  [2..5] posición u32  [6..] datos
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#include "frame.h"

namespace pics {

constexpr int MOODS = echo::P_MOODS;
constexpr int MAX_W = 135, MAX_H = 240;
constexpr size_t CHUNK_HEADER = 6;
constexpr int ACK_EVERY = 6;           // la app tiene como mucho 12 trozos en vuelo

enum ImgStatus : uint8_t { GO = 0, DONE = 1, BAD_CRC = 2, REFUSED = 3, UNKNOWN = 4 };

// CRC-32 (el de zip y java.util.zip.CRC32). Para encadenar: crc32(d, n, anterior).
inline uint32_t crc32(const uint8_t* d, size_t n, uint32_t prev = 0) {
  static const uint32_t T[16] = {0x00000000, 0x1DB71064, 0x3B6E20C8, 0x26D930AC, 0x76DC4190, 0x6B6B51F4, 0x4DB26158, 0x5005713C,
                                 0xEDB88320, 0xF00F9344, 0xD6D6A3E8, 0xCB61B38C, 0x9B64C2B0, 0x86D3D2D4, 0xA00AE278, 0xBDBDF21C};
  uint32_t c = ~prev;
  for (size_t i = 0; i < n; i++) { c ^= d[i]; c = (c >> 4) ^ T[c & 15]; c = (c >> 4) ^ T[c & 15]; }
  return ~c;
}

// Qué imagen usa cada Mood.
struct Map {
  uint32_t crc[MOODS] = {0};
  bool operator==(const Map& o) const { return memcmp(crc, o.crc, sizeof(crc)) == 0; }
  bool uses(uint32_t c) const { if (c) for (uint32_t x : crc) if (x == c) return true; return false; }
  bool empty() const { return crc[echo::P_IDLE] == 0; }      // sin la tranquila no hay mascota: cara genérica
  // Orden MASCOTA: [0x20] y seis u32.
  static constexpr size_t SIZE = 1 + 4 * MOODS;
  bool parse(const uint8_t* d, size_t n) { if (n < SIZE) return false; for (int m = 0; m < MOODS; m++) crc[m] = echo::get32(d + 1 + 4 * m); return true; }
  template <class Has> uint8_t missing(Has has) const { uint8_t k = 0; for (int m = 0; m < MOODS; m++) if (crc[m] && !has(crc[m])) k |= 1 << m; return k; }
};

inline bool sizeOk(int w, int h) { return w > 0 && h > 0 && w <= MAX_W && h <= MAX_H; }

// Recibe una imagen en orden. Lo que llega fuera de sitio no se guarda: se contesta por dónde va y la app sigue desde ahí.
// Si se corta el enlace, lo recibido se queda; al volver a empezar la misma imagen sigue donde estaba.
class Rx {
 public:
  enum Result : uint8_t { IGNORED, MORE, ACK, GAP, COMPLETE, CORRUPT };
  uint8_t id = 0, w = 0, h = 0;
  uint32_t crc = 0, got = 0, size = 0;
  uint8_t* buf = nullptr;              // de quien la use; lo cambia antes de start()

  bool same(int nw, int nh, uint32_t c) const { return buf && w == nw && h == nh && crc == c; }
  void start(uint8_t* b, int nw, int nh, uint32_t c) { buf = b; w = nw; h = nh; crc = c; size = (uint32_t)nw * nh * 2; got = 0; since_ = 0; gap_ = false; }
  void resume(uint8_t i) { id = i; since_ = 0; gap_ = false; }

  Result feed(const uint8_t* d, size_t n) {   // trama entera, con su cabecera
    if (!buf || n <= CHUNK_HEADER || d[1] != id) return IGNORED;
    const uint32_t at = echo::get32(d + 2); const size_t k = n - CHUNK_HEADER;
    if (at != got || k > size - got) { if (gap_) return IGNORED; gap_ = true; return GAP; }   // solo un aviso por hueco
    gap_ = false;
    memcpy(buf + got, d + CHUNK_HEADER, k); got += k;
    if (got == size) { if (crc32(buf, size) == crc) return COMPLETE; got = 0; since_ = 0; return CORRUPT; }
    if (++since_ >= ACK_EVERY) { since_ = 0; return ACK; }
    return MORE;
  }
 private:
  int since_ = 0;
  bool gap_ = false;
};

// Cabecera de cada archivo de imagen en la flash: "CP1" 0, ancho, alto, 0 0, crc32.
constexpr size_t FILE_HEADER = 12;
inline void fileHeader(uint8_t* o, int w, int h, uint32_t crc) { o[0] = 'C'; o[1] = 'P'; o[2] = '1'; o[3] = 0; o[4] = w; o[5] = h; o[6] = o[7] = 0; echo::put32(o + 8, crc); }
inline bool readHeader(const uint8_t* d, int& w, int& h, uint32_t& crc) {
  if (d[0] != 'C' || d[1] != 'P' || d[2] != '1' || d[3] != 0) return false;
  w = d[4]; h = d[5]; crc = echo::get32(d + 8); return sizeOk(w, h);
}

}  // namespace pics
