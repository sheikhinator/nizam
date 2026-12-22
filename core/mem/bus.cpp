#include "bus.h"

namespace orbit {

Bus::Bus(u32 ramSize) : ram_(ramSize), vram_(kVramSize), scratch_(kScratchSize), reset_(kResetSize) {}

static inline u32 phys(u32 a) { return a & 0x1FFFFFFF; }

u8* Bus::ptr(u32 a, u32 len) {
    u32 p = phys(a);
    if (p >= kRamBase && p - kRamBase + len <= ram_.size()) return &ram_[p - kRamBase];
    if (p >= kVramBase && p < kVramBase + 0x800000) {  // 2 MB mirrored 4x
        u32 o = (p - kVramBase) & (kVramSize - 1);
        if (o + len <= kVramSize) return &vram_[o];
        return nullptr;
    }
    if (p >= kScratchBase && p - kScratchBase + len <= kScratchSize) return &scratch_[p - kScratchBase];
    if (p >= kResetBase && p - kResetBase + len <= kResetSize) return &reset_[p - kResetBase];
    return nullptr;
}

u32 Bus::span(u32 a) {
    u32 p = phys(a);
    if (p >= kRamBase && p - kRamBase < ram_.size()) return (u32)ram_.size() - (p - kRamBase);
    if (p >= kVramBase && p < kVramBase + 0x800000) return kVramSize - ((p - kVramBase) & (kVramSize - 1));
    if (p >= kScratchBase && p - kScratchBase < kScratchSize) return kScratchSize - (p - kScratchBase);
    if (p >= kResetBase && p - kResetBase < kResetSize) return kResetSize - (p - kResetBase);
    return 0;
}

void Bus::mapDevice(u32 s, u32 e, Device* d) { devs_.push_back({s, e, d}); }

Device* Bus::findDev(u32 p) {
    for (auto& r : devs_) if (p >= r.start && p < r.end) return r.dev;
    return nullptr;
}

u32 Bus::ioRead(u32 p, int size) {
    if (Device* d = findDev(p & ~3u)) {
        u32 v = d->read32(p & ~3u);
        return v >> ((p & 3) * 8);
    }
    ++unmappedCount;
    if (onUnmapped) onUnmapped("read", p, (u32)size);
    return 0;
}

void Bus::ioWrite(u32 p, u32 v, int size) {
    if (Device* d = findDev(p & ~3u)) {
        if (size == 4) { d->write32(p, v); return; }
        // Partial writes to registers: read-modify-write.
        u32 sh = (p & 3) * 8, mask = (size == 1 ? 0xFFu : 0xFFFFu) << sh;
        u32 cur = d->read32(p & ~3u);
        d->write32(p & ~3u, (cur & ~mask) | ((v << sh) & mask));
        return;
    }
    ++unmappedCount;
    if (onUnmapped) onUnmapped("write", p, v);
}

u8 Bus::read8(u32 a) { if (u8* m = ptr(a, 1)) return *m; return (u8)ioRead(phys(a), 1); }
u16 Bus::read16(u32 a) { if (u8* m = ptr(a, 2)) { u16 v; memcpy(&v, m, 2); return v; } return (u16)ioRead(phys(a), 2); }
u32 Bus::read32(u32 a) { if (u8* m = ptr(a, 4)) { u32 v; memcpy(&v, m, 4); return v; } return ioRead(phys(a), 4); }
void Bus::write8(u32 a, u8 v) { if (u8* m = ptr(a, 1)) { *m = v; return; } ioWrite(phys(a), v, 1); }
void Bus::write16(u32 a, u16 v) { if (u8* m = ptr(a, 2)) { memcpy(m, &v, 2); return; } ioWrite(phys(a), v, 2); }
void Bus::write32(u32 a, u32 v) { if (u8* m = ptr(a, 4)) { memcpy(m, &v, 4); return; } ioWrite(phys(a), v, 4); }

bool Bus::copyIn(u32 a, const void* src, u32 len) {
    u8* m = ptr(a, len); if (!m) return false; memcpy(m, src, len); return true;
}
bool Bus::copyOut(void* dst, u32 a, u32 len) {
    u8* m = ptr(a, len); if (!m) return false; memcpy(dst, m, len); return true;
}

} // namespace orbit
