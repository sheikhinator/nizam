// Orbit PSP core - hardware blocks on the bus.
#pragma once
#include "../mem/bus.h"
#include <map>
#include <set>
#include <string>
#include <vector>

#include <cstdio>

namespace orbit {

class Log {
public:
    void add(const std::string& s);
    std::vector<std::string> lines;
    size_t max = 4000;
    // When set, every line is also written here at once, so it survives a crash.
    FILE* out = nullptr;
};

// Registers we don't model in detail yet: keep last written value, log the first touch.
class IoLatch : public Device {
public:
    IoLatch(Log& log) : log_(log) {}
    const char* name() const override { return "io"; }
    u32 read32(u32 p) override;
    void write32(u32 p, u32 v) override;
    std::map<u32, u32> regs;
private:
    Log& log_; std::set<u32> seen_;
};

// Registers that only need to hold what was written (memory protection at 0xBC000000).
class Storage : public Device {
public:
    explicit Storage(const char* n) : n_(n) {}
    const char* name() const override { return n_; }
    u32 read32(u32 p) override { auto it = regs.find(p); return it == regs.end() ? 0 : it->second; }
    void write32(u32 p, u32 v) override { regs[p] = v; }
    std::map<u32, u32> regs;
private:
    const char* n_;
};

// System control block (0xBC100000). RAM size register etc.
class SysReg : public Device {
public:
    explicit SysReg(u32 ramSize);
    const char* name() const override { return "sysreg"; }
    u32 read32(u32 p) override;
    void write32(u32 p, u32 v) override;
    std::map<u32, u32> regs;
};

// System time counter (0xBC600000): free-running microsecond counter.
class SysTime : public Device {
public:
    const char* name() const override { return "systime"; }
    u32 read32(u32 p) override;
    void write32(u32 p, u32 v) override;
    void tick(u64 cycles) override { cycles_ += cycles; }
private:
    u64 cycles_ = 0; u32 offset_ = 0;
};

// KIRK security engine (0xBDE00000) running the real algorithms via libkirk.
// Runs one KIRK command after checking its sizes against the memory that is really there.
int kirkSafeCall(u8* out, u32 outAvail, u8* in, u32 inAvail, int cmd);

class Kirk : public Device {
public:
    Kirk(Bus& bus, Log& log);
    const char* name() const override { return "kirk"; }
    u32 read32(u32 p) override;
    void write32(u32 p, u32 v) override;
private:
    void run();
    Bus& bus_; Log& log_;
    u32 cmd_ = 0, src_ = 0, dst_ = 0, result_ = 0, status_ = 0;
};

// Display controller (0xBE740000): where the screen image comes from.
class Display : public Device {
public:
    const char* name() const override { return "display"; }
    u32 read32(u32 p) override;
    void write32(u32 p, u32 v) override;
    u32 fbAddr = 0x04000000, stride = 512, format = 3;  // ABGR8888
    u32 vcount = 0;
    std::map<u32, u32> regs;
};

} // namespace orbit
