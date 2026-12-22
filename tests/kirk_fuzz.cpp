#include "../core/hw/devices.h"
#include <cstdlib>
#include <cstring>
#include <cstdio>
#include <random>
using namespace orbit;
extern "C" int kirk_init();
int main(int argc,char**argv){ kirk_init(); std::mt19937 r(7); int ok=0;
 for(int i=0;i<(argc>1?atoi(argv[1]):3000);i++){ u32 n=16+r()%0x3000, m=16+r()%0x3000; std::vector<u8> in(n), out(m); for(auto&c:in)c=r();
  int cmd=r()%20; if(r()%2 && n>0x78){ u32 sz=r()%0x2000; memcpy(&in[0x70],&sz,4); u32 z=r()%64; memcpy(&in[0x74],&z,4);}
  if(r()%2 && n>0x14){ u32 sz=r()%0x2000; memcpy(&in[0x10],&sz,4); memcpy(&in[0],&sz,4);}
  if(kirkSafeCall(out.data(),m,in.data(),n,cmd)==0) ok++; }
 printf("KIRK FUZZ OK, %d accepted\n",ok); }
