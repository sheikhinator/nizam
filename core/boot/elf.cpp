#include "elf.h"
#include <cstring>

namespace orbit {

template <class T> static T rd(const std::vector<u8>& f, size_t o) { T v{}; if (o + sizeof(T) <= f.size()) memcpy(&v, &f[o], sizeof(T)); return v; }

namespace {

// One program header, kept by its index so relocation records can name it.
struct Seg { bool loaded = false; u32 addr = 0, size = 0; };

// Words patched by a relocation may sit at any byte address, so go through
// plain memory with memcpy rather than the aligned bus accessors.
struct Patcher {
    Bus& bus;
    bool get(u32 a, u32& w) { u8* p = bus.ptr(a, 4); if (!p) return false; memcpy(&w, p, 4); return true; }
    bool put(u32 a, u32 w) { u8* p = bus.ptr(a, 4); if (!p) return false; memcpy(p, &w, 4); return true; }
};

// Relocation kinds, in the numbering the packed tables use for ordinary modules.
enum Kind { K_NONE = 0, K_LO16A = 1, K_32 = 2, K_26 = 3, K_HI16 = 4, K_LO16 = 5, K_J26 = 6, K_JAL26 = 7 };

// The boot loader reads sysmem's and loadcore's packed tables with its own
// numbering; this turns its numbers into the ones above.
const u8 kBootKinds[8] = { K_NONE, K_26, K_J26, K_JAL26, K_LO16A, K_32, K_HI16, K_LO16 };

u32 hiOf(u32 full) { return ((full + 0x8000) >> 16) & 0xFFFF; }

u32 jumpTo(u32 w, u32 to) { return (w & 0xFC000000) | (((w & 0x03FFFFFF) + (to >> 2)) & 0x03FFFFFF); }

// Packed relocations (program header type 0x700000A1). The layout:
//   u16 0, u8 flag bits, u8 kind bits,
//   flag table (first byte is its own length), kind table (same),
//   then 16-bit commands. Each command holds a flag index (low bits), a
//   segment number, then either a kind index plus an offset step, or a new
//   base offset. The flag says how the offset and the HI16 addend are encoded.
struct PackedResult { bool ok = true; std::string error; u32 applied = 0, skipped = 0; };

PackedResult applyPacked(Patcher& mem, const u8* p, size_t len, const std::vector<Seg>& segs, u32 segCount, bool bootKinds) {
    PackedResult r;
    auto fail = [&](const std::string& why) { r.ok = false; r.error = why; return r; };
    if (len < 6) return fail("packed relocation table is too short");
    if (p[0] != 0 || p[1] != 0) return fail("packed relocation table has an unknown header");
    const u32 flagBits = p[2], kindBits = p[3];
    u32 segBits = 1;
    while ((1u << segBits) < segCount && segBits < 16) ++segBits;
    if (flagBits == 0 || flagBits + segBits + kindBits > 16) return fail("packed relocation field sizes don't fit");
    size_t at = 4;
    const u8* flagTab = p + at; u32 flagCount = flagTab[0];
    if (flagCount == 0 || at + flagCount > len) return fail("packed relocation flag table runs past the end");
    at += flagCount;
    if (at >= len) return fail("packed relocation kind table is missing");
    const u8* kindTab = p + at; u32 kindCount = kindTab[0];
    if (kindCount == 0 || at + kindCount > len) return fail("packed relocation kind table runs past the end");
    at += kindCount;

    auto need = [&](size_t n) { return at + n <= len; };
    auto u16at = [&]() { u32 v = p[at] | (p[at + 1] << 8); at += 2; return v; };
    auto u32at = [&]() { u32 v = p[at] | (p[at + 1] << 8) | (p[at + 2] << 16) | ((u32)p[at + 3] << 24); at += 4; return v; };
    auto bits = [](u32 v, u32 shift, u32 n) { return n ? (v >> shift) & ((1u << n) - 1) : 0u; };

    u32 offSeg = 0, base = 0, lastKind = K_NONE;
    s32 lo16 = 0;
    bool haveBase = false;
    while (at < len) {
        if (!need(2)) return fail("packed relocation table ends in the middle of a command");
        const u32 cmd = u16at();
        const u32 fi = bits(cmd, 0, flagBits);
        if (fi >= flagCount) return fail("packed relocation flag index out of range");
        const u32 flag = flagTab[fi];
        const u32 seg = bits(cmd, flagBits, segBits);
        if (!(flag & 1)) {                                   // new base offset
            offSeg = seg;
            if ((flag & 6) == 0) base = cmd >> (flagBits + segBits);
            else if ((flag & 6) == 4) { if (!need(4)) return fail("packed relocation table is cut short"); base = u32at(); }
            else return fail("packed relocation base flag is not one I know");
            haveBase = true;
            continue;
        }
        const u32 ki = bits(cmd, flagBits + segBits, kindBits);
        if (ki >= kindCount) return fail("packed relocation kind index out of range");
        u32 kind = kindTab[ki];
        if (bootKinds) { if (kind > 7) return fail("packed relocation kind not known to the boot loader"); kind = kBootKinds[kind]; }
        const u32 shift = flagBits + segBits + kindBits;
        const s32 step = (s32)(s16)cmd >> shift;
        switch (flag & 6) {
        case 0: base += (u32)step; break;
        case 2: if (!need(2)) return fail("packed relocation table is cut short"); base += ((u32)step << 16) | u16at(); break;
        case 4: if (!need(4)) return fail("packed relocation table is cut short"); base = u32at(); break;
        default: return fail("packed relocation offset flag is not one I know");
        }
        switch (flag & 0x38) {
        case 0x00: lo16 = 0; break;
        case 0x08: if (lastKind != K_HI16) lo16 = 0; break;   // reuse the previous HI16's addend
        case 0x10: if (!need(2)) return fail("packed relocation table is cut short"); lo16 = (s32)(s16)u16at(); break;
        default: return fail("packed relocation addend flag is not one I know");
        }
        lastKind = kind;
        if (kind == K_NONE) continue;
        // seg names the segment the address points into; offSeg the one being patched.
        if (!haveBase || offSeg >= segs.size() || !segs[offSeg].loaded || seg >= segs.size() || !segs[seg].loaded
            || base > segs[offSeg].size || segs[offSeg].size - base < 4) { ++r.skipped; continue; }
        const u32 where = segs[offSeg].addr + base, to = segs[seg].addr;
        u32 w;
        if (!mem.get(where, w)) { ++r.skipped; continue; }
        switch (kind) {
        case K_32: w += to; break;
        case K_26: w = jumpTo(w, to); break;
        case K_J26: w = (jumpTo(w, to) & 0x03FFFFFF) | 0x08000000; break;
        case K_JAL26: w = (jumpTo(w, to) & 0x03FFFFFF) | 0x0C000000; break;
        case K_HI16: w = (w & 0xFFFF0000) | hiOf((w << 16) + (u32)lo16 + to); break;
        case K_LO16: case K_LO16A: w = (w & 0xFFFF0000) | ((w + to) & 0xFFFF); break;
        default: ++r.skipped; continue;
        }
        mem.put(where, w);
        ++r.applied;
    }
    return r;
}

// Standard MIPS REL records (8 bytes: offset, info), as used by 0x700000A0
// sections and program headers. info: kind in bits 0-7, the patched segment
// in 8-15, the segment the address points into in 16-23.
void applyRel(Patcher& mem, const std::vector<u8>& f, size_t off, u32 count, const std::vector<Seg>& segs, u32& applied, u32& skipped) {
    auto recOff = [&](u32 k) { return rd<u32>(f, off + (size_t)k * 8); };
    auto recInfo = [&](u32 k) { return rd<u32>(f, off + (size_t)k * 8 + 4); };
    auto where = [&](u32 k, u32& a) {
        u32 info = recInfo(k), s = (info >> 8) & 0xFF;
        if (s >= segs.size() || !segs[s].loaded || recOff(k) > segs[s].size || segs[s].size - recOff(k) < 4) return false;
        a = segs[s].addr + recOff(k); return true;
    };
    for (u32 k = 0; k < count; ++k) {
        u32 info = recInfo(k), kind = info & 0xFF, to_s = (info >> 16) & 0xFF;
        if (kind == 0) continue;
        u32 a, w;
        if (to_s >= segs.size() || !segs[to_s].loaded || !where(k, a) || !mem.get(a, w)) { ++skipped; continue; }
        const u32 to = segs[to_s].addr;
        switch (kind) {
        case 1: w = (w & 0xFFFF0000) | ((w + to) & 0xFFFF); break;              // R_MIPS_16
        case 2: w += to; break;                                                 // R_MIPS_32
        case 4: w = jumpTo(w, to); break;                                       // R_MIPS_26
        case 5: {                                                               // R_MIPS_HI16, paired with the next LO16
            s32 lo = 0;
            for (u32 j = k + 1; j < count; ++j) {
                u32 kj = recInfo(j) & 0xFF, aj, wj;
                if (kj != 6 && kj != 1) continue;
                if (where(j, aj) && mem.get(aj, wj)) lo = (s32)(s16)(wj & 0xFFFF);
                break;
            }
            w = (w & 0xFFFF0000) | hiOf((w << 16) + (u32)lo + to);
            break;
        }
        case 6: w = (w & 0xFFFF0000) | ((w + to) & 0xFFFF); break;              // R_MIPS_LO16
        case 7: break;                                                          // R_MIPS_GPREL16: nothing to move
        default: ++skipped; continue;
        }
        mem.put(a, w);
        ++applied;
    }
}

} // namespace

LoadedModule loadPrx(Bus& bus, const std::vector<u8>& f, u32 base, bool bootLoaderKinds) {
    LoadedModule m;
    if (f.size() < 0x34 || memcmp(f.data(), "\x7F" "ELF", 4) != 0) { m.error = "not an ELF (still encrypted or compressed?)"; return m; }
    u16 type = rd<u16>(f, 0x10);
    u32 entry = rd<u32>(f, 0x18), phoff = rd<u32>(f, 0x1C), shoff = rd<u32>(f, 0x20);
    u16 phnum = rd<u16>(f, 0x2C), shnum = rd<u16>(f, 0x30);
    if (phnum > 64 || (u64)phoff + (u64)phnum * 32 > f.size()) { m.error = "program headers run past the end of the file"; return m; }
    bool reloc = (type == 0xFFA0);
    if (!reloc) base = 0;
    std::vector<Seg> segs(phnum);
    u32 hiAddr = 0, loVaddr = 0xFFFFFFFF;
    int packedIdx = -1, relPh = -1;
    for (u16 i = 0; i < phnum; ++i) {
        size_t ph = (size_t)phoff + i * 32;
        u32 ptype = rd<u32>(f, ph), off = rd<u32>(f, ph + 4), vaddr = rd<u32>(f, ph + 8);
        u32 filesz = rd<u32>(f, ph + 16), memsz = rd<u32>(f, ph + 20);
        if (ptype == 1) {
            u32 dst = base + vaddr;
            if (memsz > 0x4000000 || !bus.ptr(dst, memsz ? memsz : 1)) { m.error = "segment outside RAM"; return m; }
            u8* d = bus.ptr(dst, memsz ? memsz : 1);
            if (memsz) memset(d, 0, memsz);
            u32 n = filesz < memsz ? filesz : memsz;
            if ((u64)off + n <= f.size()) memcpy(d, &f[off], n);
            segs[i] = { true, dst, memsz };
            m.segments.push_back({ dst, memsz, n });
            if (vaddr + memsz > hiAddr) hiAddr = vaddr + memsz;
            if (vaddr < loVaddr) loVaddr = vaddr;
            if (m.modInfo == 0) m.modInfo = base + (rd<u32>(f, ph + 12) & 0x7FFFFFFF) - off + vaddr;  // p_paddr: module info as a file offset
        } else if (ptype == 0x700000A1) { if (packedIdx < 0) packedIdx = i; }
        else if (ptype == 0x700000A0) { if (relPh < 0) relPh = i; }
    }
    if (hiAddr == 0) { m.error = "no loadable segments"; return m; }

    Patcher mem{bus};
    u32 applied = 0, skipped = 0;
    bool sectionRels = false;
    if (reloc) {
        // Relocation sections (0x700000A0, MIPS REL records).
        if (shnum <= 512 && (u64)shoff + (u64)shnum * 40 <= f.size()) {
            for (u16 i = 0; i < shnum; ++i) {
                size_t sh = (size_t)shoff + i * 40;
                u32 stype = rd<u32>(f, sh + 4), off = rd<u32>(f, sh + 16), sz = rd<u32>(f, sh + 20);
                if (stype != 0x700000A0 || (u64)off + sz > f.size()) continue;
                applyRel(mem, f, off, sz / 8, segs, applied, skipped);
                sectionRels = true;
            }
        }
        // The same records in a program header, for files without sections.
        if (!sectionRels && relPh >= 0) {
            size_t ph = (size_t)phoff + relPh * 32;
            u32 off = rd<u32>(f, ph + 4), sz = rd<u32>(f, ph + 16);
            if ((u64)off + sz <= f.size()) { applyRel(mem, f, off, sz / 8, segs, applied, skipped); m.relocKind = "standard table"; }
        } else if (sectionRels) m.relocKind = "standard sections";
        // Packed relocations (0x700000A1).
        if (packedIdx >= 0) {
            size_t ph = (size_t)phoff + packedIdx * 32;
            u32 off = rd<u32>(f, ph + 4), sz = rd<u32>(f, ph + 16);
            if ((u64)off + sz > f.size()) { m.error = "packed relocation table runs past the end of the file"; return m; }
            PackedResult pr = applyPacked(mem, &f[off], sz, segs, (u32)packedIdx, bootLoaderKinds);
            if (!pr.ok) { m.error = pr.error + " (after " + std::to_string(pr.applied) + " were applied)"; m.relocs = pr.applied; return m; }
            applied += pr.applied; skipped += pr.skipped;
            m.relocKind = bootLoaderKinds ? "packed, boot loader numbering" : "packed";
        }
    }
    m.relocs = applied;
    m.relocSkipped = skipped;

    m.base = base + (loVaddr == 0xFFFFFFFF ? 0 : loVaddr);
    m.size = hiAddr - (loVaddr == 0xFFFFFFFF ? 0 : loVaddr);
    m.entry = base + entry;
    if (m.modInfo && bus.ptr(m.modInfo, 0x34)) {
        char nm[29] = {0}; bus.copyOut(nm, m.modInfo + 4, 28); m.name = nm;
        m.attr = bus.read16(m.modInfo);
        m.gp = bus.read32(m.modInfo + 0x20);
        m.entTop = bus.read32(m.modInfo + 0x24); m.entEnd = bus.read32(m.modInfo + 0x28);
        m.stubTop = bus.read32(m.modInfo + 0x2C); m.stubEnd = bus.read32(m.modInfo + 0x30);
    }
    m.ok = m.error.empty();
    return m;
}

} // namespace orbit
