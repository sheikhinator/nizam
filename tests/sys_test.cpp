// Runs a tiny compiled MIPS program on the whole machine and checks the screen output.
#include "../core/boot/system.h"
#include <cstdio>
#include <fstream>
#include <vector>
using namespace orbit;
int main(int argc,char**argv){
  std::ifstream f(argv[1],std::ios::binary); std::vector<char> b((std::istreambuf_iterator<char>(f)),{});
  System s; s.startRaw(b.data(),(u32)b.size(),0x88000000);
  s.runFrame();
  std::vector<u32> px(480*272); s.readScreen(px.data());
  u32 a=px[0], c=px[271*480+479], m=px[136*480+240];
  printf("stopped=%d reason=%s pc=%08x\n",s.cpu.stopped,s.cpu.stopReason.c_str(),s.cpu.pc);
  printf("px0=%08x mid=%08x last=%08x\n",a,m,c);
  bool ok = (c&0xFF)>0xF0 && ((c>>8)&0xFF)>0xF0 && (a&0xFFFF)==0;
  printf(ok?"SYSTEM TEST PASSED\n":"SYSTEM TEST FAILED\n"); return ok?0:1;}
