// Actualización del firmware por BLE: recibe la imagen en la ranura que no se usa, la comprueba, cambia y, tras reiniciar, espera
// a que la app la confirme. Si no llega la confirmación, vuelve sola al firmware anterior. Ver docs/esp-voz.md §8.
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace ota {
enum View : uint8_t { NADA, RECIBE, COMPRUEBA, REINICIA, A_PRUEBA };
struct Screen { View view = NADA; uint8_t percent = 0; uint16_t left = 0; };

void boot();                                // LO PRIMERO de setup(): si este firmware está a prueba, pone en marcha la cuenta atrás
void onWrite(const uint8_t* d, size_t n);   // desde la tarea BLE. Contesta con echo::otaNote()
void tick();                                // desde loop(): lee la batería y reinicia cuando toca
bool busy();                                // recibiendo o a punto de reiniciar: ni llamadas ni escrituras de la mascota
Screen screen();
}  // namespace ota
