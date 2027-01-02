// Emparejado seguro: LE Secure Connections con código de 6 cifras en la pantalla, un solo móvil dueño, y una prueba para que la app
// sepa que habla con esta placa y no con una que la imita. Ver docs/esp-voz.md §8.
#pragma once
#include <BLE.h>
#include <stddef.h>
#include <stdint.h>

namespace bond {
constexpr uint32_t NO_CODE = 0xFFFFFFFF;

bool begin();                              // tras BLE.begin() y antes de crear el servidor
void connected(const BLEConnInfo& c);      // desde los avisos de la pila BLE
void disconnected(uint16_t handle);
void onSecure(void (*f)());                // se llama (en la tarea de la pila) cuando el enlace pasa a ser de fiar
bool secure();                             // enlace cifrado, emparejado con código y del dueño: lo demás no cuenta
bool owned();                              // ya tiene móvil
uint32_t code();                           // el código que hay que enseñar ahora, o NO_CODE
bool refused();                            // alguien ha querido emparejarse y ya hay dueño (se lee una vez)
size_t prove(const uint8_t* nonce, size_t n, uint8_t* out);   // PRUEBA: 32 bytes, o 0 si no hay clave
bool takeKey(const uint8_t* key, size_t n);                   // CLAVE
void forget();                             // desde loop(): olvida el móvil y queda lista para emparejar otro
void tick();                               // desde loop(): guarda, y echa a quien no se identifica
}  // namespace bond
