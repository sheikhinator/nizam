// Loads a decrypted PSP kernel module (ELF / PRX) into emulated RAM with relocation.
#pragma once
#include "../mem/bus.h"
#include <string>
#include <vector>
namespace orbit {
struct LoadedModule {
    bool ok = false;
    std::string error;
    std::string name;   // from the module info block
    u32 base = 0, size = 0, entry = 0, gp = 0, modInfo = 0;
    u32 relocs = 0, relocSkipped = 0;
    std::string relocKind;   // which relocation table the file used
    struct Segment { u32 addr, memsz, filesz; };
    std::vector<Segment> segments;
    u16 attr = 0;
    u32 entTop = 0, entEnd = 0, stubTop = 0, stubEnd = 0;
};
// bootLoaderKinds: read packed tables with the boot loader's numbering (sysmem, loadcore).
LoadedModule loadPrx(Bus& bus, const std::vector<u8>& file, u32 base, bool bootLoaderKinds = false);
}
