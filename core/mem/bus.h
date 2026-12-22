// Orbit PSP core - memory bus.
// Physical layout of the PSP (PSP-2000/3000 with 64 MB):
//   0x00010000 scratchpad 16 KB
//   0x04000000 VRAM 2 MB (mirrored)
//   0x08000000 main RAM 32/64 MB
//   0x1C000000-0x1FBFFFFF hardware registers
//   0x1FC00000 reset vector RAM 4 KB
// Virtual addresses: KSEG0/KSEG1 (0x80000000/0xA0000000) and user (0x00000000/0x40000000)
// all fold to physical with addr & 0x1FFFFFFF.
#pragma once
#include <cstdint>
#include <cstring>
#include <functional>
#include <string>
#include <vector>

namespace orbit {

using u8 = uint8_t; using u16 = uint16_t; using u32 = uint32_t; using u64 = uint64_t;
using s8 = int8_t; using s16 = int16_t; using s32 = int32_t; using s64 = int64_t;

class Device {
public:
    virtual ~Device() = default;
    virtual const char* name() const = 0;
    virtual u32 read32(u32 phys) = 0;
    virtual void write32(u32 phys, u32 v) = 0;
    virtual void tick(u64 /*cycles*/) {}
};

class Bus {
public:
    explicit Bus(u32 ramSize = 64u << 20);

    static constexpr u32 kScratchBase = 0x00010000, kScratchSize = 0x4000;
    static constexpr u32 kVramBase = 0x04000000, kVramSize = 0x200000;
    static constexpr u32 kRamBase = 0x08000000;
    static constexpr u32 kIoBase = 0x1C000000, kIoEnd = 0x1FC00000;
    static constexpr u32 kResetBase = 0x1FC00000, kResetSize = 0x1000;

    u8 read8(u32 a); u16 read16(u32 a); u32 read32(u32 a);
    void write8(u32 a, u8 v); void write16(u32 a, u16 v); void write32(u32 a, u32 v);

    // Direct host pointer for a virtual address range (nullptr if not plain memory).
    u8* ptr(u32 a, u32 len = 1);
    // How many bytes of plain memory follow address a (0 if a isn't memory).
    u32 span(u32 a);
    bool copyIn(u32 a, const void* src, u32 len);
    bool copyOut(void* dst, u32 a, u32 len);

    void mapDevice(u32 physStart, u32 physEnd, Device* d);
    u32 ramSize() const { return (u32)ram_.size(); }
    u8* vram() { return vram_.data(); }

    // Unmapped / unknown accesses go here (for the boot log).
    std::function<void(const char*, u32, u32)> onUnmapped;
    u64 unmappedCount = 0;

private:
    struct Range { u32 start, end; Device* dev; };
    Device* findDev(u32 phys);
    u32 ioRead(u32 phys, int size);
    void ioWrite(u32 phys, u32 v, int size);

    std::vector<u8> ram_, vram_, scratch_, reset_;
    std::vector<Range> devs_;
};

} // namespace orbit
