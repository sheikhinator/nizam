// Builds a small relocatable module with a packed relocation table (0x700000A1)
// and a standard one (0x700000A0), loads it, and checks every patched word.
#include "boot/elf.h"
#include <cstdio>
#include <cstring>
#include <vector>
using namespace orbit;

static int fails = 0;
static void expect(const char* what, u32 got, u32 want) {
    if (got != want) { printf("FAIL %s: got %08X want %08X\n", what, got, want); ++fails; }
    else printf("ok   %s = %08X\n", what, got);
}

struct Builder {
    std::vector<u8> f = std::vector<u8>(0x400, 0);
    void w16(size_t o, u32 v) { f[o] = v & 0xFF; f[o + 1] = (v >> 8) & 0xFF; }
    void w32(size_t o, u32 v) { for (int i = 0; i < 4; ++i) f[o + i] = (v >> (8 * i)) & 0xFF; }
    void phdr(int i, u32 type, u32 off, u32 vaddr, u32 paddr, u32 filesz, u32 memsz) {
        size_t p = 0x34 + i * 32;
        w32(p, type); w32(p + 4, off); w32(p + 8, vaddr); w32(p + 12, paddr); w32(p + 16, filesz); w32(p + 20, memsz);
    }
};

// text: file 0x100, vaddr 0, 0x100 bytes. data: file 0x200, vaddr 0x100, 0x40 bytes.
static Builder baseModule() {
    Builder b;
    memcpy(b.f.data(), "\x7F" "ELF", 4);
    b.f[4] = 1; b.f[5] = 1; b.f[6] = 1;
    b.w16(0x10, 0xFFA0); b.w16(0x12, 8); b.w32(0x14, 1);
    b.w32(0x18, 0x20);                // entry
    b.w32(0x1C, 0x34);                // phoff
    b.w16(0x2A, 32); b.w16(0x2C, 3);  // phentsize, phnum
    b.phdr(0, 1, 0x100, 0x000, 0x100 + 0x80, 0x100, 0x100);
    b.phdr(1, 1, 0x200, 0x100, 0, 0x40, 0x40);
    memcpy(&b.f[0x180 + 4], "RelocTest", 9);  // module info name
    b.w32(0x100 + 0x10, 0x00000008);  // R32 target: data+8
    b.w32(0x100 + 0x14, 0x3C040000);  // lui a0, 0
    b.w32(0x100 + 0x18, 0x2484FFF0);  // addiu a0, a0, -16
    b.w32(0x100 + 0x1C, 0x0C000010);  // jal text+0x40
    b.w32(0x100 + 0x30, 0x00000004);  // R32 target: data+4
    return b;
}

int main() {
    const u32 base = 0x88800000, text = base, data = base + 0x100;
    {
        Builder b = baseModule();
        // Packed table at 0x240: flag bits 3, kind bits 3 (segment bits 1 for 2 segments).
        size_t t = 0x240;
        const u8 head[] = { 0, 0, 3, 3,
                            5, 0x00, 0x01, 0x11, 0x04,          // flags: base, step, step+addend, base u32
                            6, 2, 4, 5, 7, 3 };                 // kinds: R32, HI16, LO16, JAL26, R26
        memcpy(&b.f[t], head, sizeof head); size_t c = t + sizeof head;
        auto cmd = [&](u32 v) { b.w16(c, v); c += 2; };
        auto rel = [&](int fi, int seg, int ki, int step) { return ((u32)(step & 0x1FF) << 7) | (ki << 4) | (seg << 3) | fi; };
        cmd((0x10 << 4) | (0 << 3) | 1);       // base: text + 0x10
        cmd(rel(2, 1, 1, 0));                  // R32 at +0x10 -> data
        cmd(rel(3, 1, 2, 4)); cmd(0xFFF0);     // HI16 at +0x14, addend -16
        cmd(rel(2, 1, 3, 4));                  // LO16 at +0x18
        cmd(rel(2, 0, 4, 4));                  // JAL26 at +0x1C -> text
        cmd((0 << 3) | 4); b.w16(c, 0x30); b.w16(c + 2, 0); c += 4;   // base: text + 0x30 (u32 form)
        cmd(rel(2, 1, 1, 0));                  // R32 at +0x30
        b.phdr(2, 0x700000A1, (u32)t, 0, 0, (u32)(c - t), 0);
        Bus bus;
        LoadedModule m = loadPrx(bus, b.f, base);
        printf("packed: ok=%d relocs=%u skipped=%u kind=%s name=%s %s\n", m.ok, m.relocs, m.relocSkipped, m.relocKind.c_str(), m.name.c_str(), m.error.c_str());
        expect("module loads", m.ok, 1);
        expect("relocations", m.relocs, 5);
        expect("R32", bus.read32(text + 0x10), data + 8);
        u32 full = data - 16;
        expect("HI16", bus.read32(text + 0x14), 0x3C040000 | (((full + 0x8000) >> 16) & 0xFFFF));
        expect("LO16", bus.read32(text + 0x18), 0x24840000 | ((0xFFF0 + data) & 0xFFFF));
        expect("JAL26", bus.read32(text + 0x1C), 0x0C000000 | (((text + 0x40) >> 2) & 0x03FFFFFF));
        expect("R32 after u32 base", bus.read32(text + 0x30), data + 4);
        expect("entry", m.entry, base + 0x20);
    }
    {
        // Boot loader numbering: kind 5 is a 32-bit pointer, kind 6 a HI16.
        Builder b = baseModule();
        size_t t = 0x240;
        const u8 head[] = { 0, 0, 2, 2, 3, 0x00, 0x01, 3, 5, 6 };
        memcpy(&b.f[t], head, sizeof head); size_t c = t + sizeof head;
        auto cmd = [&](u32 v) { b.w16(c, v); c += 2; };
        cmd((0x10 << 3) | (0 << 2) | 1);                     // base text + 0x10
        cmd((0u << 5) | (1 << 3) | (1 << 2) | 2);           // kind index 1 (= 5, pointer) at +0x10
        b.phdr(2, 0x700000A1, (u32)t, 0, 0, (u32)(c - t), 0);
        Bus bus;
        LoadedModule m = loadPrx(bus, b.f, base, true);
        printf("boot numbering: ok=%d relocs=%u %s\n", m.ok, m.relocs, m.error.c_str());
        expect("boot loader R32", bus.read32(text + 0x10), data + 8);
    }
    {
        // Standard records in a 0x700000A0 program header.
        Builder b = baseModule();
        size_t t = 0x240;
        auto rec = [&](int i, u32 off, u32 info) { b.w32(t + i * 8, off); b.w32(t + i * 8 + 4, info); };
        rec(0, 0x10, 2 | (0 << 8) | (1 << 16));   // R_MIPS_32
        rec(1, 0x14, 5 | (0 << 8) | (1 << 16));   // R_MIPS_HI16
        rec(2, 0x18, 6 | (0 << 8) | (1 << 16));   // R_MIPS_LO16
        rec(3, 0x1C, 4 | (0 << 8) | (0 << 16));   // R_MIPS_26
        rec(4, 0x3FC, 2 | (0 << 8) | (1 << 16));  // outside the segment: must be skipped
        b.phdr(2, 0x700000A0, (u32)t, 0, 0, 5 * 8, 0);
        Bus bus;
        LoadedModule m = loadPrx(bus, b.f, base);
        printf("standard: ok=%d relocs=%u skipped=%u %s\n", m.ok, m.relocs, m.relocSkipped, m.error.c_str());
        expect("std R32", bus.read32(text + 0x10), data + 8);
        u32 full = data - 16;
        expect("std HI16", bus.read32(text + 0x14), 0x3C040000 | (((full + 0x8000) >> 16) & 0xFFFF));
        expect("std LO16", bus.read32(text + 0x18), 0x24840000 | ((0xFFF0 + data) & 0xFFFF));
        expect("std skipped", m.relocSkipped, 1);
    }
    {
        // Damaged packed tables must fail cleanly, never crash.
        Builder b = baseModule();
        size_t t = 0x240;
        const u8 head[] = { 0, 0, 9, 9, 2, 0, 2, 2 };   // field sizes too big
        memcpy(&b.f[t], head, sizeof head);
        b.phdr(2, 0x700000A1, (u32)t, 0, 0, sizeof head, 0);
        Bus bus;
        LoadedModule m = loadPrx(bus, b.f, base);
        printf("damaged: ok=%d error=%s\n", m.ok, m.error.c_str());
        expect("damaged table refused", m.ok, 0);
        for (u32 seed = 1; seed < 3000; ++seed) {     // random tables
            Builder r = baseModule();
            u32 s = seed * 2654435761u;
            size_t len = 4 + (s % 200);
            r.f[t] = 0; r.f[t + 1] = 0;
            for (size_t i = 2; i < len; ++i) { s = s * 1103515245u + 12345u; r.f[t + i] = (u8)(s >> 16); }
            r.phdr(2, 0x700000A1, (u32)t, 0, 0, (u32)len, 0);
            Bus bus2; loadPrx(bus2, r.f, base);
        }
        printf("random tables: no crash\n");
    }
    if (fails) { printf("RELOC TEST FAILED (%d)\n", fails); return 1; }
    printf("RELOC TEST PASSED\n");
    return 0;
}
