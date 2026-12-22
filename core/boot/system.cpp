#include "system.h"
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
    bus.mapDevice(0x1C100000, 0x1C101000, sysreg_.get());
    bus.mapDevice(0x1C600000, 0x1C600010, systime_.get());
    bus.mapDevice(0x1DE00000, 0x1DE00100, kirk_.get());
    bus.mapDevice(0x1E740000, 0x1E740100, display_.get());
    bus.mapDevice(Bus::kIoBase, Bus::kIoEnd, io_.get());   // everything else: latch + log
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
    u32 cursor = 0x88000000;
    std::vector<LoadedModule> core;
    u32 rawCursor = 0x88400000;
    for (auto& m : modules) {
        std::vector<u8> data;
        std::string rel = m.path[0] == '/' ? m.path : "/" + m.path;
        if (!readFile(f0 + rel, data)) {
            log.add("boot  can't find " + m.path); continue;
        }
        bool isCore = m.path.find("sysmem.prx") != std::string::npos || m.path.find("loadcore.prx") != std::string::npos;
        if (isCore) {
            LoadedModule lm = loadPrx(bus, data, cursor);
            if (!lm.ok) { log.add("load  " + m.path + " failed: " + lm.error); return false; }
            log.add("load  " + (lm.name.empty() ? m.path : lm.name) + " at " + hex(lm.base) + ", entry " + hex(lm.entry) + ", " + std::to_string(lm.relocs) + " relocations");
            m.addr = lm.base; m.size = lm.size;
            cursor = (lm.base + lm.size + 0xFF) & ~0xFFu;
            core.push_back(lm);
        } else {
            if (!bus.copyIn(rawCursor, data.data(), (u32)data.size())) { log.add("boot  out of memory placing " + m.path); return false; }
            m.addr = rawCursor; m.size = (u32)data.size();
            rawCursor = (rawCursor + (u32)data.size() + 0x3F) & ~0x3Fu;
        }
    }
    if (core.size() < 2) { log.add("boot  sysmem/loadcore not found in the boot list"); return false; }

    // SceLoadCoreBootInfo (128 bytes) followed by the module table (32 bytes each).
    u32 info = 0x88380000, table = info + 0x80, strings = table + 32 * (u32)modules.size();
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
    bus.write32(info + 8, 2);                                  // sysmem + loadcore already in place
    bus.write32(info + 12, (u32)modules.size());
    bus.write32(info + 16, table);
    bus.write32(info + 48, 0x06060110);                        // build version tag for 6.61
    bus.copyIn(strings, cfg, (u32)strlen(cfg) + 1);
    bus.write32(info + 56, strings);

    // Start in kernel mode at sysmem's entry, with the boot info as the argument.
    cpu.reset(core[0].entry);
    cpu.cop0[12] = 0x20000000;   // Status: kernel mode, interrupts off, COP1 usable
    cpu.r[4] = info;             // a0
    cpu.r[28] = core[0].gp;      // gp
    cpu.r[29] = 0x88400000 - 0x40;  // sp below the raw module area
    log.add("cpu   starting Sony code at " + hex(core[0].entry));
    booted = true;
    return true;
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
    const u64 perFrame = 333000000ull / 60;
    u64 before = cpu.cycles;
    cpu.run(perFrame);
    u64 ran = cpu.cycles - before; if (ran == 0) ran = perFrame;
    systime_->tick(ran);
    display_->vcount++;
    ++frames;
    if (cpu.stopped) log.add("cpu   " + cpu.stopReason);
}

void System::readScreen(u32* out) {
    u32 fb = display_->fbAddr, stride = display_->stride ? display_->stride : 512;
    u8* p = bus.ptr(0x80000000 | fb, stride * 272 * 4);
    if (!p) { memset(out, 0, 480 * 272 * 4); return; }
    for (int y = 0; y < 272; ++y) memcpy(out + y * 480, p + y * stride * 4, 480 * 4);
}

} // namespace orbit
