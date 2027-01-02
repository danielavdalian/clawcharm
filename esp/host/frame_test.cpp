// Prueba en el ordenador de src/frame.h:  g++ -std=c++17 -Wall -Isrc host/frame_test.cpp -o /tmp/frame_test && /tmp/frame_test
#include "frame.h"
#include <cassert>
#include <cstdio>
#include <cstring>
using namespace echo;
int main(){
  uint8_t b[HEADER]; Header h{ECO,0xDEADBEEF,0xFFFFFFF0,7}; write(b,h);
  assert(b[0]==1 && b[1]==0xEF && b[4]==0xDE);
  Header r; assert(parse(b,HEADER,r) && r.seq==0xDEADBEEF && r.tApp==0xFFFFFFF0 && r.tEsp==7 && r.kind==ECO);
  assert(!parse(b,HEADER-1,r));
  GapCounter g; g.see(10); g.see(11); g.see(14); g.see(15); g.see(15); assert(g.lost==2 && g.late==1);
  GapCounter w; w.see(0xFFFFFFFE); w.see(0xFFFFFFFF); w.see(0); assert(w.lost==0 && w.late==0);
  uint8_t o[STATS_SIZE]; Stats s; s.rxFrames=5; s.mtu=247; s.interval=12; assert(packStats(o,s)==29 && o[0]==0x85 && o[1]==5 && o[25]==247 && o[27]==12);
  // Mismo vector que EchoMeterTest.kt (app): cabecera little-endian.
  uint8_t gold[HEADER]; write(gold, Header{ECO, 0x01020304, 0x0A0B0C0D, 0x11121314});
  const uint8_t want[HEADER] = {0x01, 0x04, 0x03, 0x02, 0x01, 0x0D, 0x0C, 0x0B, 0x0A, 0x14, 0x13, 0x12, 0x11};
  assert(memcmp(gold, want, HEADER) == 0);
  puts("ok");
}
