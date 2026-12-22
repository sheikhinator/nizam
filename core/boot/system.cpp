#include "system.h"
#include <algorithm>
#include <cstdio>
#include <fstream>

namespace orbit {

std::string hex(u32 v) { char b[12]; snprintf(b, sizeof b, "%08X", v); return b; }

static bool readFile(const std::string& p, std::vector<u8>& out) {
    std::ifstream f(p, std::ios::binary); if (!f) return false;
    out.assign(std::istreambuf_iterator<char>(f), {}); return true;
}

System::System() : bus(64u << 20), cpu(bus) {
    io_ = std::make_unique<IoLatch>(log);
    sysreg_ = std::make_unique<SysReg>(bus.ramSize());
    systime_ = std::make_unique<SysTime>();
    kirk_ = std::make_unique<Kirk>(bus, log);
    display_ = std::make_unique<Display>();
    memprot_ = std::make_unique<Storage>("memprot");
    bus.mapDevice(0x1C000000, 0x1C000100, memprot_.get());
    bus.mapDevice(0x1C100000, 0x1C101000, sysreg_.get());
    bus.mapDevice(0x1C600000, 0x1C600010, systime_.get());
    bus.mapDevice(0x1DE00000, 0x1DE00100, kirk_.get());
    bus.mapDevice(0x1E740000, 0x1E740100, display_.get());
    bus.mapDevice(Bus::kIoBase, Bus::kIoEnd, io_.get());   // everything else: latch + log
    cpu.onException = [this](u32 code, u32 pc, u32 bad) {
        ++exceptions;
        if (exceptions > 40) { if (exceptions == 41) log.add("cpu   more exceptions follow; not listing each one"); return; }
        static const char* names[32] = { "interrupt", "", "", "", "bad read address", "bad write address", "", "", "system call",
            "breakpoint", "unknown instruction", "coprocessor not usable", "arithmetic overflow" };
        const char* n = code < 32 && names[code] && names[code][0] ? names[code] : "exception";
        std::string line = std::string("cpu   ") + n + " at " + hex(pc);
        if (code == EXC_ADEL || code == EXC_ADES) line += " (address " + hex(bad) + ")";
        if (code == EXC_RI) line += " (opcode " + hex(bus.read32(pc)) + ")";
        if (code == EXC_SYSCALL) line += " (call " + hex(cpu.cop0[21]) + ")";
        line += ", handler " + hex(cpu.cop0[25]);
        log.add(line);
    };
    bus.onUnmapped = [this](const char* what, u32 a, u32 v) {
        if (bus.unmappedCount < 200) log.add(std::string("bus   ") + what + " outside memory at " + hex(a) + " (" + hex(v) + ")");
    };
}

// pspbtcnf layout: header, mode table (32-byte entries), module table (32-byte entries), names.
bool System::parseBtcnf(const std::string& path, int modeFlag) {
    std::vector<u8> f;
    if (!readFile(path, f) || f.size() < 0x40) { log.add("boot  missing " + path); return false; }
    auto u32at = [&](size_t o) { u32 v = 0; if (o + 4 <= f.size()) memcpy(&v, &f[o], 4); return v; };
    auto u16at = [&](size_t o) { u16 v = 0; if (o + 2 <= f.size()) memcpy(&v, &f[o], 2); return v; };
    if (u32at(0) != 0x0F803001) { log.add("boot  boot config has the wrong signature"); return false; }
    u32 modStart = u32at(0x20), nMods = u32at(0x24), nameStart = u32at(0x30);
    modules.clear();
    for (u32 i = 0; i < nMods; ++i) {
        size_t e = modStart + i * 32;
        u16 flags = u16at(e + 8);
        if (!(flags & modeFlag)) continue;
        BootModule m;
        size_t so = nameStart + u32at(e);
        while (so < f.size() && f[so]) m.path.push_back((char)f[so++]);
        m.flags = flags; m.loadMode = f[e + 10];
        modules.push_back(m);
    }
    log.add("boot  " + std::to_string(modules.size()) + " system modules listed for the XMB");
    return !modules.empty();
}

bool System::boot(const std::string& f0, int model) {
    booted = false;
    const char* cfg = model == 1000 ? "/kd/pspbtcnf.bin" : model == 2000 ? "/kd/pspbtcnf_02g.bin" : "/kd/pspbtcnf_03g.bin";
    log.add(std::string("boot  hybrid start, PSP-") + std::to_string(model) + ", " + (bus.ramSize() >> 20 == 64 ? "64" : "32") + " MB");
    if (!parseBtcnf(f0 + cfg, 0x01)) return false;

    // Kernel memory starts at 0x88000000. sysmem and loadcore are placed and
    // relocated the way the boot loader does; every other module is handed to
    // loadcore as its original file so Sony's own loader decrypts and links it.
    // The boot loader (reboot.bin) places sysmem, calls its start function with a
    // configuration block, then places loadcore where sysmem made room for it and
    // starts it with the boot info. Every other module stays as its original file
    // for loadcore to decrypt and link. We do the boot loader's part here.
    u32 rawCursor = 0x88400000;
    std::string sysmemPath;
    for (auto& m : modules) {
        std::vector<u8> data;
        std::string rel = m.path[0] == '/' ? m.path : "/" + m.path;
        if (!readFile(f0 + rel, data)) { log.add("boot  can't find " + m.path); continue; }
        if (m.path.find("sysmem.prx") != std::string::npos) { sysmemFile_ = data; sysmemPath = m.path; continue; }
        if (m.path.find("loadcore.prx") != std::string::npos) { loadcoreFile_ = data; loadcorePath_ = m.path; continue; }
        if (!bus.copyIn(rawCursor, data.data(), (u32)data.size())) { log.add("boot  out of memory placing " + m.path); return false; }
        m.addr = rawCursor; m.size = (u32)data.size();
        rawCursor = (rawCursor + (u32)data.size() + 0x3F) & ~0x3Fu;
    }
    if (sysmemFile_.empty() || loadcoreFile_.empty()) { log.add("boot  sysmem/loadcore not found in the boot list"); return false; }
    log.add("boot  " + std::to_string(modules.size() - 2) + " other modules placed at " + hex(0x88400000) + "-" + hex(rawCursor) + " for loadcore");

    sysmem_ = loadPrx(bus, sysmemFile_, 0x88000000, true);
    if (!sysmem_.ok) { log.add("load  " + sysmemPath + " failed: " + sysmem_.error); return false; }
    logModule(sysmem_, sysmemPath);
    for (auto& m : modules) if (m.path == sysmemPath) { m.addr = sysmem_.base; m.size = sysmem_.size; }

    // SceLoadCoreBootInfo (128 bytes) followed by the module table (32 bytes each).
    u32 info = kBootInfo, table = info + 0x80, strings = table + 32 * (u32)modules.size();
    std::vector<u8> zero(0x80, 0); bus.copyIn(info, zero.data(), 0x80);
    for (size_t i = 0; i < modules.size(); ++i) {
        u32 e = table + 32 * (u32)i;
        bus.copyIn(strings, modules[i].path.c_str(), (u32)modules[i].path.size() + 1);
        bus.write32(e + 0, strings); bus.write32(e + 4, modules[i].addr); bus.write32(e + 8, modules[i].size);
        bus.write32(e + 12, 0); bus.write32(e + 16, modules[i].flags); bus.write32(e + 20, modules[i].loadMode);
        bus.write32(e + 24, 0); bus.write32(e + 28, 0);
        strings += (u32)modules[i].path.size() + 1;
    }
    bus.write32(info + 0, 0x88000000);
    bus.write32(info + 4, bus.ramSize());
    bus.write32(info + 8, 2);                                  // sysmem + loadcore come from the boot loader
    bus.write32(info + 12, (u32)modules.size());
    bus.write32(info + 16, table);
    bus.write32(info + 48, 0x06060110);                        // build version tag for 6.61
    bus.copyIn(strings, cfg, (u32)strlen(cfg) + 1);
    bus.write32(info + 56, strings);
    for (size_t i = 0; i < modules.size(); ++i) if (modules[i].path == loadcorePath_) loadcoreEntry_ = table + 32 * (u32)i;

    // Scratch area for the boot loader's own blocks.
    std::vector<u8> clear(0x1000, 0); bus.copyIn(kScratch, clear.data(), (u32)clear.size());
    bus.write32(kPutchar, 0x03E00008); bus.write32(kPutchar + 4, 0);   // debug putchar: jr ra; nop
    bus.write32(kTrap, 0x0000000D);                                    // never run: the CPU stops before it

    // SysMemConfig, as the boot loader fills it.
    const u32 hwModel = model == 1000 ? 0 : model == 2000 ? 1 : 2;
    bus.write32(kSysMemCfg + 4, 0x88000000);      // memory base
    bus.write32(kSysMemCfg + 12, 3);
    bus.write32(kSysMemCfg + 16, 6);
    bus.write32(kSysMemCfg + 20, hwModel);        // 0 = PSP-1000, 1 = 2000, 2 = 3000
    bus.write32(kSysMemCfg + 24, 0);
    bus.write32(kSysMemCfg + 60, 0);              // switches (retail: none)
    bus.write32(kSysMemCfg + 64, 0);
    bus.write32(kSysMemCfg + 68, 0);
    bus.write32(kSysMemCfg + 72, 0);              // protected blocks: none
    bus.write32(kSysMemCfg + 76, kProtects);
    bus.write32(kSysMemCfg + 80, kPutchar);
    bus.write32(kSysMemCfg + 84, (u32)loadcoreFile_.size() + 0x10000);   // room for loadcore
    bus.write32(kSysMemCfg + 88, kThreadCfg);
    bus.write32(kSysMemCfg + 96, bus.ramSize());
    bus.write32(kSysMemCfg + 100, 0x1F2E3D4C);    // random seed
    bus.write32(kThreadCfg + 48, 0x1F2E3D4C);

    // Start sysmem's start function: a0 = size of the block, a1 = the block.
    cpu.reset(sysmem_.entry);
    cpu.cop0[12] = 0x20000000;   // Status: kernel mode, interrupts off, COP1 usable
    cpu.r[4] = 4;
    cpu.r[5] = kSysMemCfg;
    cpu.r[28] = sysmem_.gp;
    cpu.r[29] = kBootStack;
    cpu.r[31] = kTrap;
    cpu.breakAt = kTrap;
    stage_ = 1;
    log.add("cpu   starting sysmem at " + hex(sysmem_.entry) + " with its configuration block");
    booted = true;
    return true;
}

void System::logModule(const LoadedModule& lm, const std::string& path) {
    log.add("load  " + (lm.name.empty() ? path : lm.name) + " at " + hex(lm.base) + "-" + hex(lm.base + lm.size) + ", entry " + hex(lm.entry) + ", gp " + hex(lm.gp));
    log.add("load  " + std::to_string(lm.relocs) + " relocations applied" + (lm.relocKind.empty() ? "" : " (" + lm.relocKind + ")") +
            (lm.relocSkipped ? ", " + std::to_string(lm.relocSkipped) + " pointed outside the module and were skipped" : ""));
}

// SceLoadCoreExecFileInfo for a module the boot loader placed itself.
void System::writeExecInfo(u32 at, const LoadedModule& m) {
    std::vector<u8> z(0xC0, 0); bus.copyIn(at, z.data(), (u32)z.size());
    u32 text = m.segments.size() > 0 ? m.segments[0].memsz : m.size;
    u32 dataSz = 0, bss = 0;
    for (size_t i = 1; i < m.segments.size(); ++i) { dataSz += m.segments[i].filesz; bss += m.segments[i].memsz - m.segments[i].filesz; }
    bus.write32(at + 16, m.size);           // execSize
    bus.write32(at + 32, 2);                // relocatable PRX
    bus.write32(at + 36, m.base);           // topAddr
    bus.write32(at + 40, m.entry);
    bus.write32(at + 48, m.size);           // modCodeSize
    bus.write32(at + 52, text);
    bus.write32(at + 56, dataSz);
    bus.write32(at + 60, bss);
    bus.write32(at + 64, 1);                // kernel partition
    bus.write32(at + 68, 1);                // kernel module
    bus.write32(at + 72, 1);                // already decrypted
    bus.write32(at + 76, m.modInfo - m.base);
    bus.write32(at + 80, m.modInfo);
    bus.write16(at + 88, m.attr);
    bus.write32(at + 112, m.entTop); bus.write32(at + 116, m.entEnd - m.entTop);
    bus.write32(at + 120, m.stubTop); bus.write32(at + 124, m.stubEnd - m.stubTop);
    u32 n = (u32)std::min<size_t>(m.segments.size(), 4);
    bus.write8(at + 132, (u8)n);
    for (u32 i = 0; i < n; ++i) { bus.write32(at + 136 + 4 * i, m.segments[i].addr); bus.write32(at + 152 + 4 * i, m.segments[i].memsz); bus.write32(at + 172 + 4 * i, 0x40); }
    bus.write32(at + 188, 0x40);
}

// Called when a start function returns to the boot loader.
void System::bootStep() {
    cpu.hitBreak = false;
    if (stage_ == 1) {
        u32 ret = cpu.r[2];
        u32 lcAddr = bus.read32(kThreadCfg + 40), stack = bus.read32(kThreadCfg + 72);
        log.add("boot  sysmem finished (returned " + hex(ret) + "), loadcore's room " + hex(lcAddr) + ", first stack " + hex(stack));
        if ((s32)ret < 0) { cpu.stopped = true; cpu.stopReason = "sysmem refused its configuration (error " + hex(ret) + ")"; return; }
        u32 base = lcAddr && bus.ptr(lcAddr, 0x100) ? lcAddr : ((sysmem_.base + sysmem_.size + 0xFF) & ~0xFFu);
        if (!lcAddr) log.add("boot  sysmem gave no room for loadcore, placing it after sysmem");
        loadcore_ = loadPrx(bus, loadcoreFile_, base, true);
        if (!loadcore_.ok) { cpu.stopped = true; cpu.stopReason = "loading " + loadcorePath_ + " failed: " + loadcore_.error; log.add("load  " + loadcore_.error); return; }
        logModule(loadcore_, loadcorePath_);
        if (loadcoreEntry_) { bus.write32(loadcoreEntry_ + 4, loadcore_.base); bus.write32(loadcoreEntry_ + 8, loadcore_.size); bus.write32(loadcoreEntry_ + 12, base); }
        writeExecInfo(kExecSysmem, sysmem_);
        writeExecInfo(kExecLoadcore, loadcore_);
        bus.write32(kThreadCfg + 64, loadcore_.stubTop);
        bus.write32(kThreadCfg + 68, loadcore_.stubEnd - loadcore_.stubTop);
        bus.write32(kThreadCfg + 76, kExecSysmem);
        bus.write32(kThreadCfg + 80, kExecLoadcore);
        bus.write32(kArgBlock, kBootInfo);
        bus.write32(kArgBlock + 4, kThreadCfg);
        u32 pc = loadcore_.entry;
        cpu.pc = pc; cpu.npc = pc + 4;
        cpu.r[4] = 8; cpu.r[5] = kArgBlock;
        cpu.r[28] = loadcore_.gp;
        cpu.r[29] = (stack && bus.ptr(stack - 0x40, 0x40)) ? stack - 0x40 : kBootStack;
        cpu.r[31] = kTrap;
        stage_ = 2;
        log.add("cpu   starting loadcore at " + hex(pc));
        return;
    }
    if (stage_ == 2) {
        cpu.stopped = true;
        cpu.stopReason = "loadcore returned to the boot loader (" + hex(cpu.r[2]) + "); it should have started the other modules";
    }
}

std::string System::where(u32 pc) {
    auto in = [&](const LoadedModule& m, const char* nm) -> std::string {
        if (m.ok && pc >= m.base && pc < m.base + m.size) return std::string(" (") + (m.name.empty() ? nm : m.name.c_str()) + " +" + hex(pc - m.base) + ")";
        return "";
    };
    std::string s = in(sysmem_, "sysmem"); if (!s.empty()) return s;
    s = in(loadcore_, "loadcore"); if (!s.empty()) return s;
    for (auto& m : modules) if (m.size && pc >= m.addr && pc < m.addr + m.size) return " (inside the file of " + m.path + ")";
    return "";
}

void System::startRaw(const void* data, u32 size, u32 addr) {
    bus.copyIn(addr, data, size);
    cpu.reset(addr);
    cpu.r[29] = 0x89F00000;
    booted = true;
    log.add("boot  raw program at " + hex(addr));
}

void System::runFrame() {
    if (!booted || cpu.stopped) return;
    if (frames == 0) log.add("cpu   running");
    const u64 perFrame = 333000000ull / 60;
    u64 before = cpu.cycles;
    cpu.run(perFrame);
    if (cpu.hitBreak) bootStep();
    u64 ran = cpu.cycles - before; if (ran == 0) ran = perFrame;
    systime_->tick(ran);
    display_->vcount++;
    ++frames;
    if (cpu.stopped) {
        log.add("cpu   " + cpu.stopReason + where(cpu.curPc()));
        log.add("cpu   ra " + hex(cpu.r[31]) + ", sp " + hex(cpu.r[29]) + ", a0 " + hex(cpu.r[4]) + ", v0 " + hex(cpu.r[2]) + ", after " + std::to_string(cpu.cycles) + " instructions");
        return;
    }
    if (cpu.halted && !reportedHalt) {
        reportedHalt = true;
        log.add("cpu   waiting for an interrupt at " + hex(cpu.pc) + where(cpu.pc) + " (timers and interrupts are the next stage)");
    }
    if (frames == 1 || frames == 60 || frames == 600)
        log.add("cpu   after " + std::to_string(frames) + " frames: pc " + hex(cpu.pc) + where(cpu.pc) + ", ra " + hex(cpu.r[31]) + where(cpu.r[31]) + ", " + std::to_string(cpu.cycles) + " instructions, " +
                std::to_string(exceptions) + " exceptions, " + std::to_string(bus.unmappedCount) + " unknown hardware accesses");
}

void System::readScreen(u32* out) {
    u32 fb = display_->fbAddr, stride = display_->stride ? display_->stride : 512;
    u8* p = bus.ptr(0x80000000 | fb, stride * 272 * 4);
    if (!p) { memset(out, 0, 480 * 272 * 4); return; }
    for (int y = 0; y < 272; ++y) memcpy(out + y * 480, p + y * stride * 4, 480 * 4);
    if (!everDrew) for (int i = 0; i < 480 * 272; i += 97) if (out[i] & 0xFFFFFF) { everDrew = true; log.add("gpu   first picture on the screen after " + std::to_string(frames) + " frames"); break; }
}

} // namespace orbit
