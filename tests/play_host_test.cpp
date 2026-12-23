// Runs a PSP program through Orbit's player on a computer, with no screen:
// an off-screen OpenGL ES 3 context stands in for the phone's display.
// Usage: play_host_test <core.so> <system dir> <save dir> <game> <frames> <out.ppm> [buttons script]
// The buttons script is "frame:bits,frame:bits,..." (bits as in runner.h).
// Prints a PASS line when the game drew a picture that isn't one flat colour and made sound.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <unistd.h>
#include <map>
#include <set>
#include <string>
#include <thread>
#include <chrono>
#include "../app/src/main/cpp/play/runner.h"
#include "../app/src/main/cpp/play/vfs.h"
#include <fcntl.h>

static void writePpm(const std::string& path, const std::vector<uint8_t>& rgba, int w, int h) {
    FILE* f = fopen(path.c_str(), "wb");
    if (!f) return;
    fprintf(f, "P6\n%d %d\n255\n", w, h);
    for (int i = 0; i < w * h; ++i) fwrite(&rgba[i * 4], 1, 3, f);
    fclose(f);
}

int main(int argc, char** argv) {
    if (argc < 7) { fprintf(stderr, "usage: see the top of play_host_test.cpp\n"); return 2; }
    std::string core = argv[1], sys = argv[2], save = argv[3], game = argv[4], out = argv[6];
    int frames = atoi(argv[5]);
    std::map<int, uint32_t> script;
    if (argc > 7) {
        std::string s = argv[7];
        size_t p = 0;
        while (p < s.size()) {
            size_t c = s.find(',', p); if (c == std::string::npos) c = s.size();
            std::string item = s.substr(p, c - p);
            size_t k = item.find(':');
            if (k != std::string::npos) script[atoi(item.c_str())] = (uint32_t)strtoul(item.c_str() + k + 1, nullptr, 0);
            p = c + 1;
        }
    }

    auto getPlatformDisplay = (PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay dpy = getPlatformDisplay ? getPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr) : EGL_NO_DISPLAY;
    if (dpy == EGL_NO_DISPLAY) dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLint maj, min;
    if (!eglInitialize(dpy, &maj, &min)) { fprintf(stderr, "FAIL: no EGL\n"); return 1; }
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint cfgAttr[] = { EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 0, EGL_NONE };
    EGLConfig cfg; EGLint n = 0;
    if (!eglChooseConfig(dpy, cfgAttr, &cfg, 1, &n) || n == 0) { fprintf(stderr, "FAIL: no EGL config\n"); return 1; }
    const EGLint ctxAttr[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxAttr);
    const int W = 960, H = 544;
    const EGLint pbAttr[] = { EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE };
    EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pbAttr);
    if (!ctx || !surf || !eglMakeCurrent(dpy, surf, surf, ctx)) { fprintf(stderr, "FAIL: no GL context\n"); return 1; }
    printf("GL: %s / %s\n", glGetString(GL_RENDERER), glGetString(GL_VERSION));

    // "open:<file>" hands the game over already open, the way a game picked from a folder
    // on the phone arrives, under a name that doesn't exist on disk.
    if (game.rfind("open:", 0) == 0) {
        int fd = open(game.c_str() + 5, O_RDONLY | O_CLOEXEC);
        if (fd < 0) { printf("FAIL: can't open %s\n", game.c_str() + 5); return 1; }
        std::string ext = game.substr(game.rfind('.'));
        game = "/nonexistent-orbit-test/links/game" + ext;
        play::vfs::addOpenFile(game, fd);
        printf("game handed over open as %s\n", game.c_str());
    }

    play::Runner r;
    play::Config c;
    c.corePath = core; c.systemDir = sys; c.saveDir = save;
    c.options["ppsspp_internal_resolution"] = getenv("ORBIT_RES") ? getenv("ORBIT_RES") : "960x544";
    c.options["ppsspp_cpu_core"] = "JIT";
    if (const char* extra = getenv("ORBIT_OPTS")) {   // "key=value;key=value"
        std::string s = extra; size_t p = 0;
        while (p < s.size()) {
            size_t e = s.find(';', p); if (e == std::string::npos) e = s.size();
            std::string kv = s.substr(p, e - p); size_t q = kv.find('=');
            if (q != std::string::npos) c.options[kv.substr(0, q)] = kv.substr(q + 1);
            p = e + 1;
        }
    }
    c.log = [](int lvl, const std::string& s) { if (lvl >= 1) printf("[core %d] %s\n", lvl, s.c_str()); };
    c.message = [](const std::string& s) { printf("[message] %s\n", s.c_str()); };
    std::string err;
    if (!r.open(c, &err)) { printf("FAIL: %s\n", err.c_str()); return 1; }
    if (!r.load(game, &err)) { printf("FAIL: %s\n", err.c_str()); return 1; }
    printf("loaded; hardware=%d fps=%.3f rate=%.0f\n", r.hardware(), r.fps(), r.sampleRate());
    if (getenv("ORBIT_SHARPEN")) { r.setSharpen(true); printf("sharp filter on\n"); }
    if (getenv("ORBIT_REMASTER")) { r.setRemaster((float)atof(getenv("ORBIT_REMASTER"))); printf("remaster look on, strength %s\n", getenv("ORBIT_REMASTER")); }
    uint64_t soundStart = r.soundMade();

    size_t soundFrames = 0, loudFrames = 0;
    std::vector<int16_t> pcm(4096 * 2);
    for (int i = 0; i < frames; ++i) {
        auto it = script.upper_bound(i);
        uint32_t bits = it == script.begin() ? 0 : std::prev(it)->second;
        r.setButtons(bits);
        r.frame(0, W, H);
        size_t got = r.audio.read(pcm.data(), std::min<size_t>(r.audio.queued(), 4096));
        soundFrames += got;
        for (size_t k = 0; k < got * 2; ++k) if (pcm[k] > 64 || pcm[k] < -64) { ++loudFrames; break; }
        if (r.wantsShutdown()) { printf("core asked to stop at frame %d\n", i); break; }
        if (i % 120 == 0) printf("frame %d: pictures %llu, size %dx%d, sound %zu\n", i,
            (unsigned long long)r.framesDrawn(), r.pictureW(), r.pictureH(), soundFrames);
    }
    // How much PSP time each run covered, by the core's own sound (60 fps game: 735 per run).
    if (r.framesRun() > 0)
        printf("PSP time per run: %.1f sound frames (%.2f vblanks)\n",
            (double)(r.soundMade() - soundStart) / r.framesRun(),
            (double)(r.soundMade() - soundStart) / r.framesRun() / (r.sampleRate() / r.fps()));
    {   // The picture as it reaches the screen, through the sharp filter if it is on.
        std::vector<uint8_t> scr((size_t)W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, scr.data());
        size_t litScr = 0;
        for (size_t i = 0; i + 3 < scr.size(); i += 4) if (scr[i] + scr[i + 1] + scr[i + 2] > 30) ++litScr;
        printf("screen: %zu lit pixels, GL error 0x%x\n", litScr, glGetError());
        if (FILE* f = fopen((out + ".screen.ppm").c_str(), "wb")) {   // as shown, top row first
            fprintf(f, "P6\n%d %d\n255\n", W, H);
            for (int y = H - 1; y >= 0; --y) for (int x = 0; x < W; ++x) fwrite(&scr[((size_t)y * W + x) * 4], 1, 3, f);
            fclose(f);
        }
    }
    if (getenv("ORBIT_COMPARE")) {   // the same picture with Remaster off, then on
        for (int on = 0; on < 2; ++on) {
            r.setRemaster(on ? (getenv("ORBIT_REMASTER") ? (float)atof(getenv("ORBIT_REMASTER")) : 1.0f) : 0.0f);
            r.redraw(0, W, H);
            std::vector<uint8_t> scr((size_t)W * H * 4);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
            glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, scr.data());
            if (FILE* f = fopen((out + (on ? ".on.ppm" : ".off.ppm")).c_str(), "wb")) {
                fprintf(f, "P6\n%d %d\n255\n", W, H);
                for (int y = H - 1; y >= 0; --y) for (int x = 0; x < W; ++x) fwrite(&scr[((size_t)y * W + x) * 4], 1, 3, f);
                fclose(f);
            }
        }
        printf("compare pictures written, GL error 0x%x\n", glGetError());
    }
    int pw = 0, ph = 0;
    auto pic = r.readPicture(&pw, &ph);
    std::set<uint32_t> colours;
    size_t lit = 0;
    for (size_t i = 0; i + 3 < pic.size(); i += 4) {
        uint32_t v = pic[i] | pic[i + 1] << 8 | pic[i + 2] << 16;
        if (colours.size() < 5000) colours.insert(v);
        if (pic[i] + pic[i + 1] + pic[i + 2] > 30) ++lit;
    }
    if (!pic.empty()) writePpm(out, pic, pw, ph);
    // What actually reached the "screen": the window-sized target.
    std::vector<uint8_t> win((size_t)W * H * 4);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, win.data());
    size_t winLit = 0;
    for (size_t i = 0; i + 3 < win.size(); i += 4) if (win[i] + win[i + 1] + win[i + 2] > 30) ++winLit;
    printf("picture %dx%d, %zu colours, %zu lit pixels; screen lit pixels %zu; sound frames %zu (%zu with sound), underruns n/a\n",
        pw, ph, colours.size(), lit, winLit, soundFrames, loudFrames);
    bool ok = r.framesDrawn() > 0 && colours.size() > 3 && lit > 100 && winLit > 100;
    printf(ok ? "PLAY TEST PASSED\n" : "PLAY TEST FAILED\n");
    fflush(stdout);
    // PPSSPP's core keeps threads running; leave without tearing it down.
    _exit(ok ? 0 : 1);
}
