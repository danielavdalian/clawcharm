#include "pet_screen.h"
#include <array>
#include <cassert>
#include <cstdio>
#include <cstring>

using namespace petui;
using namespace echo;

struct Raster {
  std::array<uint16_t, W * H> px{};
  void fillRect(int x, int y, int w, int h, uint16_t c) {
    assert(x >= 0 && y >= 0 && w > 0 && h > 0 && x+w <= W && y+h <= H);
    for (int j = 0; j < h; ++j) for (int i = 0; i < w; ++i) px[(y+j)*W+x+i] = c;
  }
  uint16_t at(int x, int y) const { return px[y*W+x]; }
};

static constexpr auto noPic = [](uint8_t, int, int) { return false; };
static Input ready() {
  Input a;
  a.secure = a.link = a.owned = true;
  a.battery = 82;
  a.volume = 204;
  return a;
}
static Input listen() {
  Input a = ready();
  a.call = C_ON;
  a.session = a.micOpen = true;
  a.micPeak = 62;
  return a;
}
static Input think() {
  Input a = listen();
  a.mood = P_THINK;
  return a;
}
static Input talk() {
  Input a = listen();
  a.micOpen = false;
  a.speakerPlaying = true;
  a.speakerPeak = 74;
  a.mood = P_TALK;
  return a;
}

static void testModel() {
  static_assert(percent(-2) == -1 && percent(0) == 0 && percent(100) == 100 && percent(101) == -1);
  static_assert(volumePercent(0) == 0 && volumePercent(204) == 80 && volumePercent(255) == 100);
  Input a = ready();
  assert(model(a).state == State::Ready && model(a).action == Action::Call);
  a = listen();
  assert(model(a).state == State::Listen && model(a).level == 62 && model(a).audio == Audio::Mic);
  assert(model(a).action == Action::HangUp);
  a.flags = PET_MUTED;
  assert(model(a).audio == Audio::Muted && model(a).level == 0);
  a = think();
  assert(model(a).state == State::Think && model(a).mood == P_THINK && model(a).audio == Audio::Mic);
  a.mood = P_WORK;
  assert(model(a).mood == P_WORK);
  a = talk();
  a.mood = P_IDLE; // audio remains speaking even if the app's mood packet is late
  assert(model(a).state == State::Talk && model(a).level == 74 && model(a).audio == Audio::Speaker);
  a.volume = 0;
  assert(model(a).level == 0);
  a.speakerPlaying = false;
  assert(model(a).state == State::Listen && model(a).audio == Audio::Muted);
  a.micOpen = true;
  a.mood = P_TALK; // app reports speaking before the local output plays
  assert(model(a).state == State::Think);
  a.audioError = true;
  assert(model(a).state == State::Error);
  a.link = a.secure = false;
  assert(model(a).state == State::Off && model(a).audio == Audio::None && model(a).action == Action::None);
  a.bleOk = false;
  assert(model(a).state == State::Error);
  a = ready();
  a.pending = true;
  assert(model(a).state == State::Starting && model(a).action == Action::None);
  a.pending = false;
  a.call = C_PHONE;
  assert(model(a).state == State::Phone && model(a).action == Action::HangUp);
  a.call = C_CALLING;
  assert(model(a).state == State::Starting && model(a).action == Action::HangUp);
  a.call = C_ON;
  assert(model(a).state == State::Starting && model(a).action == Action::HangUp);
  a.call = C_MOBILE;
  assert(model(a).state == State::PhoneAudio && model(a).action == Action::None);
  a.call = C_NONE;
  a.mood = P_OFF;
  assert(model(a).state == State::Off && model(a).action == Action::Call);
  a.mood = P_IDLE;
  a.call = C_FAIL;
  assert(model(a).state == State::Error && model(a).action == Action::Call);

  for (uint8_t c = C_NONE; c < C_STATES; ++c) {
    a.call = c;
    ButtonTx button;
    if (c == C_MOBILE) { assert(!button.press(c, 17)); continue; }
    assert(button.press(c, 17));
    assert((model(a).action == Action::Call) == bool(button.want()));
  }
}

static void testRaster() {
  Raster r;
  Input a = listen();
  draw(r, a, 0, "", noPic);
  assert(r.at(13, 4) == BLUE && r.at(29, 6) == WHITE);
  assert(r.at(69, 10) == BG && r.at(80, 8) == GREEN);
  assert(r.at(24, 173) == MINT && r.at(67, 180) == MINT);
  a.charging = true;
  a.battery = -1;
  draw(r, a, 0, "", noPic);
  assert(r.at(72, 7) == AMBER && r.at(80, 8) == BG);
  a.secure = false;
  draw(r, a, 0, "", noPic);
  assert(r.at(13, 4) == BLUE && r.at(29, 6) == BG);
  a.link = false;
  draw(r, a, 0, "", noPic);
  assert(r.at(13, 4) == BG && r.at(29, 6) == BG);
  a = talk();
  draw(r, a, 0, "", noPic);
  assert(r.at(28, 173) == RED && r.at(114, 174) == BLUE && r.at(67, 180) == BLUE);
  draw(r, a, 0, "Confirmar: 120s", [&](uint8_t m, int cx, int cy) {
    assert(m == P_TALK);
    r.fillRect(cx-67, cy-75, W, 150, 0x1234);
    return true;
  });
  assert(r.at(0, 19) == 0x1234 && r.at(134, 168) == 0x1234); // no overdraw on a maximal synced Pet
  draw(r, a, 370, "", [](uint8_t m, int, int) { assert(m == P_IDLE); return false; });
  a = ready();
  draw(r, a, 0, "", noPic);
  const auto idle = r.px;
  draw(r, a, 3270, "", noPic);
  assert(r.px != idle);
  draw(r, a, 3270, "", [](uint8_t m, int, int) { assert(m == P_IDLE); return true; });
  assert(r.at(46, 80) == BG); // no stock blink paints over an arbitrary supplied image
  a = listen();
  draw(r, a, 1500, "", [](uint8_t m, int cx, int cy) { assert(m == P_IDLE && cx == 67 && cy == 93); return false; });
  a.call = C_PHONE;
  a.pending = true;
  draw(r, a, 0, "ocupada: manten B 5s", noPic);
}

static void preview(const char* path) {
  constexpr int gutter = 8, rows = 2, cols = 4;
  Input error = ready(), off = {}, muted = listen(), waiting = ready();
  error.call = C_FAIL; off.owned = true; off.volume = 204; off.battery = -1;
  muted.flags = PET_MUTED; muted.battery = 13;
  waiting.call = C_PHONE; waiting.charging = true;
  const Input states[] = {ready(), listen(), think(), talk(), error, off, muted, waiting};
  std::array<Raster, rows * cols> r;
  for (size_t i = 0; i < r.size(); ++i) draw(r[i], states[i], 125, "", noPic);
  FILE* f = fopen(path, "wb");
  assert(f);
  fprintf(f, "P6\n%d %d\n255\n", cols*(W+gutter)+gutter, rows*(H+gutter)+gutter);
  for (int y = -gutter; y < rows*(H+gutter); ++y) for (int x = -gutter; x < cols*(W+gutter); ++x) {
    const bool screen = x >= 0 && y >= 0 && x%(W+gutter) < W && y%(H+gutter) < H;
    const auto c = screen ? r[(y/(H+gutter))*cols + x/(W+gutter)].at(x%(W+gutter), y%(H+gutter)) : rgb(0x36333d);
    fputc(((c>>11)&31)*255/31, f); fputc(((c>>5)&63)*255/63, f); fputc((c&31)*255/31, f);
  }
  assert(fclose(f) == 0);
}

int main(int argc, char** argv) {
  testModel();
  testRaster();
  if (argc > 1) preview(argv[1]);
  puts("ok pantalla");
}
