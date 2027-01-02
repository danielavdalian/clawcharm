#pragma once
#include <stdint.h>
#include <stdio.h>
#include "frame.h"
#include "pet_stock.h"

namespace petui {
constexpr int W = 135, H = 240;
constexpr uint16_t rgb(unsigned v) { return ((v >> 8) & 0xf800) | ((v >> 5) & 0x07e0) | ((v >> 3) & 0x001f); }
constexpr uint16_t BG = rgb(0x18141e); // PetPixels.BACK: keep the matte of synced RGB565 images
constexpr uint16_t WHITE = rgb(0xf7fbfa), DIM = rgb(0x8e8997), RULE = rgb(0x65626d);
constexpr uint16_t GREEN = rgb(0x68ffa9), MINT = rgb(0x50f5c5), BLUE = rgb(0x5bddff);
constexpr uint16_t AMBER = rgb(0xffcb45), RED = rgb(0xff635c);

enum class State { Off, Error, Phone, Starting, Ready, Listen, Think, Talk, PhoneAudio };
enum class Audio { None, Mic, Muted, Speaker };
enum class Action { None, Call, HangUp };
struct Input {
  bool bleOk = true, link = false, secure = false, owned = false;
  bool pending = false, session = false, micOpen = false, speakerPlaying = false, audioError = false;
  bool charging = false;
  int battery = -1;
  uint8_t call = echo::C_NONE, mood = echo::P_IDLE, flags = 0;
  uint8_t micPeak = 0, speakerPeak = 0, volume = 0;
};
struct View {
  State state;
  Audio audio;
  Action action;
  uint8_t mood, level;
  const char* label;
  const char* detail;
};

constexpr int percent(int v) { return v < 0 ? -1 : v > 100 ? -1 : v; }
constexpr int volumePercent(unsigned raw) { return (raw * 100 + 127) / 255; }

inline View model(const Input& a) {
  using namespace echo;
  if (!a.bleOk) return {State::Error, Audio::None, Action::None, P_ERR, 0, "Error BLE", ""};
  if (!a.secure) return {State::Off, Audio::None, Action::None, P_OFF, 0, "Desconectado",
                        a.link ? "Vinculando..." : a.owned ? "Sin movil cerca" : "Vincula en la app"};
  // Mirror the same toggle as echo::ButtonTx; mute indication follows the effective voice route.
  Action action = a.pending ? Action::None
      : a.call == C_CALLING || a.call == C_PHONE || a.call == C_ON ? Action::HangUp : Action::Call;
  if (a.call == C_PHONE)
    return {State::Phone, Audio::None, action, P_IDLE, 0, "Desbloquea", "en tu movil"};
  const bool pendingStart = a.pending && (a.call == C_NONE || a.call == C_FAIL);
  if (pendingStart || a.call == C_CALLING || (a.flags & PET_RINGING && (a.call == C_ON || a.session)))
    return {State::Starting, Audio::None, action, P_IDLE, 0, "Llamando", ""};
  if (a.call == C_FAIL || a.mood == P_ERR || (a.session && a.audioError))
    return {State::Error, Audio::None, action, P_ERR, 0, "Error", a.audioError ? "Audio no disponible" : ""};
  if (a.call == C_MOBILE) return {State::PhoneAudio, Audio::None, Action::None, P_IDLE, 0, "En llamada", "en tu movil"};
  if (a.session && a.speakerPlaying)
    return {State::Talk, Audio::Speaker, action, P_TALK, a.volume ? a.speakerPeak : uint8_t(0), "Hablando", "Espera tu turno"};
  if (a.session) {
    const bool mic = a.micOpen && !(a.flags & PET_MUTED);
    if (a.mood == P_THINK || a.mood == P_WORK || a.mood == P_TALK) {
      const auto imageMood = a.mood == P_WORK ? P_WORK : P_THINK;
      return {State::Think, mic ? Audio::Mic : Audio::Muted, action, imageMood, mic ? a.micPeak : uint8_t(0), mic ? "Micro abierto" : "Pensando", mic ? "Suelta B al terminar" : ""};
    }
    return {State::Listen, mic ? Audio::Mic : Audio::Muted, action, P_IDLE,
            mic ? a.micPeak : uint8_t(0), mic ? "Micro abierto" : "Micro cerrado", mic ? "Suelta B al terminar" : "Manten B para hablar"};
  }
  if (a.call == C_ON)
    return {State::Starting, Audio::None, action, P_IDLE, 0, "Llamando", ""};
  if (a.mood == P_OFF)
    return {State::Off, Audio::None, action, P_OFF, 0, "Sin conexion", "Revisa la app"};
  if (a.mood == P_THINK || a.mood == P_WORK)
    return {State::Think, Audio::None, action, a.mood, 0, "Pensando", ""};
  return {State::Ready, Audio::None, action, P_IDLE, 0, "Listo", ""};
}

// Shared screen renderer. The same RGB565 primitives feed the M5 sprite and the host preview.
inline const uint8_t* glyph(char c) {
  // 5x7 column masks, low bit is the top row. Covers the ASCII UI strings.
  static constexpr uint8_t digits[][5] = {
    {0x3e,0x51,0x49,0x45,0x3e},{0,0x42,0x7f,0x40,0},{0x42,0x61,0x51,0x49,0x46},
    {0x21,0x41,0x45,0x4b,0x31},{0x18,0x14,0x12,0x7f,0x10},{0x27,0x45,0x45,0x45,0x39},
    {0x3c,0x4a,0x49,0x49,0x30},{1,0x71,9,5,3},{0x36,0x49,0x49,0x49,0x36},{6,0x49,0x49,0x29,0x1e}};
  static constexpr uint8_t upper[][5] = {
    {0x7e,0x11,0x11,0x11,0x7e},{0x7f,0x49,0x49,0x49,0x36},{0x3e,0x41,0x41,0x41,0x22},
    {0x7f,0x41,0x41,0x22,0x1c},{0x7f,0x49,0x49,0x49,0x41},{0x7f,9,9,9,1},{0x3e,0x41,0x49,0x49,0x7a},
    {0x7f,8,8,8,0x7f},{0,0x41,0x7f,0x41,0},{0x20,0x40,0x41,0x3f,1},{0x7f,8,0x14,0x22,0x41},
    {0x7f,0x40,0x40,0x40,0x40},{0x7f,2,0xc,2,0x7f},{0x7f,4,8,0x10,0x7f},{0x3e,0x41,0x41,0x41,0x3e},
    {0x7f,9,9,9,6},{0x3e,0x41,0x51,0x21,0x5e},{0x7f,9,0x19,0x29,0x46},{0x46,0x49,0x49,0x49,0x31},
    {1,1,0x7f,1,1},{0x3f,0x40,0x40,0x40,0x3f},{0x1f,0x20,0x40,0x20,0x1f},
    {0x7f,0x20,0x18,0x20,0x7f},{0x63,0x14,8,0x14,0x63},{3,4,0x78,4,3},{0x61,0x51,0x49,0x45,0x43}};
  static constexpr uint8_t lower[][5] = {
    {0x20,0x54,0x54,0x54,0x78},{0x7f,0x48,0x44,0x44,0x38},{0x38,0x44,0x44,0x44,0x20},
    {0x38,0x44,0x44,0x48,0x7f},{0x38,0x54,0x54,0x54,0x18},{8,0x7e,9,1,2},{0x0c,0x52,0x52,0x52,0x3e},
    {0x7f,8,4,4,0x78},{0,0x44,0x7d,0x40,0},{0x20,0x40,0x44,0x3d,0},{0x7f,0x10,0x28,0x44,0},
    {0,0x41,0x7f,0x40,0},{0x7c,4,0x18,4,0x78},{0x7c,8,4,4,0x78},{0x38,0x44,0x44,0x44,0x38},
    {0x7c,0x14,0x14,0x14,8},{8,0x14,0x14,0x18,0x7c},{0x7c,8,4,4,8},{0x48,0x54,0x54,0x54,0x20},
    {4,0x3f,0x44,0x40,0x20},{0x3c,0x40,0x40,0x20,0x7c},{0x1c,0x20,0x40,0x20,0x1c},
    {0x3c,0x40,0x30,0x40,0x3c},{0x44,0x28,0x10,0x28,0x44},{0x0c,0x50,0x50,0x50,0x3c},{0x44,0x64,0x54,0x4c,0x44}};
  static constexpr uint8_t pct[] = {0x63,0x13,8,0x64,0x63}, dot[] = {0,0x60,0x60,0,0},
                           dash[] = {0,8,8,8,0}, colon[] = {0,0x36,0x36,0,0}, blank[] = {0,0,0,0,0};
  if (c >= 'A' && c <= 'Z') return upper[c - 'A'];
  if (c >= 'a' && c <= 'z') return lower[c - 'a'];
  if (c >= '0' && c <= '9') return digits[c - '0'];
  return c == '%' ? pct : c == '.' ? dot : c == '-' ? dash : c == ':' ? colon : blank;
}

inline int span(const uint8_t* g, int& start) {
  start = 0;
  while (start < 5 && !g[start]) ++start;
  if (start == 5) return 3;
  int end = 5;
  while (!g[end-1]) --end;
  return end - start;
}
inline int width(const char* s, int scale) {
  int w = 0;
  for (; *s; ++s) { int start; w += span(glyph(*s), start) * scale + 1; }
  return w ? w - 1 : 0;
}
template<class G> void text(G& g, int x, int y, const char* s, int scale, uint16_t c) {
  for (; *s; ++s) {
    const auto* gl = glyph(*s);
    int start;
    const int n = span(gl, start);
    if (start < 5) for (int i = 0; i < n; ++i) for (int j = 0; j < 7; ++j)
      if ((gl[start+i] >> j) & 1) g.fillRect(x + i*scale, y + j*scale, scale, scale, c);
    x += n * scale + 1;
  }
}
template<class G> void center(G& g, int y, const char* s, int scale, uint16_t c) {
  if (width(s, scale) > W - 6) scale = 1;
  text(g, (W - width(s, scale))/2, y, s, scale, c);
}

template<class G> void outline(G& g, int x, int y, int w, int h, uint16_t c) {
  g.fillRect(x, y, w, 1, c); g.fillRect(x, y+h-1, w, 1, c);
  g.fillRect(x, y+1, 1, h-2, c); g.fillRect(x+w-1, y+1, 1, h-2, c);
}
template<class G> void icon(G& g, int x, int y, const char* const* rows, int n, uint16_t c) {
  for (int j = 0; j < n; ++j)
    for (int i = 0; rows[j][i]; ++i) if (rows[j][i] == '#') g.fillRect(x+i, y+j, 1, 1, c);
}

inline constexpr const char* ble[] = {"....#","....##","#...#.#",".#..#..#","..#.#.#","...###","....#","...###","..#.#.#",".#..#..#","#...#.#","....##","....#"};
inline constexpr const char* lock[] = {"..###",".#...#",".#...#",".#...#","#######","#######","###.###","###.###","#######","#######"};
inline constexpr const char* bolt[] = {"...##","..##.",".##..","####.","..##.",".##..",".#..."};
inline constexpr const char* phone[] = {".###","####","####","#..#","#...",".#..",".##....###","..##..####","...#######",".....####"};
inline constexpr const char* speaker[] = {"....#","...##...#","..###....#","#####..#..#","#####...#.#","#####...#.#","#####..#..#","..###....#","...##...#","....#"};
inline constexpr const char* mic[] = {"....###","...#####","...#####","...#####","...#####","#..#####..#","#...###...#","#.........#",".##.....##","...#####",".....#",".....#","...#####"};
inline constexpr const char* cross[] = {"..........##",".........##","........##",".......##","......##",".....##","....##","...##","..##",".##","##"};

template<class G> void paintStock(G& g, uint8_t m, bool blink, int lift) {
  const unsigned form = m == echo::P_THINK || m == echo::P_WORK ? 1
                      : m == echo::P_TALK ? 2 : m == echo::P_ERR ? 3 : m == echo::P_OFF ? 4 : 0;
  constexpr int tile = 7, x = (W - 18*tile)/2, y = 38;
  for (int j = 0; j < 16; ++j) for (int i = 0; i < 18; ++i) {
    char p = stock[form][j][i];
    if (blink && !form && (p == 'e' || (p == 'p' && j == 7))) p = j == 6 ? 'r' : 'p';
    if (p == '.') continue;
    const uint16_t c = p == 'r' ? rgb(0xe2472f) : p == 's' ? rgb(0xa62c1b) :
      p == 'e' ? WHITE : p == 'p' ? rgb(0x10303a) : p == 'b' ? rgb(0xf59a84) :
      p == 'g' ? rgb(0x8fa3a6) : rgb(0x6b8186);
    g.fillRect(x + i*tile, y + j*tile - lift, tile, tile, c);
  }
}

template<class G, class Pic> void draw(G& g, const Input& a, uint32_t ms, const char* notice, Pic paintPic) {
  const View v = model(a);
  g.fillRect(0, 0, W, H, BG);
  if (a.link || a.secure) icon(g, 9, 4, ble, 13, BLUE);
  if (a.secure) icon(g, 27, 6, lock, 10, WHITE);

  const int battery = percent(a.battery);
  const char* detail = *notice ? notice : v.detail;
  char buff[8];
  if (battery >= 0) snprintf(buff, sizeof(buff), "%u%%", unsigned(uint8_t(battery))); else snprintf(buff, sizeof(buff), "--%%");
  const int bx = 78;
  outline(g, bx, 6, 20, 10, battery < 0 ? DIM : WHITE);
  g.fillRect(bx+20, 9, 2, 4, battery < 0 ? DIM : WHITE);
  if (battery > 0) g.fillRect(bx+2, 8, (battery*16 + 99)/100, 6, battery <= 15 ? RED : GREEN);
  if (a.charging) icon(g, bx-9, 7, bolt, 7, AMBER);
  text(g, 129 - width(buff, 1), 8, buff, 1, WHITE);

  // Synchronized art is never stretched or painted over. Use an authored talk frame and idle for closed mouth.
  const bool talkingFrame = v.state == State::Talk && v.level > 0 && (ms / 167) % 3 != 2;
  const uint8_t pictureMood = (v.state == State::Talk && !talkingFrame) ? uint8_t(echo::P_IDLE) : v.mood;
  const int lift = v.state == State::Listen && (ms / 400) % 6 >= 3 ? 1 : 0;
  if (!paintPic(pictureMood, W/2, 94-lift)) paintStock(g, pictureMood, v.state == State::Ready && ms%3400 >= 3200, lift);

  constexpr int bottom = 186;
  if (v.audio == Audio::Mic || v.audio == Audio::Muted || v.audio == Audio::Speaker) {
    icon(g, 19, bottom - 13, mic, 13, v.audio == Audio::Mic ? MINT : WHITE);
    if (v.audio == Audio::Muted || v.audio == Audio::Speaker) icon(g, 18, bottom-13, cross, 11, RED);
  }
  if (v.state == State::Think || v.state == State::Starting || v.state == State::Phone) {
    for (int i = 0; i < 3; ++i)
      g.fillRect(53+i*12, bottom-9, 6, 6, int((ms/300)%3) == i ? AMBER : rgb(0x85591e));
  } else if (v.state == State::Listen || v.state == State::Talk || v.state == State::Ready) {
    constexpr int heights[] = {3,6,10,14,11,7,4};
    const uint16_t c = v.audio == Audio::Speaker ? BLUE : MINT;
    for (int i = 0; i < 7; ++i) {
      const int h = v.state == State::Ready ? heights[i] / 2
          : v.level ? 2 + (heights[i] * v.level + 50) / 100 : 2;
      g.fillRect(43+8*i, bottom-h, 5, h, v.level ? c : RULE);
    }
    if (v.audio == Audio::Speaker) icon(g, 110, bottom - 12, speaker, 10, BLUE);
  } else if (v.state == State::Error) {
    g.fillRect(66, bottom-15, 3, 10, RED); g.fillRect(66, bottom-3, 3, 3, RED);
  }

  center(g, 190, v.label, (v.state == State::Off || (v.audio == Audio::Muted && v.state == State::Listen)) ? 1 : 2,
         v.state == State::Error ? RED : WHITE);
  center(g, 206, detail, 1, *notice ? AMBER : DIM);
  g.fillRect(5, 216, W-10, 1, RULE);
  g.fillRect(84, 223, 1, 12, RULE);
  if (v.action != Action::None) {
    icon(g, 7, 224, phone, 10, GREEN);
    text(g, 24, 225, v.action == Action::Call ? "A Llamar" : "A Colgar", 1, WHITE);
  } else if (a.pending && a.secure) {
    text(g, 7, 225, "Un momento", 1, DIM);
  }
  icon(g, 91, 224, speaker, 10, WHITE);
  snprintf(buff, sizeof(buff), "%d%%", volumePercent(a.volume));
  text(g, 129 - width(buff, 1), 225, buff, 1, WHITE);
}
}  // namespace petui
