// Robustness: run the machine on random memory from random places. It may stop, but must never crash.
#include "../core/boot/system.h"
#include <cstdio>
#include <random>
using namespace orbit;
int main(int argc, char** argv) {
    int rounds = argc > 1 ? atoi(argv[1]) : 40;
    std::mt19937 rng(1234);
    int stopped = 0;
    for (int r = 0; r < rounds; ++r) {
        System s;
        std::vector<u32> blob(256 * 1024);
        for (auto& w : blob) w = rng();
        // Bias some words to real-looking instructions: loads/stores to IO, KIRK and VRAM.
        for (size_t i = 0; i < blob.size(); i += 7) {
            u32 base = (rng() % 4 == 0) ? 0xBDE0 : (rng() % 3 == 0) ? 0x4400 : 0x8800;
            blob[i] = 0x3C000000 | ((rng() % 32) << 16) | base;   // lui rX, base
        }
        s.startRaw(blob.data(), (u32)blob.size() * 4, 0x88000000);
        s.cpu.reset(0x88000000 + (rng() % 0x40000) * 4);
        for (int f = 0; f < 3 && !s.cpu.stopped; ++f) s.runFrame();
        std::vector<u32> px(480 * 272); s.readScreen(px.data());
        if (s.cpu.stopped) ++stopped;
    }
    printf("FUZZ OK: %d rounds, %d stopped cleanly\n", rounds, stopped);
    return 0;
}
