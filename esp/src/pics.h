// El Pet de la app en la placa: recibe sus imágenes por BLE, las guarda en flash y las da a quien dibuja (pet.cpp).
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace pics {
struct Pic { uint32_t crc; uint8_t w, h; uint8_t* px; };   // px: RGB565 little-endian, en PSRAM

void begin();                                     // monta la flash y carga la última mascota
// Desde la tarea BLE. Contestan con echo::note().
void onMap(const uint8_t* d, size_t n);           // orden MASCOTA
void onStart(const uint8_t* d, size_t n);         // orden IMG_INI
void onChunk(const uint8_t* d, size_t n);         // trama IMG
// Desde loop().
void tick();                                      // estrena la mascota ya completa y la guarda en flash (nunca durante una sesión de voz)
const Pic* of(uint8_t mood);                      // la imagen de ese estado, o la tranquila; nullptr = cara genérica
bool drawn(uint8_t mood);                         // ese estado tiene dibujo propio, distinto del tranquilo
bool receiving();                                 // llegando una mascota nueva
uint8_t progress();                               // 0..100 de la imagen en curso
}  // namespace pics
