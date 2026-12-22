// Orbit PSP core - Allegrex CPU (MIPS32 R2 subset + Sony Allegrex extensions + FPU).
// Interpreter. Branch delay slots, likely branches, exceptions and interrupts follow
// the real core: EPC/BD handling, Status.EXL, exception vector at COP0 EBase ($25).
#pragma once
#include "../mem/bus.h"
#include <functional>
#include <string>

namespace orbit {

enum ExcCode : u32 { EXC_INT = 0, EXC_ADEL = 4, EXC_ADES = 5, EXC_SYSCALL = 8, EXC_BREAK = 9, EXC_RI = 10, EXC_CPU = 11, EXC_OV = 12 };

class Allegrex {
public:
    explicit Allegrex(Bus& bus) : bus(bus) { reset(0xBFC00000); }

    void reset(u32 pcStart);
    // Runs up to `count` instructions. Returns instructions executed.
    u64 run(u64 count);
    void step();

    // Interrupt line from the PSP interrupt controller (wired to Cause.IP2).
    void setIrqLine(bool on);

    // State (public for debugger, boot code and tests).
    u32 r[32]{};
    u32 pc = 0, npc = 0;
    u32 hi = 0, lo = 0;
    u32 f[32]{};        // FPU registers as raw bits
    u32 fcr31 = 0;
    bool fcc = false;   // FPU condition bit
    u32 cop0[32]{};     // state registers (mfc0/mtc0)
    u32 cop0c[32]{};    // control registers (cfc0/ctc0)
    u32 ic = 0;         // Allegrex interrupt-control register (mfic/mtic)
    bool ll = false;
    bool halted = false;
    u64 cycles = 0;

    // Set when the core meets something it cannot run yet (VFPU, unknown op).
    bool stopped = false;
    // run() returns early when the next instruction is at this address (the boot
    // code uses it to see a module's start function return).
    u32 breakAt = 0xFFFFFFFF;
    bool hitBreak = false;
    std::string stopReason;
    // Called on every exception, before the jump to the handler (for the boot log).
    std::function<void(u32 code, u32 pc, u32 bad)> onException;

    Bus& bus;
    u32 curPc() const { return curPc_; }

private:
    void exec(u32 ins);
    void execSpecial(u32 ins);
    void execRegimm(u32 ins);
    void execCop0(u32 ins);
    void execCop1(u32 ins);
    void execSpecial3(u32 ins);
    void exception(u32 code, u32 badVaddr = 0, bool setBad = false);
    void branch(bool take, u32 target, bool likely, bool link = false, u32 linkReg = 31);
    void unimplemented(u32 ins, const char* what);
    bool checkInterrupt();

    bool inDelay_ = false;   // currently executing a delay-slot instruction
    bool nextIsDelay_ = false;
    u32 curPc_ = 0;          // address of the instruction being executed
};

} // namespace orbit
