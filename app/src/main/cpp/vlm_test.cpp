// Desktop check of the describer: loads the model, describes one image, prints timings.
#include "vlm_core.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#include <chrono>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

// minimal PPM (P6) reader so the test needs no image library
static bool read_ppm(const char * path, VlmImage & img) {
    FILE * f = fopen(path, "rb");
    if (!f) return false;
    char magic[3] = {0};
    int w, h, mx;
    if (fscanf(f, "%2s %d %d %d", magic, &w, &h, &mx) != 4 || strcmp(magic, "P6") != 0) { fclose(f); return false; }
    fgetc(f);
    img.w = w; img.h = h; img.rgb.resize((size_t) w * h * 3);
    size_t n = fread(img.rgb.data(), 1, img.rgb.size(), f);
    fclose(f);
    return n == img.rgb.size();
}

// Same prompt the app uses (keep in sync with Describer.kt).
static const char * SYS = "You are a helpful image captioner.";
static const char * PROMPT =
    "Write a title of at most 6 words and a description of one or two sentences for this image, then up to 8 short tags. "
    "Describe the people, what they are doing, their clothing or nudity, and the setting. Do not mention anyone's age. "
    "Answer exactly in this format:\nTitle: ...\nDescription: ...\nTags: tag, tag, tag";

int main(int argc, char ** argv) {
    if (argc < 5) { fprintf(stderr, "usage: vlm_test model.gguf mmproj.gguf threads image.ppm...\n"); return 2; }
    using clk = std::chrono::steady_clock;
    auto ms = [](clk::time_point a, clk::time_point b) { return (long) std::chrono::duration_cast<std::chrono::milliseconds>(b - a).count(); };
    auto t0 = clk::now();
    Vlm * v = vlm_load(argv[1], argv[2], atoi(argv[3]), 2048);
    if (!v) { fprintf(stderr, "load failed\n"); return 1; }
    printf("TIMING load_ms=%ld\n", ms(t0, clk::now()));
    int ok = 0;
    for (int i = 4; i < argc; i++) {
        VlmImage img;
        if (!read_ppm(argv[i], img)) { fprintf(stderr, "bad image %s\n", argv[i]); continue; }
        auto t1 = clk::now();
        std::string out = vlm_run(v, SYS, PROMPT, &img, 160, 0.0f, 1);
        printf("IMAGE %s\n%s\nTIMING describe_ms=%ld\n----\n", argv[i], out.c_str(), ms(t1, clk::now()));
        fflush(stdout);
        if (out.size() > 10) ok++;
    }
    vlm_free(v);
    return ok > 0 ? 0 : 3;
}
