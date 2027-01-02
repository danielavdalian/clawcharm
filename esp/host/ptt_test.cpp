#include <assert.h>
#include <stdio.h>
#include "frame.h"
#include "ptt.h"
#include "voice_core.h"

int main() {
  using namespace voice;
  static_assert(echo::PTT_SESSION == 0x18 && echo::PTT_READY == 0x96);
  PttButton b;
  assert(!b.update(true, false, 0).down);
  assert(b.update(false, false, 90).volume);
  b.update(true, false, 100);
  assert(b.update(true, false, 1100).countdown == 4);
  assert(!b.update(true, false, 5099).forget);
  assert(b.update(true, false, 5100).forget);
  assert(!b.update(true, false, 9000).forget);
  assert(!b.update(false, false, 9001).volume);
  assert(b.update(true, true, 10'000).down);
  assert(!b.update(true, true, 17'000).forget);
  assert(!b.update(true, false, 18'000).forget); // A colgó sin soltar B.
  const auto up = b.update(false, false, 18'100);
  assert(up.up && !up.volume);
  b.update(true, false, 20'000);
  assert(!b.update(true, true, 21'000).down); // no heredar el B que ya estaba pulsado.
  assert(!b.update(true, false, 27'000).forget);
  assert(!b.update(false, false, 28'000).volume);

  PttGate gate;
  Duplex duplex;
  assert(!gate.capture(false));
  gate.press(true, false);
  assert(gate.capture(false));
  gate.press(false, false);
  assert(!gate.capture(false));
  gate.press(true, false);
  assert(gate.capture(false));
  assert(duplex.tick(1, PREFILL_BYTES, false, 0) == Duplex::SPEAK);
  assert(!gate.capture(true)); // empieza altavoz durante PTT.
  assert(duplex.tick(100, 0, true, 99) == Duplex::SPEAK);
  assert(duplex.tick(100 + TAIL_MS - 1, 0, false, 0) == Duplex::SPEAK);
  gate.press(true, true);      // B durante la cola acústica.
  assert(duplex.tick(100 + TAIL_MS, 0, false, 0) == Duplex::LISTEN);
  assert(!gate.capture(false)); // sigue pulsado: no se rearma automáticamente.
  gate.press(false, false);
  gate.press(true, false);
  assert(gate.capture(false));
  puts("ptt: pulsación, volumen, 5 s, altavoz y cola OK");
}
