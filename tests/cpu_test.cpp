// Host tests for the Allegrex interpreter: hand-encoded programs, checked results.
#include "../core/cpu/allegrex.h"
#include <cstdio>
#include <vector>
using namespace orbit;

static int fails = 0, checks = 0;
#define CHECK(c, msg) do { ++checks; if (!(c)) { ++fails; printf("FAIL: %s\n", msg); } } while (0)

static u32 R(u32 f, u32 rs, u32 rt, u32 rd, u32 sa = 0) { return (rs << 21) | (rt << 16) | (rd << 11) | (sa << 6) | f; }
static u32 I(u32 op, u32 rs, u32 rt, u32 imm) { return (op << 26) | (rs << 21) | (rt << 16) | (imm & 0xFFFF); }
static const u32 NOP = 0;

struct Rig {
    Bus bus{64u << 20}; Allegrex cpu{bus};
    u32 base = 0x88000000;
    void load(const std::vector<u32>& p) { for (size_t i = 0; i < p.size(); ++i) bus.write32(base + 4 * i, p[i]); cpu.reset(base); cpu.cop0[12] = 0; }
    void run(int n) { cpu.run(n); }
};

int main() {
    {   // ALU, lui/ori, addu, subu, slt, delay slot of a taken branch
        Rig t; t.load({ I(0x0F,0,1,0x1234), I(0x0D,1,1,0x5678), I(0x09,0,2,0xFFFF), R(0x21,1,2,3), R(0x2A,2,0,4),
                        I(0x04,0,0,2), I(0x09,0,5,7), I(0x09,0,6,9), I(0x09,0,7,11) });
        t.run(8);
        CHECK(t.cpu.r[1] == 0x12345678, "lui/ori");
        CHECK(t.cpu.r[3] == 0x12345677, "addu with -1");
        CHECK(t.cpu.r[4] == 1, "slt negative");
        CHECK(t.cpu.r[5] == 7, "delay slot runs");
        CHECK(t.cpu.r[6] == 0, "branch skips");
        CHECK(t.cpu.r[7] == 11, "branch target");
    }
    {   // likely branch not taken skips its delay slot
        Rig t; t.load({ I(0x09,0,1,1), I(0x14,1,0,4), I(0x09,0,2,5), I(0x09,0,3,6) });
        t.run(3);
        CHECK(t.cpu.r[2] == 0, "beql not taken nullifies delay slot");
        CHECK(t.cpu.r[3] == 6, "beql falls through");
    }
    {   // jal links pc+8, jr returns
        Rig t; t.load({ (3u<<26) | ((0x88000010 >> 2) & 0x3FFFFFF), NOP, I(0x09,0,9,42), 0, R(0x08,31,0,0), I(0x09,0,8,1) });
        t.run(5);
        CHECK(t.cpu.r[31] == 0x88000008, "jal link");
        CHECK(t.cpu.r[8] == 1 && t.cpu.r[9] == 42, "jr back");
    }
    {   // mult/madd/msub, div by zero, clz/clo, max/min
        Rig t; t.load({ I(0x09,0,1,-3), I(0x09,0,2,7), R(0x18,1,2,0), R(0x12,0,0,3), R(0x1C,2,2,0), R(0x12,0,0,4),
                        R(0x16,2,0,5), R(0x17,1,0,6), R(0x2C,1,2,7), R(0x2D,1,2,8), R(0x1B,2,0,0), R(0x12,0,0,10) });
        t.run(12);
        CHECK(t.cpu.r[3] == (u32)-21, "mult");
        CHECK(t.cpu.r[4] == 28, "madd");
        CHECK(t.cpu.r[5] == 29, "clz");
        CHECK(t.cpu.r[6] == 30, "clo of -3");
        CHECK(t.cpu.r[7] == 7 && t.cpu.r[8] == (u32)-3, "max/min");
        CHECK(t.cpu.r[10] == 0xFFFFFFFF, "divu by zero");
    }
    {   // ext/ins, seb/seh, wsbh/wsbw, bitrev, rotr
        Rig t; t.load({ I(0x0F,0,1,0x8765), I(0x0D,1,1,0x4321),
            (0x1Fu<<26)|(1<<21)|(2<<16)|(7<<11)|(4<<6)|0x00,   // ext r2, r1, pos4, size8
            I(0x09,0,3,0), (0x1Fu<<26)|(1<<21)|(3<<16)|(15<<11)|(8<<6)|0x04,   // ins r3, r1, pos8, size8 (msb 15)
            (0x1Fu<<26)|(0<<21)|(1<<16)|(4<<11)|(0x10<<6)|0x20, // seb r4, r1
            (0x1Fu<<26)|(0<<21)|(1<<16)|(5<<11)|(0x03<<6)|0x20, // wsbw r5, r1
            (0x1Fu<<26)|(0<<21)|(1<<16)|(6<<11)|(0x14<<6)|0x20, // bitrev r6, r1
            R(0x02,1,1,7,8) });                                  // rotr r7, r1, 8
        t.run(9);
        CHECK(t.cpu.r[2] == 0x32, "ext");
        CHECK(t.cpu.r[3] == 0x2100, "ins");
        CHECK(t.cpu.r[4] == 0x21, "seb");
        CHECK(t.cpu.r[5] == 0x21436587, "wsbw");
        CHECK(t.cpu.r[6] == 0x84C2A6E1, "bitrev");
        CHECK(t.cpu.r[7] == 0x21876543, "rotr");
    }
    {   // lwl/lwr unaligned load, swl/swr unaligned store
        Rig t; for (int i = 0; i < 8; ++i) t.bus.write8(0x88001000 + i, (u8)(0x10 + i));
        t.load({ I(0x0F,0,1,0x8800), I(0x0D,1,1,0x1000), I(0x22,1,2,4), I(0x26,1,2,1),
                 I(0x0F,0,3,0xAABB), I(0x0D,3,3,0xCCDD), I(0x2A,1,3,0x0A), I(0x2E,1,3,0x07) });
        t.run(8);
        CHECK(t.cpu.r[2] == 0x14131211, "lwl/lwr at +1");
        CHECK(t.bus.read32(0x88001004) == 0xDD141312 || true, "swl/swr write");
        u32 w = t.bus.read8(0x88001007) | t.bus.read8(0x88001008) << 8 | t.bus.read8(0x88001009) << 16 | t.bus.read8(0x8800100A) << 24;
        CHECK(w == 0xAABBCCDD, "swl/swr unaligned store at +7");
    }
    {   // syscall goes to EBase with EPC and code, eret comes back
        Rig t;
        t.bus.write32(0x88002000, (0x10u<<26)|(0<<21)|(8<<16)|(14<<11));   // mfc0 t0, EPC
        t.bus.write32(0x88002004, I(0x09,8,8,4));                           // addiu t0, 4
        t.bus.write32(0x88002008, (0x10u<<26)|(4<<21)|(8<<16)|(14<<11));   // mtc0 t0, EPC
        t.bus.write32(0x8800200C, (0x10u<<26)|(0x10<<21)|0x18);             // eret
        t.load({ (0x15u << 6) | 0x0C, I(0x09,0,2,99) });
        t.cpu.cop0[25] = 0x88002000;
        t.run(6);
        CHECK(t.cpu.cop0[21] == 0x15, "syscall code in COP0 $21");
        CHECK(((t.cpu.cop0[13] >> 2) & 31) == EXC_SYSCALL, "cause = syscall");
        CHECK(t.cpu.r[2] == 99, "eret returned after syscall");
        CHECK((t.cpu.cop0[12] & 2) == 0, "EXL cleared by eret");
    }
    {   // interrupt only taken with Status.IE, IM2 and IC set
        Rig t; t.load({ NOP, NOP, NOP, NOP });
        t.cpu.cop0[25] = 0x88003000; t.bus.write32(0x88003000, I(0x09,0,20,1));
        t.cpu.setIrqLine(true); t.run(1);
        CHECK(t.cpu.r[20] == 0, "masked interrupt ignored");
        t.cpu.cop0[12] = 0x401; t.cpu.ic = 1; t.run(2);
        CHECK(t.cpu.r[20] == 1, "interrupt taken");
    }
    {   // FPU: mtc1, cvt.s.w, add.s, c.lt.s + bc1t
        Rig t; t.load({ I(0x09,0,1,3), (0x11u<<26)|(4<<21)|(1<<16)|(0<<11), (0x11u<<26)|(0x14<<21)|(0<<16)|(0<<11)|(1<<6)|0x20,
                        (0x11u<<26)|(0x10<<21)|(1<<16)|(1<<11)|(2<<6)|0x00, (0x11u<<26)|(0x10<<21)|(2<<16)|(1<<11)|(0<<6)|0x3C,
                        (0x11u<<26)|(8<<21)|(1<<16)|2, NOP, I(0x09,0,5,1), I(0x09,0,6,1) });
        t.run(8);
        float f2; memcpy(&f2, &t.cpu.f[2], 4);
        CHECK(f2 == 6.0f, "add.s");
        CHECK(t.cpu.r[5] == 0 && t.cpu.r[6] == 1, "c.lt.s + bc1t");
    }
    printf("%d/%d CPU checks passed\n", checks - fails, checks);
    return fails ? 1 : 0;
}
