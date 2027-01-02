// Hito 2 — servidor GATT de eco. Ver docs/esp-voz.md §4 (UUIDs, tramas, cómo medir).
#pragma once
#include "frame.h"

namespace echo {
bool begin();               // inicia BLE, servicio, publicidad y tarea de eco; false (y error por serie) si algo falla
bool connected();           // con el móvil dueño y cifrado; lo demás no cuenta
bool linkPresent();         // solo para la pantalla: conexión física, aunque no sea de fiar
Stats stats();              // copia de los contadores (para la pantalla)
bool streaming();
uint8_t mode();             // 0 eco puro, 1 medida, 2 voz
bool sendAudio(const uint8_t* frame, size_t n);  // trama ya armada (cabecera + μ-law) por TX; false si no hay enlace o la pila la rechaza
void sendVolume();          // cuenta a la app el volumen actual
void otaNote(const uint8_t* d, size_t n);        // notificación por el canal del firmware
bool note(const uint8_t* d, size_t n);           // notificación por control (botón, imágenes, volumen)

// Botón A y llamada (docs/esp-voz.md §7).
bool pressCall();           // pide a la app empezar o terminar la llamada; false si aún espera a la anterior
void tickCall();            // desde loop(): manda la pulsación y la repite hasta que la app la confirma
uint8_t callState();        // CallState: lo último que dijo la app
bool callPending();         // pulsación mandada y sin confirmar
}  // namespace echo
