#pragma once
#include <stdint.h>

namespace voice {

// Clasifica la pulsación completa. Si se cruza con una llamada jamás se convierte en «olvidar».
class PttButton {
 public:
  struct Step {
    bool down = false, up = false, volume = false, forget = false;
    uint8_t countdown = 0;
  };
  Step update(bool pressed, bool call, uint32_t now) {
    Step result;
    if (!pressed) {
      if (held_) {
        result.up = talking_;
        result.volume = !blocked_ && !call && now - since_ < 1000;
      }
      held_ = talking_ = blocked_ = false;
      return result;
    }
    if (!held_) {
      since_ = now;
      held_ = true;
      talking_ = blocked_ = call;
      result.down = talking_;
    }
    if (call) blocked_ = true;
    if (!blocked_) {
      const auto ms = now - since_;
      if (ms >= 5000) { result.forget = true; blocked_ = true; }
      else if (ms >= 1000) result.countdown = 5 - ms / 1000;
    }
    return result;
  }
 private:
  bool held_ = false, talking_ = false, blocked_ = false;
  uint32_t since_ = 0;
};

// Solo un flanco nuevo puede abrir el micro. Si empieza a sonar, se consume el flanco.
class PttGate {
 public:
  void press(bool down, bool blocked) { armed_ = down && !blocked; }
  bool capture(bool blocked) {
    if (blocked) armed_ = false;
    return armed_;
  }
 private:
  bool armed_ = false;
};

}  // namespace voice
