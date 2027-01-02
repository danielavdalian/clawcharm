// El Pet en la pantalla de la placa (135x240), con M5GFX.
#pragma once
#include <stdint.h>

namespace pet {
void begin();                                    // gira la pantalla a vertical y crea el lienzo
void setMood(uint8_t mood, uint8_t flags);       // lo que manda la app (PetMood + PET_* de frame.h)
void setLink(bool connected, bool session);      // enlace BLE y sesión de voz
void setBleReady(bool ok);                       // informa de un fallo al arrancar BLE
void hint(const char* text);                     // aviso corto de 2 s
void tick();                                     // llamar desde loop(); dibuja a ~15 fps
void suspend(bool on);                           // cede la pantalla (prueba de grabación del hito 1)
}  // namespace pet
