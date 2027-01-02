// Hito 3 — voz: micro → μ-law 8 kHz → BLE, y BLE → búfer de jitter → altavoz. Semidúplex.
// Ver docs/esp-voz.md §6. La tarea de audio es la única que toca M5.Mic y M5.Speaker.
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace voice {

struct Status {
  bool session = false;      // la app ha abierto sesión de voz
  bool speaking = false;     // altavoz abierto (micro callado)
  bool paused = false;
  uint32_t micFrames = 0;    // tramas MIC enviadas mientras B está pulsado
  uint32_t spkFrames = 0;    // tramas SPK recibidas
  uint32_t spkGaps = 0;      // tramas SPK que faltaban (saltos de contador), rellenadas con silencio
  uint32_t overflows = 0;    // tramas SPK tiradas por búfer lleno
  uint32_t underruns = 0;    // veces que el altavoz se quedó sin audio en mitad de una tanda
  uint16_t bufferMs = 0;     // audio esperando en el búfer de jitter
  uint8_t volume = 0;
  uint8_t micPeak = 0;       // pico del último trozo del micro, 0..100
};

void begin();                                             // crea la tarea de audio
bool inSession();
void pushToTalk(bool down);
void session(bool on);                                    // abre/cierra (lo hace la tarea de audio)
void onSpeaker(const uint8_t* ulaw, size_t n, uint32_t seq);  // audio de la app (sin cabecera)
void flush();                                             // calla ya y vacía el búfer
void pause(bool on);
void setVolume(uint8_t v);                                // se aplica ya, limitado a MAX_VOLUME
uint8_t stepVolume();                                     // botón lateral; devuelve el nuevo
uint8_t currentVolume();
void loadVolume();                                        // el guardado en flash, o DEFAULT_VOLUME
void saveVolume();                                        // desde loop(): lo guarda cuando lleva 1,5 s sin cambiar
Status status();

// Instantánea coherente, solo para la pantalla; no cambia el recorrido de voz.
struct ScreenAudio {
  bool micOpen, speakerPlaying, error;
  uint8_t micPeak, speakerPeak;
};
ScreenAudio screenAudio();

}  // namespace voice
