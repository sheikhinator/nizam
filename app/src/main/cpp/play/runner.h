// Orbit's own player for a libretro PSP core (PPSSPP's core, built on its own with no
// PPSSPP screens). This part is portable: it needs a current OpenGL ES 3 context and
// a place to draw, and nothing else from the platform.
#pragma once
#include <atomic>
#include <cstdint>
#include <functional>
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include "libretro.h"

namespace play {

// PSP button bits, the same numbers the Kotlin side uses.
enum : uint32_t {
    SELECT = 0x1, START = 0x8, UP = 0x10, RIGHT = 0x20, DOWN = 0x40, LEFT = 0x80,
    L = 0x100, R = 0x200, TRIANGLE = 0x1000, CIRCLE = 0x2000, CROSS = 0x4000, SQUARE = 0x8000,
};

/** Stereo 16-bit samples between the core and the sound output. One writer, one reader. */
class AudioRing {
public:
    explicit AudioRing(size_t frames = 16384) : buf_(frames * 2), cap_(frames) {}
    size_t write(const int16_t* data, size_t frames);
    size_t read(int16_t* out, size_t frames);   // fills the rest with silence
    size_t queued() const { return w_.load() - r_.load(); }
    size_t capacity() const { return cap_; }
    void clear() { r_.store(w_.load()); }
    std::atomic<uint64_t> underruns{0};
private:
    std::vector<int16_t> buf_;
    size_t cap_;
    std::atomic<size_t> w_{0}, r_{0};
};

struct Config {
    std::string corePath;      // the core library file
    std::string systemDir;     // the core looks for its data in <systemDir>/PPSSPP
    std::string saveDir;       // the memory stick
    std::string nickname = "PSP";
    std::map<std::string, std::string> options;   // ppsspp_* settings chosen in our menu
    std::function<void(int level, const std::string&)> log;
    std::function<void(const std::string&)> message;   // short notes for the screen
};

class Runner {
public:
    static Runner* current;   // libretro calls back without a pointer

    ~Runner();
    /** Opens the core. No GL needed yet. */
    bool open(const Config& cfg, std::string* err);
    /** Starts a game. A GLES3 context must be current on this thread. */
    bool load(const std::string& gamePath, std::string* err);
    /** One PSP frame (1/59.94 s). Draws into framebuffer `target` of size w x h. */
    void frame(unsigned target, int w, int h);
    /** Draws the last picture again (when paused, or the screen size changed). */
    void redraw(unsigned target, int w, int h);
    void unload();

    void setButtons(uint32_t bits) { buttons_.store(bits); }
    void setStick(int x, int y) { stickX_.store(x); stickY_.store(y); }   // 0..255, 128 = middle
    void setOption(const std::string& key, const std::string& value);
    void setStretch(bool s) { stretch_ = s; }
    /** Sharp upscale filter when the picture is enlarged to the screen (off: plain smooth scaling). */
    void setSharpen(bool s) { sharpen_ = s; }
    /** Remaster look: glow, soft shading, richer colour. */
    /** Remaster's lighting and colour: 0 off, 0.6 light, 1 normal, 1.6 strong. */
    void setRemaster(float strength) { remaster_.store(strength); }
    /** While fast forward is on, the core's sound is thrown away instead of queued. */
    void setMuted(bool m) { muted_.store(m); }
    /** Sound frames the core has made so far. They follow the PSP's own clock, so they
     *  say how much PSP time each run() covered (a 30 fps game covers two vblanks). */
    uint64_t soundMade() const { return soundMade_.load(); }
    void addSound(const int16_t* d, size_t frames) {
        soundMade_.fetch_add(frames);
        if (!muted_.load()) audio.write(d, frames);
    }

    bool saveState(const std::string& path, std::string* err);
    bool loadState(const std::string& path, std::string* err);

    AudioRing audio;
    double fps() const { return av_.timing.fps > 1 ? av_.timing.fps : 59.94; }
    double sampleRate() const { return av_.timing.sample_rate > 1 ? av_.timing.sample_rate : 44100; }
    bool wantsShutdown() const { return shutdown_; }
    uint64_t framesRun() const { return frames_; }
    uint64_t framesDrawn() const { return drawn_; }
    int pictureW() const { return lastW_; }
    int pictureH() const { return lastH_; }
    bool hardware() const { return hw_.context_type != RETRO_HW_CONTEXT_NONE; }
    /** Reads back the core's last picture as RGBA, top row first (tests, screenshots). */
    std::vector<uint8_t> readPicture(int* w, int* h);

    // ---- called from the libretro callbacks ----
    bool environment(unsigned cmd, void* data);
    void video(const void* data, unsigned w, unsigned h, size_t pitch);
    int16_t inputState(unsigned port, unsigned device, unsigned index, unsigned id);
    void logLine(int level, const char* text);

private:
    bool sym(void** out, const char* name);
    void makeTarget(unsigned w, unsigned h);
    void present(unsigned target, int w, int h);
    bool passesReady();

    Config cfg_;
    void* lib_ = nullptr;
    bool inited_ = false, loaded_ = false, shutdown_ = false;
    std::atomic<uint64_t> soundMade_{0};
    std::atomic<bool> muted_{false};
    bool sharpen_ = false;
    std::atomic<float> remaster_{0.0f};
    unsigned prog_ = 0, brightProg_ = 0, blurProg_ = 0, vao_ = 0, srcTex_ = 0, srcFbo_ = 0; int srcW_ = 0, srcH_ = 0;
    unsigned glowTex_[2] = {0, 0}, glowFbo_[2] = {0, 0}; int glowW_ = 0, glowH_ = 0;
    bool progFailed_ = false;
    retro_hw_render_callback hw_{};
    retro_system_av_info av_{};
    retro_pixel_format pixfmt_ = RETRO_PIXEL_FORMAT_0RGB1555;

    // core entry points
    void (*r_init)() = nullptr;
    void (*r_deinit)() = nullptr;
    void (*r_set_environment)(retro_environment_t) = nullptr;
    void (*r_set_video_refresh)(retro_video_refresh_t) = nullptr;
    void (*r_set_audio_sample)(retro_audio_sample_t) = nullptr;
    void (*r_set_audio_sample_batch)(retro_audio_sample_batch_t) = nullptr;
    void (*r_set_input_poll)(retro_input_poll_t) = nullptr;
    void (*r_set_input_state)(retro_input_state_t) = nullptr;
    void (*r_get_system_av_info)(retro_system_av_info*) = nullptr;
    bool (*r_load_game)(const retro_game_info*) = nullptr;
    void (*r_unload_game)() = nullptr;
    void (*r_run)() = nullptr;
    size_t (*r_serialize_size)() = nullptr;
    bool (*r_serialize)(void*, size_t) = nullptr;
    bool (*r_unserialize)(const void*, size_t) = nullptr;
    void (*r_set_controller_port_device)(unsigned, unsigned) = nullptr;

    // options: what the core offered, and what was chosen
    std::mutex optLock_;
    std::map<std::string, std::string> defaults_;
    std::map<std::string, std::string> values_;
    std::map<std::string, std::string> handedOut_;   // keeps the strings alive for the core
    bool optionsChanged_ = false;
    std::string sysDirC_, saveDirC_, nickC_;

    // picture
    unsigned fbo_ = 0, color_ = 0, depth_ = 0, fboW_ = 0, fboH_ = 0;   // the core draws here
    unsigned swTex_ = 0, swFbo_ = 0, swW_ = 0, swH_ = 0;               // software frames
    int lastW_ = 0, lastH_ = 0;
    bool lastIsSoftware_ = false, havePicture_ = false;
    bool stretch_ = false;
    unsigned curTarget_ = 0; int curW_ = 0, curH_ = 0;
    std::vector<uint8_t> swCopy_;

    std::atomic<uint32_t> buttons_{0};
    std::atomic<int> stickX_{128}, stickY_{128};
    uint64_t frames_ = 0, drawn_ = 0;
};

}  // namespace play
