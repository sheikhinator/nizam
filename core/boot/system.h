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
    bool parseBtcnf(const std::string& path, int modeFlag);
};

std::string hex(u32 v);

} // namespace orbit
