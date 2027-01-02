// Hito 2 — formato de trama del eco BLE. Sin dependencias de Arduino, para poder
// probarlo en el ordenador (ver docs/esp-voz.md §4). Todo en little-endian.
//
//   [0]      tipo   0x01 ECO (app→placa), 0x02 ECO_RESP (placa→app), 0x03 FLUJO (placa→app),
//                   0x04 MIC (placa→app, voz del micro), 0x05 SPK (app→placa, voz para el altavoz)
//                   0x06 IMG (app→placa, trozo de imagen del Pet: cabecera propia de 6 bytes, ver pic_core.h)
//   [1..4]   seq    contador de la trama; lo numera quien la crea
//   [5..8]   t_app  µs de la app al enviar (u32, da la vuelta); la placa lo devuelve tal cual
//   [9..12]  t_esp  µs de la placa: al RECIBIR en ECO_RESP, al ENVIAR en FLUJO
//   [13..]   audio  μ-law 8 kHz (160 bytes = 20 ms) o relleno. En MIC/SPK, tApp no se usa y tEsp es el reloj de la placa al enviar
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace echo {

constexpr size_t HEADER = 13;

enum Kind : uint8_t { ECO = 0x01, ECO_RESP = 0x02, FLUJO = 0x03, MIC = 0x04, SPK = 0x05, IMG = 0x06 };

// Comandos por la característica de control (primer byte).
enum Cmd : uint8_t {
  MODO = 0x01,       // [m]: 0 = eco puro (devuelve los mismos bytes), 1 = medida (sella y cuenta)
  RESET = 0x02,      // pone a cero contadores
  FLUJO_ON = 0x03,   // [len u8][periodo_ms u16]: la placa genera tramas FLUJO sin que la app escriba
  FLUJO_OFF = 0x04,
  STATS = 0x05,      // pide un informe por notificación de control
  SESION = 0x10,     // legado: solo se acepta 0 para cerrar
  PET = 0x11,        // [mood][flags]: estado del Pet (Mood de la app) y flags (PET_*)
  FLUSH = 0x12,      // vacía el búfer del altavoz y calla al momento (la app cortó la voz)
  PAUSA = 0x13,      // [on]: deja de alimentar al altavoz (y el micro vuelve a oír) sin perder lo que hay en el búfer
  VOLUMEN = 0x14,    // [0..255]: lo aplica y lo guarda; sin valor, solo pregunta. Siempre contesta VOLUMEN_ES
  LLAMADA = 0x15,    // [CallState][n]: cómo va la llamada en el móvil; n = última pulsación recibida (0, ninguna)
  PRUEBA = 0x16,     // [16 bytes al azar]: ¿eres tú? Contesta PRUEBA_ES (docs/esp-voz.md §8)
  CLAVE = 0x17,      // [32 bytes]: la clave de esa prueba. Solo se acepta una, la primera tras emparejar. Contesta CLAVE_ES
  PTT_SESSION = 0x18, // [on][token]: abre/cierra voz PTT; al abrir contesta PTT_READY
  MASCOTA = 0x20,    // [crc32 u32 ×6]: qué imagen usa cada Mood (0 = ninguna). Contesta MASCOTA_FALTA
  IMG_INI = 0x21,    // [id][ancho][alto][crc32 u32]: empieza o reanuda una imagen. Contesta IMG_ACK con lo que ya tiene
  // interno: la conexión acaba de abrirse
  NUEVA = 0xFE,
};
constexpr uint8_t STATS_REPLY = 0x85;
// Notificaciones de la placa por control (primer byte).
enum Note : uint8_t {
  BOTON = 0x90,          // [n][quiere]: botón A. n = 1..255, distinto en cada pulsación; quiere: 1 llamar, 0 colgar
  IMG_ACK = 0x91,        // [id][ImgStatus][siguiente u32]: por dónde va la imagen
  MASCOTA_FALTA = 0x92,  // [máscara]: bit m = falta la imagen del Mood m
  VOLUMEN_ES = 0x93,     // [0..255]: volumen actual (al preguntar, al fijarlo o al tocar el botón B)
  PRUEBA_ES = 0x94,      // [HMAC-SHA256 de 32 bytes], o nada detrás si aún no tiene clave
  CLAVE_ES = 0x95,       // [1 guardada, 0 ya tenía otra]
  PTT_READY = 0x96,      // [token]: la sesión de voz PTT está aceptada
};
// Cómo va la llamada en el móvil (orden LLAMADA).
enum CallState : uint8_t { C_NONE = 0, C_CALLING = 1, C_ON = 2, C_PHONE = 3 /* falta la huella en el móvil */, C_FAIL = 4, C_MOBILE = 5, C_STATES = 6 };
constexpr uint8_t MODO_VOZ = 2;

// Orden PET: mood = ordinal de Mood en la app (IDLE 0, THINK 1, WORK 2, TALK 3, ERR 4, OFF 5).
enum PetMood : uint8_t { P_IDLE = 0, P_THINK = 1, P_WORK = 2, P_TALK = 3, P_ERR = 4, P_OFF = 5, P_MOODS = 6 };
constexpr uint8_t PET_MUTED = 1;    // micro silenciado desde la app
constexpr uint8_t PET_RINGING = 2;  // llamando / conectando: aún no han contestado
constexpr size_t STATS_SIZE = 29;

inline void put32(uint8_t* p, uint32_t v) { p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24; }
inline uint32_t get32(const uint8_t* p) { return p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }

struct Header { uint8_t kind; uint32_t seq, tApp, tEsp; };

inline bool parse(const uint8_t* d, size_t n, Header& h) {
  if (n < HEADER) return false;
  h.kind = d[0]; h.seq = get32(d + 1); h.tApp = get32(d + 5); h.tEsp = get32(d + 9);
  return true;
}
inline void write(uint8_t* d, const Header& h) { d[0] = h.kind; put32(d + 1, h.seq); put32(d + 5, h.tApp); put32(d + 9, h.tEsp); }

// Cuenta las tramas que faltan mirando los saltos del contador. GATT va en orden:
// un contador que retrocede es un duplicado o un reinicio de la app, no una pérdida.
struct GapCounter {
  bool first = true;
  uint32_t next = 0, lost = 0, late = 0;
  void see(uint32_t seq) {
    if (first) { first = false; next = seq + 1; return; }
    int32_t d = (int32_t)(seq - next);
    if (d == 0) next = seq + 1;
    else if (d > 0) { lost += (uint32_t)d; next = seq + 1; }
    else late++;
  }
  void reset() { *this = GapCounter(); }
};

struct Stats {
  uint32_t rxFrames = 0, rxBytes = 0, seqLost = 0, txFrames = 0, txFail = 0, qDrops = 0;
  uint16_t mtu = 0, interval = 0;  // interval en unidades de 1,25 ms
};

// Informe de STATS: [0x85] seis u32 + mtu u16 + interval u16 = 29 bytes.
inline size_t packStats(uint8_t* o, const Stats& s) {
  o[0] = STATS_REPLY;
  put32(o + 1, s.rxFrames); put32(o + 5, s.rxBytes); put32(o + 9, s.seqLost);
  put32(o + 13, s.txFrames); put32(o + 17, s.txFail); put32(o + 21, s.qDrops);
  o[25] = s.mtu; o[26] = s.mtu >> 8; o[27] = s.interval; o[28] = s.interval >> 8;
  return STATS_SIZE;
}

// Botón A. Una pulsación se manda y se repite hasta que la app la confirma con LLAMADA[n]; la app descarta las repetidas por n.
// «quiere» sale de lo que enseña la pantalla, así que una pulsación atrasada nunca cuelga lo que iba a empezar ni al revés.
class ButtonTx {
 public:
  static constexpr uint32_t AGAIN_MS = 700;
  static constexpr int TRIES = 4;
  // Falso si aún hay una pulsación sin confirmar: no se acumulan.
  bool press(uint8_t state, uint32_t now) {
    if (pending_ || state == C_MOBILE) return false;
    n_ = n_ == 255 ? 1 : n_ + 1;
    want_ = (state == C_CALLING || state == C_ON || state == C_PHONE) ? 0 : 1;
    pending_ = true; tries_ = 0; next_ = now; failed_ = false;
    return true;
  }
  bool due(uint32_t now) {   // toca mandarla (otra vez)
    if (!pending_ || (int32_t)(now - next_) < 0) return false;
    if (tries_ >= TRIES) { pending_ = false; failed_ = true; return false; }
    tries_++; next_ = now + AGAIN_MS; return true;
  }
  void ack(uint8_t n) { if (pending_ && n == n_) pending_ = false; }
  void cancel() { pending_ = failed_ = false; }
  bool pending() const { return pending_; }
  bool failed() const { return failed_; }   // la app no la ha confirmado
  uint8_t n() const { return n_; }
  uint8_t want() const { return want_; }
  void seed(uint8_t n) { n_ = n; }          // que tras reiniciar la placa no empiece por el mismo número
 private:
  uint8_t n_ = 0, want_ = 0;
  bool pending_ = false, failed_ = false;
  int tries_ = 0;
  uint32_t next_ = 0;
};

}  // namespace echo
