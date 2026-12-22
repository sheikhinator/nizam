#include "devices.h"
#include <cstdio>
extern "C" {
#include "../fw/pspdecrypt/libkirk/kirk_engine.h"
}

namespace orbit {

void Log::add(const std::string& s) {
    if (lines.size() >= max) lines.erase(lines.begin(), lines.begin() + 500);
    lines.push_back(s);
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
void Kirk::run() {
    // The size of the input lives in the command header; give libkirk the whole
    // reachable window and let it read the header like the hardware does.
    u8* src = bus_.ptr(src_ | 0x80000000, 16);
    u8* dst = bus_.ptr(dst_ | 0x80000000, 16);
    if (!src || !dst) { result_ = 1; status_ = 1; return; }
    u32 avail = 0x100000;
    u8* s = bus_.ptr(src_ | 0x80000000, avail); while (!s && avail > 0x1000) { avail >>= 1; s = bus_.ptr(src_ | 0x80000000, avail); }
    u32 davail = 0x100000;
    u8* d = bus_.ptr(dst_ | 0x80000000, davail); while (!d && davail > 0x1000) { davail >>= 1; d = bus_.ptr(dst_ | 0x80000000, davail); }
    result_ = (u32)sceUtilsBufferCopyWithRange(d ? d : dst, (int)davail, s ? s : src, (int)avail, (int)cmd_);
    status_ = 1;  // phase 1 finished
    char b[80]; snprintf(b, sizeof b, "kirk  command %u -> result %u", cmd_, result_); log_.add(b);
}

u32 Display::read32(u32 p) {
    if ((p & 0xFF) == 0x0C) return vcount;  // approximate vblank counter
    auto it = regs.find(p); return it == regs.end() ? 0 : it->second;
}
void Display::write32(u32 p, u32 v) { regs[p] = v; }

} // namespace orbit
