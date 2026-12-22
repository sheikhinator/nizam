#include "devices.h"
#include <cstdio>
extern "C" {
#include "../fw/pspdecrypt/libkirk/kirk_engine.h"
}

namespace orbit {

void Log::add(const std::string& s) {
    if (lines.size() >= max) lines.erase(lines.begin(), lines.begin() + 500);
    lines.push_back(s);
    if (out) { fputs(s.c_str(), out); fputc('\n', out); fflush(out); }
}

u32 IoLatch::read32(u32 p) {
    if (seen_.insert(p).second && seen_.size() < 2000) {
        char b[96]; snprintf(b, sizeof b, "hw    read  %08X (not modelled yet)", p | 0xA0000000); log_.add(b);
    }
    auto it = regs.find(p); return it == regs.end() ? 0 : it->second;
}
void IoLatch::write32(u32 p, u32 v) {
    if (seen_.insert(p).second && seen_.size() < 2000) {
        char b[96]; snprintf(b, sizeof b, "hw    write %08X = %08X (not modelled yet)", p | 0xA0000000, v); log_.add(b);
    }
    regs[p] = v;
}

SysReg::SysReg(u32 ramSize) { regs[0x1C100040] = ramSize > (32u << 20) ? 2 : 1; }
u32 SysReg::read32(u32 p) { auto it = regs.find(p); return it == regs.end() ? 0 : it->second; }
void SysReg::write32(u32 p, u32 v) { regs[p] = v; }

// Allegrex main clock 333 MHz; the interpreter counts one instruction as one cycle.
u32 SysTime::read32(u32 p) { if (p == 0x1C600000) return (u32)(cycles_ / 333) + offset_; return 0; }
void SysTime::write32(u32 p, u32 v) { if (p == 0x1C600000) offset_ = v - (u32)(cycles_ / 333); }

Kirk::Kirk(Bus& bus, Log& log) : bus_(bus), log_(log) { kirk_init(); }
u32 Kirk::read32(u32 p) {
    switch (p & 0xFF) {
    case 0x00: return 0x4B52494B;  // "KIRK"
    case 0x04: return 0x0010002;
    case 0x10: return cmd_;
    case 0x14: return result_;
    case 0x1C: return status_;
    case 0x2C: return src_;
    case 0x30: return dst_;
    default: return 0;
    }
}
void Kirk::write32(u32 p, u32 v) {
    switch (p & 0xFF) {
    case 0x0C: if (v & 1) run(); break;
    case 0x10: cmd_ = v; break;
    case 0x24: status_ &= ~v; break;   // acknowledge
    case 0x28: status_ &= ~v; break;
    case 0x2C: src_ = v; break;
    case 0x30: dst_ = v; break;
    }
}
// libkirk trusts the sizes inside each command's header. Real KIRK hardware refuses bad
// sizes, so check every header against the memory that is actually there before calling it.
static u32 rd32(const u8* p, u32 o) { u32 v; memcpy(&v, p + o, 4); return v; }
static u32 al16(u32 v) { return (v + 15) & ~15u; }

int kirkSafeCall(u8* out, u32 outAvail, u8* in, u32 inAvail, int cmd) {
    const int kBad = 0x0D;   // "invalid size"
    u32 need = 0, needOut = 0;
    switch (cmd) {
    case 1: case 10: {
        if (inAvail < 0x90) return kBad;
        u32 size = rd32(in, 0x70), off = rd32(in, 0x74);
        if (size == 0 || size > 0x4000000 || off > 0x4000000) return kBad;
        need = 0x90 + off + al16(size); needOut = cmd == 1 ? al16(size) : 0;
        break; }
    case 4: case 7: {
        if (inAvail < 0x14) return kBad;
        s32 size = (s32)rd32(in, 0x10);
        if (size <= 0 || size > 0x4000000) return kBad;
        need = 0x14 + al16((u32)size); needOut = (cmd == 4 ? 0x14 : 0) + al16((u32)size);
        break; }
    case 11: {
        if (inAvail < 4) return kBad;
        u32 size = rd32(in, 0);
        if (size == 0 || size > 0x4000000) return kBad;
        need = 4 + size; needOut = 20; break; }
    case 12: needOut = 0x3C; break;
    case 13: need = 0x3C; needOut = 0x28; break;
    case 14: needOut = 0x14; break;
    case 16: need = 0x34; needOut = 0x28; break;
    case 17: need = 0x64; break;
    default: return 1;   // command not supported
    }
    if (need > inAvail || needOut > outAvail) return kBad;
    return sceUtilsBufferCopyWithRange(out, (int)(needOut ? needOut : outAvail), in, (int)(need ? need : inAvail), cmd);
}

void Kirk::run() {
    u32 avail = bus_.span(src_ | 0x80000000), davail = bus_.span(dst_ | 0x80000000);
    u8* s = avail ? bus_.ptr(src_ | 0x80000000, avail) : nullptr;
    u8* d = davail ? bus_.ptr(dst_ | 0x80000000, davail) : nullptr;
    if (!s || !d) { result_ = 1; status_ = 1; log_.add("kirk  buffer outside memory"); return; }
    result_ = (u32)kirkSafeCall(d, davail, s, avail, (int)cmd_);
    status_ = 1;  // phase 1 finished
    char b[80]; snprintf(b, sizeof b, "kirk  command %u -> result %u", cmd_, result_); log_.add(b);
}

u32 Display::read32(u32 p) {
    if ((p & 0xFF) == 0x0C) return vcount;  // approximate vblank counter
    auto it = regs.find(p); return it == regs.end() ? 0 : it->second;
}
void Display::write32(u32 p, u32 v) { regs[p] = v; }

} // namespace orbit
