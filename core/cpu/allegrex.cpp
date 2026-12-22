#include "allegrex.h"
#include <cmath>
#include <cstring>
#include <cstdio>

namespace orbit {

#define RS ((ins >> 21) & 31)
#define RT ((ins >> 16) & 31)
#define RD ((ins >> 11) & 31)
#define SA ((ins >> 6) & 31)
#define FUNCT (ins & 63)
#define IMM ((s32)(s16)(ins & 0xFFFF))
#define UIMM (ins & 0xFFFF)

static inline float asF(u32 v) { float f; memcpy(&f, &v, 4); return f; }
static inline u32 asU(float f) { u32 v; memcpy(&v, &f, 4); return v; }

void Allegrex::reset(u32 pcStart) {
    memset(r, 0, sizeof r); memset(f, 0, sizeof f);
    memset(cop0, 0, sizeof cop0); memset(cop0c, 0, sizeof cop0c);
    hi = lo = 0; fcr31 = 0; fcc = false; ic = 0; ll = false;
    pc = pcStart; npc = pcStart + 4;
    cop0[12] = 0x20000004;  // Status: ERL set at reset, COP1 usable bit kept for kernel
    cop0[22] = 0;           // CPUID: main CPU (Media Engine reads 1)
    halted = stopped = false; stopReason.clear();
    inDelay_ = nextIsDelay_ = false; cycles = 0;
}

void Allegrex::setIrqLine(bool on) {
    if (on) cop0[13] |= (1u << 10); else cop0[13] &= ~(1u << 10);
}

bool Allegrex::checkInterrupt() {
    if (nextIsDelay_) return false;
    u32 st = cop0[12];
    if (!(st & 1) || (st & 6) || ic == 0) return false;
    if ((cop0[13] & st & 0xFF00) == 0) return false;
    halted = false;
    curPc_ = pc; inDelay_ = false;
    exception(EXC_INT);
    return true;
}

void Allegrex::exception(u32 code, u32 bad, bool setBad) {
    if (onException) onException(code, curPc_, bad);
    u32& st = cop0[12];
    u32& cause = cop0[13];
    if (!(st & 2)) {
        if (inDelay_) { cop0[14] = curPc_ - 4; cause |= 0x80000000u; }
        else { cop0[14] = curPc_; cause &= ~0x80000000u; }
    }
    cause = (cause & ~0x7Cu) | ((code & 31) << 2);
    if (setBad) cop0[8] = bad;
    st |= 2;  // EXL
    u32 vec = cop0[25];
    pc = vec; npc = vec + 4;
    nextIsDelay_ = false;
}

void Allegrex::unimplemented(u32 ins, const char* what) {
    char buf[160];
    snprintf(buf, sizeof buf, "CPU stopped at %08X: %s (opcode %08X)", curPc_, what, ins);
    stopReason = buf; stopped = true;
}

void Allegrex::branch(bool take, u32 target, bool likely, bool link, u32 linkReg) {
    if (link) r[linkReg] = curPc_ + 8;
    if (take) { npc = target; nextIsDelay_ = true; }
    else if (likely) { pc = npc; npc += 4; }   // skip the delay slot
    else nextIsDelay_ = true;
}

u64 Allegrex::run(u64 count) {
    u64 n = 0;
    while (n < count && !stopped) {
        if (halted) { if (!checkInterrupt()) { cycles += count - n; break; } }
        if (pc == breakAt && !nextIsDelay_) { hitBreak = true; break; }
        step(); ++n;
    }
    return n;
}

void Allegrex::step() {
    if (checkInterrupt()) return;
    curPc_ = pc;
    inDelay_ = nextIsDelay_;
    nextIsDelay_ = false;
    if (pc & 3) { exception(EXC_ADEL, pc, true); return; }
    const u8* ip = bus.ptr(pc, 4);
    if (!ip) { unimplemented(0, "the program jumped to an address with no memory"); return; }
    u32 ins; memcpy(&ins, ip, 4);
    pc = npc; npc += 4;
    exec(ins);
    r[0] = 0;
    ++cycles;
    // Count/Compare timer (IP7).
    cop0[9] += 1;
    if (cop0[11] && cop0[9] == cop0[11]) cop0[13] |= (1u << 15);
}

void Allegrex::exec(u32 ins) {
    u32 op = ins >> 26;
    switch (op) {
    case 0x00: execSpecial(ins); break;
    case 0x01: execRegimm(ins); break;
    case 0x02: branch(true, (curPc_ & 0xF0000000) | ((ins & 0x3FFFFFF) << 2), false); break;
    case 0x03: branch(true, (curPc_ & 0xF0000000) | ((ins & 0x3FFFFFF) << 2), false, true); break;
    case 0x04: branch(r[RS] == r[RT], curPc_ + 4 + (IMM << 2), false); break;
    case 0x05: branch(r[RS] != r[RT], curPc_ + 4 + (IMM << 2), false); break;
    case 0x06: branch((s32)r[RS] <= 0, curPc_ + 4 + (IMM << 2), false); break;
    case 0x07: branch((s32)r[RS] > 0, curPc_ + 4 + (IMM << 2), false); break;
    case 0x08: {  // addi (trap on overflow)
        s32 a = (s32)r[RS], b = IMM; s64 s = (s64)a + b;
        if (s != (s32)s) { exception(EXC_OV); break; }
        r[RT] = (u32)s; break;
    }
    case 0x09: r[RT] = r[RS] + IMM; break;
    case 0x0A: r[RT] = (s32)r[RS] < IMM; break;
    case 0x0B: r[RT] = r[RS] < (u32)IMM; break;
    case 0x0C: r[RT] = r[RS] & UIMM; break;
    case 0x0D: r[RT] = r[RS] | UIMM; break;
    case 0x0E: r[RT] = r[RS] ^ UIMM; break;
    case 0x0F: r[RT] = UIMM << 16; break;
    case 0x10: execCop0(ins); break;
    case 0x11: execCop1(ins); break;
    case 0x14: branch(r[RS] == r[RT], curPc_ + 4 + (IMM << 2), true); break;
    case 0x15: branch(r[RS] != r[RT], curPc_ + 4 + (IMM << 2), true); break;
    case 0x16: branch((s32)r[RS] <= 0, curPc_ + 4 + (IMM << 2), true); break;
    case 0x17: branch((s32)r[RS] > 0, curPc_ + 4 + (IMM << 2), true); break;
    case 0x1C:  // Allegrex SPECIAL2
        switch (FUNCT) {
        case 0x00: halted = true; break;                 // halt
        case 0x24: r[RT] = ic; break;                    // mfic
        case 0x26: ic = r[RT]; break;                    // mtic
        default: unimplemented(ins, "SPECIAL2");
        }
        break;
    case 0x1F: execSpecial3(ins); break;
    case 0x20: r[RT] = (s32)(s8)bus.read8(r[RS] + IMM); break;
    case 0x21: { u32 a = r[RS] + IMM; if (a & 1) { exception(EXC_ADEL, a, true); break; } r[RT] = (s32)(s16)bus.read16(a); break; }
    case 0x22: {  // lwl
        u32 a = r[RS] + IMM, sh = (a & 3) * 8;
        u32 w = bus.read32(a & ~3u);
        u32 mask = 0x00FFFFFFu >> sh;
        r[RT] = (r[RT] & mask) | (w << (24 - sh));
        break;
    }
    case 0x23: { u32 a = r[RS] + IMM; if (a & 3) { exception(EXC_ADEL, a, true); break; } r[RT] = bus.read32(a); break; }
    case 0x24: r[RT] = bus.read8(r[RS] + IMM); break;
    case 0x25: { u32 a = r[RS] + IMM; if (a & 1) { exception(EXC_ADEL, a, true); break; } r[RT] = bus.read16(a); break; }
    case 0x26: {  // lwr
        u32 a = r[RS] + IMM, sh = (a & 3) * 8;
        u32 w = bus.read32(a & ~3u);
        u32 mask = sh ? (0xFFFFFFFFu << (32 - sh)) : 0;
        r[RT] = (r[RT] & mask) | (w >> sh);
        break;
    }
    case 0x28: bus.write8(r[RS] + IMM, (u8)r[RT]); break;
    case 0x29: { u32 a = r[RS] + IMM; if (a & 1) { exception(EXC_ADES, a, true); break; } bus.write16(a, (u16)r[RT]); break; }
    case 0x2A: {  // swl
        u32 a = r[RS] + IMM, sh = (a & 3) * 8;
        u32 w = bus.read32(a & ~3u);
        u32 mask = sh == 24 ? 0 : (0xFFFFFFFFu << (sh + 8));
        bus.write32(a & ~3u, (w & mask) | (r[RT] >> (24 - sh)));
        break;
    }
    case 0x2B: { u32 a = r[RS] + IMM; if (a & 3) { exception(EXC_ADES, a, true); break; } bus.write32(a, r[RT]); break; }
    case 0x2E: {  // swr
        u32 a = r[RS] + IMM, sh = (a & 3) * 8;
        u32 w = bus.read32(a & ~3u);
        u32 mask = 0xFFFFFFFFu >> (32 - sh); if (sh == 0) mask = 0;
        bus.write32(a & ~3u, (w & mask) | (r[RT] << sh));
        break;
    }
    case 0x2F: break;  // cache: no cache model needed for correctness here
    case 0x30: { u32 a = r[RS] + IMM; r[RT] = bus.read32(a); ll = true; break; }
    case 0x31: { u32 a = r[RS] + IMM; if (a & 3) { exception(EXC_ADEL, a, true); break; } f[RT] = bus.read32(a); break; }
    case 0x38: { u32 a = r[RS] + IMM; if (ll) { bus.write32(a, r[RT]); r[RT] = 1; } else r[RT] = 0; ll = false; break; }
    case 0x39: { u32 a = r[RS] + IMM; if (a & 3) { exception(EXC_ADES, a, true); break; } bus.write32(a, f[RT]); break; }
    case 0x12: case 0x18: case 0x19: case 0x1B: case 0x32: case 0x34: case 0x35: case 0x36: case 0x37:
    case 0x3A: case 0x3C: case 0x3D: case 0x3E: case 0x3F:
        unimplemented(ins, "VFPU instruction (next stage)"); break;
    default: exception(EXC_RI); break;
    }
}

void Allegrex::execSpecial(u32 ins) {
    switch (FUNCT) {
    case 0x00: r[RD] = r[RT] << SA; break;
    case 0x02: r[RD] = (RS == 1) ? ((r[RT] >> SA) | (r[RT] << ((32 - SA) & 31))) : (r[RT] >> SA); break;  // srl / rotr
    case 0x03: r[RD] = (u32)((s32)r[RT] >> SA); break;
    case 0x04: r[RD] = r[RT] << (r[RS] & 31); break;
    case 0x06: { u32 s = r[RS] & 31; r[RD] = (SA == 1) ? ((r[RT] >> s) | (r[RT] << ((32 - s) & 31))) : (r[RT] >> s); break; }
    case 0x07: r[RD] = (u32)((s32)r[RT] >> (r[RS] & 31)); break;
    case 0x08: branch(true, r[RS], false); break;                      // jr
    case 0x09: { u32 t = r[RS]; branch(true, t, false, true, RD); break; }  // jalr
    case 0x0A: if (r[RT] == 0) r[RD] = r[RS]; break;                   // movz
    case 0x0B: if (r[RT] != 0) r[RD] = r[RS]; break;                   // movn
    case 0x0C: cop0[21] = (ins >> 6) & 0xFFFFF; exception(EXC_SYSCALL); break;
    case 0x0D: exception(EXC_BREAK); break;
    case 0x0F: break;                                                  // sync
    case 0x10: r[RD] = hi; break;
    case 0x11: hi = r[RS]; break;
    case 0x12: r[RD] = lo; break;
    case 0x13: lo = r[RS]; break;
    case 0x16: r[RD] = r[RS] ? __builtin_clz(r[RS]) : 32; break;       // clz
    case 0x17: r[RD] = ~r[RS] ? __builtin_clz(~r[RS]) : 32; break;     // clo
    case 0x18: { s64 p = (s64)(s32)r[RS] * (s32)r[RT]; lo = (u32)p; hi = (u32)(p >> 32); break; }
    case 0x19: { u64 p = (u64)r[RS] * r[RT]; lo = (u32)p; hi = (u32)(p >> 32); break; }
    case 0x1A: {
        s32 a = (s32)r[RS], b = (s32)r[RT];
        if (b == 0) { lo = a < 0 ? 1 : 0xFFFFFFFF; hi = (u32)a; }
        else if (a == (s32)0x80000000 && b == -1) { lo = 0x80000000; hi = 0; }
        else { lo = (u32)(a / b); hi = (u32)(a % b); }
        break;
    }
    case 0x1B: {
        u32 a = r[RS], b = r[RT];
        if (b == 0) { lo = 0xFFFFFFFF; hi = a; } else { lo = a / b; hi = a % b; }
        break;
    }
    case 0x1C: { s64 acc = ((s64)hi << 32) | lo; acc += (s64)(s32)r[RS] * (s32)r[RT]; lo = (u32)acc; hi = (u32)((u64)acc >> 32); break; }
    case 0x1D: { u64 acc = ((u64)hi << 32) | lo; acc += (u64)r[RS] * r[RT]; lo = (u32)acc; hi = (u32)(acc >> 32); break; }
    case 0x2E: { s64 acc = ((s64)hi << 32) | lo; acc -= (s64)(s32)r[RS] * (s32)r[RT]; lo = (u32)acc; hi = (u32)((u64)acc >> 32); break; }
    case 0x2F: { u64 acc = ((u64)hi << 32) | lo; acc -= (u64)r[RS] * r[RT]; lo = (u32)acc; hi = (u32)(acc >> 32); break; }
    case 0x20: { s64 s = (s64)(s32)r[RS] + (s32)r[RT]; if (s != (s32)s) { exception(EXC_OV); break; } r[RD] = (u32)s; break; }
    case 0x21: r[RD] = r[RS] + r[RT]; break;
    case 0x22: { s64 s = (s64)(s32)r[RS] - (s32)r[RT]; if (s != (s32)s) { exception(EXC_OV); break; } r[RD] = (u32)s; break; }
    case 0x23: r[RD] = r[RS] - r[RT]; break;
    case 0x24: r[RD] = r[RS] & r[RT]; break;
    case 0x25: r[RD] = r[RS] | r[RT]; break;
    case 0x26: r[RD] = r[RS] ^ r[RT]; break;
    case 0x27: r[RD] = ~(r[RS] | r[RT]); break;
    case 0x2A: r[RD] = (s32)r[RS] < (s32)r[RT]; break;
    case 0x2B: r[RD] = r[RS] < r[RT]; break;
    case 0x2C: r[RD] = (s32)r[RS] > (s32)r[RT] ? r[RS] : r[RT]; break;  // max
    case 0x2D: r[RD] = (s32)r[RS] < (s32)r[RT] ? r[RS] : r[RT]; break;  // min
    default: exception(EXC_RI); break;
    }
}

void Allegrex::execRegimm(u32 ins) {
    s32 v = (s32)r[RS];
    u32 t = curPc_ + 4 + (IMM << 2);
    switch (RT) {
    case 0x00: branch(v < 0, t, false); break;
    case 0x01: branch(v >= 0, t, false); break;
    case 0x02: branch(v < 0, t, true); break;
    case 0x03: branch(v >= 0, t, true); break;
    case 0x10: branch(v < 0, t, false, true); break;
    case 0x11: branch(v >= 0, t, false, true); break;
    case 0x12: branch(v < 0, t, true, true); break;
    case 0x13: branch(v >= 0, t, true, true); break;
    default: exception(EXC_RI); break;
    }
}

void Allegrex::execCop0(u32 ins) {
    switch (RS) {
    case 0x00: r[RT] = cop0[RD]; break;          // mfc0
    case 0x02: r[RT] = cop0c[RD]; break;         // cfc0
    case 0x04:                                   // mtc0
        if (RD == 11) cop0[13] &= ~(1u << 15);   // writing Compare clears the timer interrupt
        if (RD == 13) { cop0[13] = (cop0[13] & ~0x300u) | (r[RT] & 0x300u); break; }  // only SW IP bits writable
        cop0[RD] = r[RT]; break;
    case 0x06: cop0c[RD] = r[RT]; break;         // ctc0
    case 0x10:
        if (FUNCT == 0x18) {                     // eret
            u32& st = cop0[12];
            if (st & 4) { pc = cop0[30]; st &= ~4u; }
            else { pc = cop0[14]; st &= ~2u; }
            npc = pc + 4; ll = false; nextIsDelay_ = false;
        } else unimplemented(ins, "COP0 function");
        break;
    default: unimplemented(ins, "COP0 op");
    }
}

void Allegrex::execCop1(u32 ins) {
    u32 fs = RD, ft = RT, fd = SA;
    switch (RS) {
    case 0x00: r[RT] = f[fs]; return;                     // mfc1
    case 0x02: r[RT] = (fs == 31) ? ((fcr31 & ~(1u << 23)) | (fcc ? (1u << 23) : 0)) : (fs == 0 ? 0x00003351 : 0); return;  // cfc1
    case 0x04: f[fs] = r[RT]; return;                     // mtc1
    case 0x06: if (fs == 31) { fcr31 = r[RT]; fcc = (r[RT] >> 23) & 1; } return;  // ctc1
    case 0x08: {                                          // bc1
        u32 t = curPc_ + 4 + (IMM << 2);
        switch (RT) {
        case 0: branch(!fcc, t, false); break;
        case 1: branch(fcc, t, false); break;
        case 2: branch(!fcc, t, true); break;
        case 3: branch(fcc, t, true); break;
        }
        return;
    }
    case 0x10: break;  // single precision, handled below
    case 0x14:
        if (FUNCT == 0x20) { f[fd] = asU((float)(s32)f[fs]); return; }  // cvt.s.w
        unimplemented(ins, "FPU W format"); return;
    default: unimplemented(ins, "FPU op"); return;
    }
    float a = asF(f[fs]), b = asF(f[ft]);
    switch (FUNCT) {
    case 0x00: f[fd] = asU(a + b); break;
    case 0x01: f[fd] = asU(a - b); break;
    case 0x02: f[fd] = asU(a * b); break;
    case 0x03: f[fd] = asU(a / b); break;
    case 0x04: f[fd] = asU(sqrtf(a)); break;
    case 0x05: f[fd] = f[fs] & 0x7FFFFFFF; break;
    case 0x06: f[fd] = f[fs]; break;
    case 0x07: f[fd] = f[fs] ^ 0x80000000; break;
    case 0x0C: f[fd] = (u32)(s32)rintf(a); break;
    case 0x0D: f[fd] = (u32)(s32)truncf(a); break;
    case 0x0E: f[fd] = (u32)(s32)ceilf(a); break;
    case 0x0F: f[fd] = (u32)(s32)floorf(a); break;
    case 0x24: {  // cvt.w.s uses the rounding mode in FCR31
        float rr;
        switch (fcr31 & 3) { case 0: rr = rintf(a); break; case 1: rr = truncf(a); break; case 2: rr = ceilf(a); break; default: rr = floorf(a); }
        f[fd] = (std::isnan(a) || rr >= 2147483648.0f || rr < -2147483648.0f) ? 0x7FFFFFFF : (u32)(s32)rr;
        break;
    }
    default:
        if (FUNCT >= 0x30) {
            u32 c = FUNCT & 15; bool un = std::isnan(a) || std::isnan(b);
            bool res = ((c & 1) && un) || ((c & 2) && !un && a == b) || ((c & 4) && !un && a < b);
            fcc = res;
        } else unimplemented(ins, "FPU single op");
    }
}

static u32 bitrev(u32 v) {
    v = ((v >> 1) & 0x55555555) | ((v & 0x55555555) << 1);
    v = ((v >> 2) & 0x33333333) | ((v & 0x33333333) << 2);
    v = ((v >> 4) & 0x0F0F0F0F) | ((v & 0x0F0F0F0F) << 4);
    v = ((v >> 8) & 0x00FF00FF) | ((v & 0x00FF00FF) << 8);
    return (v >> 16) | (v << 16);
}

void Allegrex::execSpecial3(u32 ins) {
    switch (FUNCT) {
    case 0x00: {  // ext
        u32 pos = SA, size = RD + 1;
        u32 mask = size >= 32 ? 0xFFFFFFFFu : ((1u << size) - 1);
        r[RT] = (r[RS] >> pos) & mask; break;
    }
    case 0x04: {  // ins
        u32 pos = SA, size = RD + 1 - pos;
        u32 mask = (size >= 32 ? 0xFFFFFFFFu : ((1u << size) - 1)) << pos;
        r[RT] = (r[RT] & ~mask) | ((r[RS] << pos) & mask); break;
    }
    case 0x20:
        switch (SA) {
        case 0x02: { u32 v = r[RT]; r[RD] = ((v & 0x00FF00FF) << 8) | ((v >> 8) & 0x00FF00FF); break; }  // wsbh
        case 0x03: r[RD] = __builtin_bswap32(r[RT]); break;   // wsbw
        case 0x10: r[RD] = (s32)(s8)r[RT]; break;              // seb
        case 0x14: r[RD] = bitrev(r[RT]); break;               // bitrev
        case 0x18: r[RD] = (s32)(s16)r[RT]; break;             // seh
        default: exception(EXC_RI);
        }
        break;
    default: exception(EXC_RI); break;
    }
}

} // namespace orbit
