#include "elf.h"
#include <cstring>

namespace orbit {

template <class T> static T rd(const std::vector<u8>& f, size_t o) { T v{}; if (o + sizeof(T) <= f.size()) memcpy(&v, &f[o], sizeof(T)); return v; }

LoadedModule loadPrx(Bus& bus, const std::vector<u8>& f, u32 base) {
    LoadedModule m;
    if (f.size() < 0x34 || memcmp(f.data(), "\x7F" "ELF", 4) != 0) { m.error = "not an ELF (still encrypted or compressed?)"; return m; }
    u16 type = rd<u16>(f, 0x10);
    u32 entry = rd<u32>(f, 0x18), phoff = rd<u32>(f, 0x1C), shoff = rd<u32>(f, 0x20);
    u16 phnum = rd<u16>(f, 0x2C), shnum = rd<u16>(f, 0x30);
    bool reloc = (type == 0xFFA0);
    if (!reloc) base = 0;
    std::vector<u32> segVaddr;
    u32 hiAddr = 0;
    bool hasNewRelocs = false;
    for (u16 i = 0; i < phnum; ++i) {
        size_t ph = (size_t)phoff + i * 32;
        u32 ptype = rd<u32>(f, ph), off = rd<u32>(f, ph + 4), vaddr = rd<u32>(f, ph + 8);
        u32 filesz = rd<u32>(f, ph + 16), memsz = rd<u32>(f, ph + 20);
        if (ptype == 1) {
            segVaddr.push_back(vaddr);
            u32 dst = base + vaddr;
            if (memsz > 0x4000000 || !bus.ptr(dst, memsz ? memsz : 1)) { m.error = "segment outside RAM"; return m; }
            u8* d = bus.ptr(dst, memsz ? memsz : 1);
            if (memsz) memset(d, 0, memsz);
            u32 n = filesz < memsz ? filesz : memsz;
            if ((u64)off + n <= f.size()) memcpy(d, &f[off], n);
            if (vaddr + memsz > hiAddr) hiAddr = vaddr + memsz;
            if (i == 0) m.modInfo = base + (rd<u32>(f, ph + 12) & 0x7FFFFFFF) - off + (vaddr);  // p_paddr points at module info (file offset form)
        } else if (ptype == 0x700000A1) hasNewRelocs = true;
    }
    if (segVaddr.empty()) { m.error = "no loadable segments"; return m; }

    // Section-based relocations (SHT 0x700000A0), MIPS REL format.
    for (u16 i = 0; reloc && i < shnum; ++i) {
        size_t sh = (size_t)shoff + i * 40;
        u32 stype = rd<u32>(f, sh + 4), off = rd<u32>(f, sh + 16), sz = rd<u32>(f, sh + 20);
        if (stype != 0x700000A0) continue;
        u32 n = sz / 8;
        if ((u64)off + sz > f.size()) continue;
        for (u32 k = 0; k < n; ++k) {
            u32 roff = rd<u32>(f, (size_t)off + k * 8), info = rd<u32>(f, (size_t)off + k * 8 + 4);
            u32 rtype = info & 0xFF, ofsSeg = (info >> 8) & 0xFF, addrSeg = (info >> 16) & 0xFF;
            if (ofsSeg >= segVaddr.size() || addrSeg >= segVaddr.size()) continue;
            u32 at = base + segVaddr[ofsSeg] + roff;
            u32 rel = base + segVaddr[addrSeg];
            u32 w = bus.read32(at);
            switch (rtype) {
            case 2: w += rel; break;                                        // R_MIPS_32
            case 4: w = (w & 0xFC000000) | ((((w & 0x03FFFFFF) << 2) + rel) >> 2 & 0x03FFFFFF); break;  // R_MIPS_26
            case 5: {                                                       // R_MIPS_HI16 paired with next LO16
                u32 lo = 0;
                for (u32 j = k + 1; j < n; ++j) {
                    u32 i2 = rd<u32>(f, off + j * 8 + 4);
                    if ((i2 & 0xFF) == 6 && ((i2 >> 8) & 0xFF) < segVaddr.size()) { lo = bus.read32(base + segVaddr[(i2 >> 8) & 0xFF] + rd<u32>(f, off + j * 8)) & 0xFFFF; break; }
                }
                u32 full = ((w & 0xFFFF) << 16) + (u32)(s32)(s16)lo + rel;
                w = (w & 0xFFFF0000) | (((full >> 16) + ((full & 0x8000) ? 1 : 0)) & 0xFFFF);
                break;
            }
            case 6: w = (w & 0xFFFF0000) | ((w + rel) & 0xFFFF); break;     // R_MIPS_LO16
            default: break;
            }
            bus.write32(at, w);
            ++m.relocs;
        }
    }
    if (hasNewRelocs && m.relocs == 0) { m.error = "uses the newer packed relocation format (next stage)"; }

    m.base = base + segVaddr[0];
    m.size = hiAddr;
    m.entry = base + entry;
    if (m.modInfo && bus.ptr(m.modInfo, 0x34)) {
        char nm[29] = {0}; bus.copyOut(nm, m.modInfo + 4, 28); m.name = nm;
        m.gp = bus.read32(m.modInfo + 0x20);
    }
    m.ok = m.error.empty();
    return m;
}

} // namespace orbit
