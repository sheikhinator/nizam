// Boots the stand-in flash0 through the real boot path and checks the screen.
#include "../core/boot/system.h"
#include <cstdio>
#include <vector>
#include <string>
static std::string all(orbit::Log& l){std::string r;for(auto&x:l.lines)r+=x+"\n";return r;}
using namespace orbit;
int main(int argc, char** argv) {
  System s;
  if (!s.boot(argv[1], 3000)) { printf("%s\nBOOT TEST FAILED (boot)\n", all(s.log).c_str()); return 1; }
  for (int i = 0; i < 3; ++i) s.runFrame();
  std::vector<u32> px(480 * 272); s.readScreen(px.data());
  u32 a = px[0], c = px[271 * 480 + 479];
  printf("%s\npx0=%08x last=%08x\n", all(s.log).c_str(), a, c);
  bool ok = (c & 0xFF) > 0xF0 && ((c >> 8) & 0xFF) > 0xF0 && (a & 0xFFFF) == 0;
  printf(ok ? "BOOT TEST PASSED\n" : "BOOT TEST FAILED\n"); return ok ? 0 : 1;
}
