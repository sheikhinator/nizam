// Orbit PSP core - the whole machine: bus, CPU, hardware, and the hybrid boot.
#pragma once
#include "../cpu/allegrex.h"
#include "../hw/devices.h"
#include "elf.h"
#include <memory>
#include <string>
#include <vector>

namespace orbit {

struct BootModule { std::string path; u16 flags = 0; u8 loadMode = 0; u32 addr = 0, size = 0; };

class System {
public:
    System();
    // flash0Dir: the unpacked F0 folder. model: 1000/2000/3000.
    bool boot(const std::string& flash0Dir, int model = 3000);
    // Self-test / homebrew path: place a raw program and start the CPU there.
    void startRaw(const void* data, u32 size, u32 addr);
    // Runs one 1/60 s frame of the machine.
    void runFrame();

    Bus bus;
    Allegrex cpu;
    Log log;
    std::vector<BootModule> modules;
    bool booted = false;
    u64 frames = 0;
    u64 exceptions = 0;
    bool reportedHalt = false;
    bool everDrew = false;     // something other than black has reached the screen

    // Screen: 480x272 RGBA8888 copy of the current framebuffer.
    void readScreen(u32* out480x272);
    // Buttons in PSP bit order (SELECT=0x1 ... as the hardware reports them).
    u32 buttons = 0;
    u8 analogX = 128, analogY = 128;
    // True once a game (not the XMB) is running. Set by the kernel layer when it launches one.
    bool inGame = false;

private:
    std::unique_ptr<IoLatch> io_;
    std::unique_ptr<SysReg> sysreg_;
    std::unique_ptr<SysTime> systime_;
    std::unique_ptr<Kirk> kirk_;
    std::unique_ptr<Display> display_;
    std::unique_ptr<Storage> memprot_;

    // The boot loader's part of the start-up.
    static constexpr u32 kBootInfo = 0x88380000, kScratch = 0x88390000;
    static constexpr u32 kSysMemCfg = kScratch, kThreadCfg = kScratch + 0x100, kPutchar = kScratch + 0x200,
        kTrap = kScratch + 0x210, kProtects = kScratch + 0x300, kArgBlock = kScratch + 0x400,
        kExecSysmem = kScratch + 0x500, kExecLoadcore = kScratch + 0x600, kBootStack = 0x8838FF00;
    int stage_ = 0;                 // 1: sysmem's start function, 2: loadcore's
    std::vector<u8> sysmemFile_, loadcoreFile_;
    std::string loadcorePath_;
    u32 loadcoreEntry_ = 0;         // loadcore's row in the boot module table
    LoadedModule sysmem_, loadcore_;
    void bootStep();
    void logModule(const LoadedModule& m, const std::string& path);
    void writeExecInfo(u32 at, const LoadedModule& m);
public:
    // " (module +offset)" for an address inside sysmem or loadcore, for the log.
    std::string where(u32 pc);
private:
    bool parseBtcnf(const std::string& path, int modeFlag);
};

std::string hex(u32 v);

} // namespace orbit
