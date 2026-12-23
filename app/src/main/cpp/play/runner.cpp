// Orbit's player for a libretro PSP core. See runner.h.
#include "runner.h"
#include "vfs.h"

#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <dlfcn.h>
#include <algorithm>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <fstream>

namespace play {

Runner* Runner::current = nullptr;

// ---------------- sound ring ----------------

size_t AudioRing::write(const int16_t* data, size_t frames) {
    size_t w = w_.load(std::memory_order_relaxed), r = r_.load(std::memory_order_acquire);
    size_t space = cap_ - (w - r);
    if (frames > space) frames = space;   // full: the newest bit is dropped, the player catches up
    for (size_t i = 0; i < frames; ++i) {
        size_t at = ((w + i) % cap_) * 2;
        buf_[at] = data[i * 2];
        buf_[at + 1] = data[i * 2 + 1];
    }
    w_.store(w + frames, std::memory_order_release);
    return frames;
}

size_t AudioRing::read(int16_t* out, size_t frames) {
    size_t r = r_.load(std::memory_order_relaxed), w = w_.load(std::memory_order_acquire);
    size_t have = w - r, n = frames < have ? frames : have;
    for (size_t i = 0; i < n; ++i) {
        size_t at = ((r + i) % cap_) * 2;
        out[i * 2] = buf_[at];
        out[i * 2 + 1] = buf_[at + 1];
    }
    if (n < frames) {
        memset(out + n * 2, 0, (frames - n) * 2 * sizeof(int16_t));
        if (have == 0 || n < frames) underruns.fetch_add(1);
    }
    r_.store(r + n, std::memory_order_release);
    return n;
}

// ---------------- callbacks from the core ----------------

namespace {
bool cbEnvironment(unsigned cmd, void* data) { return Runner::current && Runner::current->environment(cmd, data); }
void cbVideo(const void* d, unsigned w, unsigned h, size_t p) { if (Runner::current) Runner::current->video(d, w, h, p); }
void cbAudio(int16_t l, int16_t r) { int16_t s[2] = {l, r}; if (Runner::current) Runner::current->addSound(s, 1); }
size_t cbAudioBatch(const int16_t* d, size_t frames) {
    if (Runner::current) Runner::current->addSound(d, frames);
    return frames;   // always "taken": a full ring drops samples instead of stalling the PSP
}
void cbPoll() {}
int16_t cbInput(unsigned port, unsigned device, unsigned index, unsigned id) {
    return Runner::current ? Runner::current->inputState(port, device, index, id) : 0;
}
void cbLog(enum retro_log_level level, const char* fmt, ...) {
    char buf[2048];
    va_list ap; va_start(ap, fmt); vsnprintf(buf, sizeof buf, fmt, ap); va_end(ap);
    if (Runner::current) Runner::current->logLine((int)level, buf);
}

retro_proc_address_t cbProc(const char* name) {
    void* p = dlsym(RTLD_DEFAULT, name);
    if (!p) p = (void*)eglGetProcAddress(name);
    return (retro_proc_address_t)p;
}

// What get_current_framebuffer hands out. Set when our framebuffer is (re)made.
std::atomic<unsigned> g_coreFbo{0};
uintptr_t cbCurrentFramebuffer() { return g_coreFbo.load(); }

uint32_t joypadMask(uint32_t b) {
    uint32_t m = 0;
    auto on = [&](uint32_t bit, unsigned id) { if (b & bit) m |= 1u << id; };
    on(CROSS, RETRO_DEVICE_ID_JOYPAD_B);
    on(SQUARE, RETRO_DEVICE_ID_JOYPAD_Y);
    on(SELECT, RETRO_DEVICE_ID_JOYPAD_SELECT);
    on(START, RETRO_DEVICE_ID_JOYPAD_START);
    on(UP, RETRO_DEVICE_ID_JOYPAD_UP);
    on(DOWN, RETRO_DEVICE_ID_JOYPAD_DOWN);
    on(LEFT, RETRO_DEVICE_ID_JOYPAD_LEFT);
    on(RIGHT, RETRO_DEVICE_ID_JOYPAD_RIGHT);
    on(CIRCLE, RETRO_DEVICE_ID_JOYPAD_A);
    on(TRIANGLE, RETRO_DEVICE_ID_JOYPAD_X);
    on(L, RETRO_DEVICE_ID_JOYPAD_L);
    on(R, RETRO_DEVICE_ID_JOYPAD_R);
    return m;
}
}  // namespace

// ---------------- opening the core ----------------

Runner::~Runner() { unload(); if (current == this) current = nullptr; }

bool Runner::sym(void** out, const char* name) {
    *out = dlsym(lib_, name);
    return *out != nullptr;
}

bool Runner::open(const Config& cfg, std::string* err) {
    cfg_ = cfg;
    values_ = cfg.options;
    current = this;
    lib_ = dlopen(cfg.corePath.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!lib_) { *err = std::string("couldn't open the PSP core: ") + dlerror(); return false; }
#define SYM(var, name) if (!sym((void**)&var, name)) { *err = "the PSP core has no " name; return false; }
    SYM(r_init, "retro_init");
    SYM(r_deinit, "retro_deinit");
    SYM(r_set_environment, "retro_set_environment");
    SYM(r_set_video_refresh, "retro_set_video_refresh");
    SYM(r_set_audio_sample, "retro_set_audio_sample");
    SYM(r_set_audio_sample_batch, "retro_set_audio_sample_batch");
    SYM(r_set_input_poll, "retro_set_input_poll");
    SYM(r_set_input_state, "retro_set_input_state");
    SYM(r_get_system_av_info, "retro_get_system_av_info");
    SYM(r_load_game, "retro_load_game");
    SYM(r_unload_game, "retro_unload_game");
    SYM(r_run, "retro_run");
    SYM(r_serialize_size, "retro_serialize_size");
    SYM(r_serialize, "retro_serialize");
    SYM(r_unserialize, "retro_unserialize");
    SYM(r_set_controller_port_device, "retro_set_controller_port_device");
#undef SYM
    sysDirC_ = cfg.systemDir;
    saveDirC_ = cfg.saveDir;
    nickC_ = cfg.nickname;
    r_set_environment(cbEnvironment);
    r_set_video_refresh(cbVideo);
    r_set_audio_sample(cbAudio);
    r_set_audio_sample_batch(cbAudioBatch);
    r_set_input_poll(cbPoll);
    r_set_input_state(cbInput);
    r_init();
    inited_ = true;
    return true;
}

bool Runner::load(const std::string& gamePath, std::string* err) {
    retro_game_info info{};
    info.path = gamePath.c_str();
    if (!r_load_game(&info)) { *err = "the PSP core couldn't start this game"; return false; }
    loaded_ = true;
    r_set_controller_port_device(0, RETRO_DEVICE_JOYPAD);
    r_get_system_av_info(&av_);
    if (hw_.context_type != RETRO_HW_CONTEXT_NONE) {
        makeTarget(av_.geometry.max_width, av_.geometry.max_height);
        if (hw_.context_reset) hw_.context_reset();
    }
    return true;
}

void Runner::unload() {
    if (loaded_) {
        if (hw_.context_type != RETRO_HW_CONTEXT_NONE && hw_.context_destroy) hw_.context_destroy();
        r_unload_game();
        loaded_ = false;
    }
    if (inited_) { r_deinit(); inited_ = false; }
    if (fbo_) { glDeleteFramebuffers(1, &fbo_); fbo_ = 0; }
    if (color_) { glDeleteRenderbuffers(1, &color_); color_ = 0; }
    if (depth_) { glDeleteRenderbuffers(1, &depth_); depth_ = 0; }
    if (swFbo_) { glDeleteFramebuffers(1, &swFbo_); swFbo_ = 0; }
    if (swTex_) { glDeleteTextures(1, &swTex_); swTex_ = 0; }
    if (srcFbo_) { glDeleteFramebuffers(1, &srcFbo_); srcFbo_ = 0; }
    if (srcTex_) { glDeleteTextures(1, &srcTex_); srcTex_ = 0; }
    srcW_ = srcH_ = 0;
    for (unsigned* p : {&prog_, &brightProg_, &blurProg_}) if (*p) { glDeleteProgram(*p); *p = 0; }
    for (int i = 0; i < 2; ++i) {
        if (glowFbo_[i]) { glDeleteFramebuffers(1, &glowFbo_[i]); glowFbo_[i] = 0; }
        if (glowTex_[i]) { glDeleteTextures(1, &glowTex_[i]); glowTex_[i] = 0; }
    }
    glowW_ = glowH_ = 0;
    if (vao_) { glDeleteVertexArrays(1, &vao_); vao_ = 0; }
    // The core library stays loaded: PPSSPP's core keeps global state and threads,
    // and a game ends by ending the whole PSP process.
}

// ---------------- options ----------------

void Runner::setOption(const std::string& key, const std::string& value) {
    std::lock_guard<std::mutex> g(optLock_);
    if (values_[key] != value) { values_[key] = value; optionsChanged_ = true; }
}

// ---------------- environment ----------------

bool Runner::environment(unsigned cmd, void* data) {
    switch (cmd) {
    case RETRO_ENVIRONMENT_SET_HW_RENDER: {
        auto* cb = (retro_hw_render_callback*)data;
        switch (cb->context_type) {
        case RETRO_HW_CONTEXT_OPENGLES2:
        case RETRO_HW_CONTEXT_OPENGLES3:
        case RETRO_HW_CONTEXT_OPENGLES_VERSION:
            break;
        default:
            return false;   // only OpenGL ES here
        }
        cb->get_current_framebuffer = cbCurrentFramebuffer;
        cb->get_proc_address = cbProc;
        hw_ = *cb;
        return true;
    }
    case RETRO_ENVIRONMENT_GET_VFS_INTERFACE: {
        auto* info = (retro_vfs_interface_info*)data;
        if (!info || info->required_interface_version > vfs::kVersion) return false;
        info->required_interface_version = vfs::kVersion;
        info->iface = const_cast<retro_vfs_interface*>(vfs::table());
        return true;
    }
    case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
        *(unsigned*)data = RETRO_HW_CONTEXT_OPENGLES3;
        return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
        auto f = *(const retro_pixel_format*)data;
        if (f != RETRO_PIXEL_FORMAT_XRGB8888 && f != RETRO_PIXEL_FORMAT_RGB565 && f != RETRO_PIXEL_FORMAT_0RGB1555) return false;
        pixfmt_ = f;
        return true;
    }
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: *(const char**)data = sysDirC_.c_str(); return true;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *(const char**)data = saveDirC_.c_str(); return true;
    case RETRO_ENVIRONMENT_GET_USERNAME: *(const char**)data = nickC_.c_str(); return true;
    case RETRO_ENVIRONMENT_GET_LANGUAGE: *(unsigned*)data = RETRO_LANGUAGE_ENGLISH; return true;
    case RETRO_ENVIRONMENT_GET_JIT_CAPABLE: *(bool*)data = true; return true;
    case RETRO_ENVIRONMENT_GET_FASTFORWARDING: *(bool*)data = false; return true;
    case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
    case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *(unsigned*)data = 2; return true;
    case RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION: *(unsigned*)data = 1; return true;
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: ((retro_log_callback*)data)->log = cbLog; return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: {
        const retro_core_options_v2* o = (cmd == RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2)
            ? (const retro_core_options_v2*)data : ((const retro_core_options_v2_intl*)data)->us;
        if (!o) return false;
        std::lock_guard<std::mutex> g(optLock_);
        for (auto* d = o->definitions; d && d->key; ++d)
            defaults_[d->key] = d->default_value ? d->default_value : (d->values[0].value ? d->values[0].value : "");
        return true;
    }
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL: {
        const retro_core_option_definition* d = (cmd == RETRO_ENVIRONMENT_SET_CORE_OPTIONS)
            ? (const retro_core_option_definition*)data : ((const retro_core_options_intl*)data)->us;
        std::lock_guard<std::mutex> g(optLock_);
        for (; d && d->key; ++d)
            defaults_[d->key] = d->default_value ? d->default_value : (d->values[0].value ? d->values[0].value : "");
        return true;
    }
    case RETRO_ENVIRONMENT_SET_VARIABLES: {
        std::lock_guard<std::mutex> g(optLock_);
        for (auto* v = (const retro_variable*)data; v && v->key; ++v) {
            // "Description; first|second|third": the first choice is the default.
            std::string s = v->value ? v->value : "";
            size_t semi = s.find("; ");
            std::string choices = semi == std::string::npos ? s : s.substr(semi + 2);
            defaults_[v->key] = choices.substr(0, choices.find('|'));
        }
        return true;
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        auto* v = (retro_variable*)data;
        if (!v || !v->key) return false;
        std::lock_guard<std::mutex> g(optLock_);
        auto it = values_.find(v->key);
        std::string val;
        if (it != values_.end()) val = it->second;
        else {
            auto d = defaults_.find(v->key);
            if (d == defaults_.end()) { v->value = nullptr; return false; }
            val = d->second;
        }
        auto& kept = handedOut_[v->key];
        if (kept != val) kept = val;   // the pointer stays valid until the value changes
        v->value = kept.c_str();
        return true;
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: {
        std::lock_guard<std::mutex> g(optLock_);
        *(bool*)data = optionsChanged_;
        optionsChanged_ = false;
        return true;
    }
    case RETRO_ENVIRONMENT_SET_MESSAGE: {
        auto* m = (const retro_message*)data;
        if (m && m->msg) { logLine(RETRO_LOG_INFO, m->msg); if (cfg_.message) cfg_.message(m->msg); }
        return true;
    }
    case RETRO_ENVIRONMENT_SET_MESSAGE_EXT: {
        auto* m = (const retro_message_ext*)data;
        if (m && m->msg) { logLine(m->level, m->msg); if (cfg_.message && m->target != RETRO_MESSAGE_TARGET_LOG) cfg_.message(m->msg); }
        return true;
    }
    case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
        av_ = *(const retro_system_av_info*)data;
        if (loaded_ && hw_.context_type != RETRO_HW_CONTEXT_NONE &&
            (av_.geometry.max_width > fboW_ || av_.geometry.max_height > fboH_))
            makeTarget(av_.geometry.max_width, av_.geometry.max_height);
        return true;
    case RETRO_ENVIRONMENT_SET_GEOMETRY:
        av_.geometry = *(const retro_game_geometry*)data;
        return true;
    case RETRO_ENVIRONMENT_SHUTDOWN:
        shutdown_ = true;
        return true;
    // Accepted and not needed here.
    case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
    case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_UPDATE_DISPLAY_CALLBACK:
    case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
    case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
    case RETRO_ENVIRONMENT_SET_ROTATION:
        return true;
    default:
        return false;
    }
}

// ---------------- input ----------------

int16_t Runner::inputState(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port != 0) return 0;
    if (device == RETRO_DEVICE_JOYPAD) {
        uint32_t m = joypadMask(buttons_.load());
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)m;
        return (m >> id) & 1;
    }
    if (device == RETRO_DEVICE_ANALOG && index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
        int v = id == RETRO_DEVICE_ID_ANALOG_X ? stickX_.load() : stickY_.load();
        int out = (v - 128) * 258;   // 0..255 -> about -32767..32767, down is positive
        if (out > 32767) out = 32767;
        if (out < -32767) out = -32767;
        return (int16_t)out;
    }
    return 0;
}

void Runner::logLine(int level, const char* text) {
    std::string s(text);
    while (!s.empty() && (s.back() == '\n' || s.back() == '\r')) s.pop_back();
    if (cfg_.log) cfg_.log(level, s);
}

// ---------------- picture ----------------

void Runner::makeTarget(unsigned w, unsigned h) {
    if (w == 0 || h == 0) { w = 480; h = 272; }
    if (!fbo_) glGenFramebuffers(1, &fbo_);
    if (!color_) glGenRenderbuffers(1, &color_);
    if (!depth_) glGenRenderbuffers(1, &depth_);
    glBindRenderbuffer(GL_RENDERBUFFER, color_);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, w, h);
    glBindRenderbuffer(GL_RENDERBUFFER, depth_);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, w, h);
    glBindRenderbuffer(GL_RENDERBUFFER, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo_);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, color_);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, depth_);
    GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    fboW_ = w; fboH_ = h;
    g_coreFbo.store(fbo_);
    char line[160];
    snprintf(line, sizeof line, "Orbit: picture buffer %ux%u (%s)", w, h, st == GL_FRAMEBUFFER_COMPLETE ? "ready" : "NOT complete");
    logLine(st == GL_FRAMEBUFFER_COMPLETE ? RETRO_LOG_INFO : RETRO_LOG_ERROR, line);
}

void Runner::video(const void* data, unsigned w, unsigned h, size_t pitch) {
    if (!data) return;   // "same as last time": the last picture is drawn again
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        lastIsSoftware_ = false;
    } else {
        // A picture in memory: copy it into a texture we can draw from.
        lastIsSoftware_ = true;
        if (!swTex_) glGenTextures(1, &swTex_);
        if (!swFbo_) glGenFramebuffers(1, &swFbo_);
        glBindTexture(GL_TEXTURE_2D, swTex_);
        if (swW_ != w || swH_ != h) {
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            swW_ = w; swH_ = h;
            glBindFramebuffer(GL_FRAMEBUFFER, swFbo_);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, swTex_, 0);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
        }
        swCopy_.resize((size_t)w * h * 4);
        const uint8_t* src = (const uint8_t*)data;
        // Turn it into RGBA, bottom row first, as OpenGL wants.
        for (unsigned y = 0; y < h; ++y) {
            const uint8_t* row = src + (size_t)(h - 1 - y) * pitch;
            uint8_t* o = &swCopy_[(size_t)y * w * 4];
            for (unsigned x = 0; x < w; ++x, o += 4) {
                uint32_t r, g, b;
                if (pixfmt_ == RETRO_PIXEL_FORMAT_XRGB8888) {
                    uint32_t p = ((const uint32_t*)row)[x];
                    r = (p >> 16) & 255; g = (p >> 8) & 255; b = p & 255;
                } else if (pixfmt_ == RETRO_PIXEL_FORMAT_RGB565) {
                    uint32_t p = ((const uint16_t*)row)[x];
                    r = ((p >> 11) & 31) * 255 / 31; g = ((p >> 5) & 63) * 255 / 63; b = (p & 31) * 255 / 31;
                } else {
                    uint32_t p = ((const uint16_t*)row)[x];
                    r = ((p >> 10) & 31) * 255 / 31; g = ((p >> 5) & 31) * 255 / 31; b = (p & 31) * 255 / 31;
                }
                o[0] = (uint8_t)r; o[1] = (uint8_t)g; o[2] = (uint8_t)b; o[3] = 255;
            }
        }
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, swCopy_.data());
        glBindTexture(GL_TEXTURE_2D, 0);
    }
    lastW_ = (int)w; lastH_ = (int)h;
    havePicture_ = true;
    ++drawn_;
}

namespace {
// Orbit's picture passes, written for Orbit.
// - Sharp upscale: smooth enlargement, then contrast-adaptive sharpening.
// - Remaster look: soft glow on bright parts, deeper soft shading in darker corners,
//   richer colour and a gentle contrast curve. Worked out from the finished picture.
const char* kVert = R"(#version 300 es
out vec2 uv;
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    uv = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
})";

// Final pass: from the game picture to the screen.
const char* kFrag = R"(#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D src;
uniform sampler2D glow;
uniform vec2 texel;
uniform float sharp;
uniform float remaster;
out vec4 color;
const vec3 W = vec3(0.299, 0.587, 0.114);
void main() {
    // Centre: four taps a quarter step out, which average the picture when it is bigger
    // than the screen and cost nothing visible when it is smaller.
    vec2 q = texel * 0.25;
    vec3 c = 0.25 * (texture(src, uv + vec2(q.x, q.y)).rgb + texture(src, uv + vec2(-q.x, q.y)).rgb
                   + texture(src, uv + vec2(q.x, -q.y)).rgb + texture(src, uv + vec2(-q.x, -q.y)).rgb);
    vec3 col = c;
    if (sharp > 0.5) {
        vec3 n = texture(src, uv + vec2(0.0,  texel.y)).rgb;
        vec3 s = texture(src, uv - vec2(0.0,  texel.y)).rgb;
        vec3 e = texture(src, uv + vec2(texel.x, 0.0)).rgb;
        vec3 w = texture(src, uv - vec2(texel.x, 0.0)).rgb;
        vec3 mn = min(c, min(min(n, s), min(e, w)));
        vec3 mx = max(c, max(max(n, s), max(e, w)));
        vec3 amp = sqrt(clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-4)), 0.0, 1.0));
        vec3 k = -amp / 6.0;
        col = clamp((c + (n + s + e + w) * k) / (1.0 + 4.0 * k), 0.0, 1.0);
    }
    if (remaster > 0.01) {
        float k = remaster;                   // strength: 0.6 light, 1 normal, 1.6 strong
        vec4 g = texture(glow, uv);          // rgb: blurred bright parts, a: blurred brightness
        float l = dot(col, W);
        // Depth: a spot darker than what is around it gets deeper (soft shading), one
        // brighter than its surroundings gets lifted, so shapes stand out.
        float d = l - g.a;
        col *= 1.0 + k * (d < 0.0 ? 1.6 * d : 0.9 * d * (1.0 - l));
        // Glow around lights, bright skies and highlights.
        col += g.rgb * (0.55 * k) * (1.0 - 0.7 * l);
        // Richer colour: lift dull colours more than ones already strong.
        float sat = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));
        col = mix(vec3(dot(col, W)), col, 1.0 + k * (0.30 + 0.45 * (1.0 - sat)));
        // Bright parts roll off softly instead of turning flat white.
        col = max(col, 0.0);
        col = mix(col, 0.78 + 0.22 * (1.0 - exp(-(col - 0.78) / 0.22)), step(0.78, col));
        // Film-like contrast curve, warm in the light and cool in the shade.
        col = clamp(col, 0.0, 1.0);
        col = mix(col, col * col * (3.0 - 2.0 * col), clamp(0.55 * k, 0.0, 1.0));
        float lum = dot(col, W);
        col *= mix(vec3(1.0) + k * vec3(-0.04, -0.01, 0.06), vec3(1.0) + k * vec3(0.05, 0.01, -0.04), smoothstep(0.0, 0.7, lum) * (1.0 - smoothstep(0.75, 1.0, lum)));
        // A soft darkening toward the corners that draws the eye to the middle.
        vec2 v = uv - 0.5;
        col *= 1.0 - k * 0.22 * smoothstep(0.18, 0.62, dot(v, v) * 2.0);
    }
    color = vec4(clamp(col, 0.0, 1.0), 1.0);
})";

// Remaster, step 1: a small copy holding the bright parts (rgb) and the brightness (a).
const char* kBright = R"(#version 300 es
precision mediump float;
in vec2 uv;
uniform sampler2D src;
uniform vec2 texel;
out vec4 color;
void main() {
    vec2 q = texel;
    vec3 c = 0.25 * (texture(src, uv + vec2(q.x, q.y)).rgb + texture(src, uv + vec2(-q.x, q.y)).rgb
                   + texture(src, uv + vec2(q.x, -q.y)).rgb + texture(src, uv + vec2(-q.x, -q.y)).rgb);
    float l = dot(c, vec3(0.299, 0.587, 0.114));
    color = vec4(c * smoothstep(0.45, 0.90, l), l);
})";

// Remaster, step 2: a soft blur, once across and once down.
const char* kBlur = R"(#version 300 es
precision mediump float;
in vec2 uv;
uniform sampler2D src;
uniform vec2 dir;
out vec4 color;
void main() {
    vec4 s = texture(src, uv) * 0.227;
    s += (texture(src, uv + dir * 1.385) + texture(src, uv - dir * 1.385)) * 0.316;
    s += (texture(src, uv + dir * 3.231) + texture(src, uv - dir * 3.231)) * 0.070;
    color = s;
})";

unsigned compile(unsigned type, const char* src, std::string* log) {
    unsigned s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char b[1024] = {0}; glGetShaderInfoLog(s, sizeof b, nullptr, b); *log = b; glDeleteShader(s); return 0; }
    return s;
}

unsigned link(const char* frag, std::string* why) {
    unsigned v = compile(GL_VERTEX_SHADER, kVert, why);
    unsigned f = v ? compile(GL_FRAGMENT_SHADER, frag, why) : 0;
    unsigned p = 0;
    if (v && f) {
        p = glCreateProgram();
        glAttachShader(p, v); glAttachShader(p, f);
        glLinkProgram(p);
        GLint ok = 0; glGetProgramiv(p, GL_LINK_STATUS, &ok);
        if (!ok) { char b[1024] = {0}; glGetProgramInfoLog(p, sizeof b, nullptr, b); *why = b; glDeleteProgram(p); p = 0; }
    }
    if (v) glDeleteShader(v);
    if (f) glDeleteShader(f);
    return p;
}

void makeTex(unsigned* tex, unsigned* fbo, int w, int h) {
    if (!*tex) { glGenTextures(1, tex); glGenFramebuffers(1, fbo); }
    glBindTexture(GL_TEXTURE_2D, *tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glBindFramebuffer(GL_FRAMEBUFFER, *fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, *tex, 0);
    glBindTexture(GL_TEXTURE_2D, 0);
}
}

bool Runner::passesReady() {
    if (prog_) return true;
    if (progFailed_) return false;
    std::string why;
    prog_ = link(kFrag, &why);
    if (prog_) brightProg_ = link(kBright, &why);
    if (brightProg_) blurProg_ = link(kBlur, &why);
    if (!prog_ || !brightProg_ || !blurProg_) {
        progFailed_ = true;
        for (unsigned* p : {&prog_, &brightProg_, &blurProg_}) if (*p) { glDeleteProgram(*p); *p = 0; }
        logLine(RETRO_LOG_WARN, ("Orbit: picture filters unavailable, using smooth scaling: " + why).c_str());
        return false;
    }
    glGenVertexArrays(1, &vao_);
    logLine(RETRO_LOG_INFO, "Orbit: sharp filter ready");
    logLine(RETRO_LOG_INFO, "Orbit: remaster lighting ready");
    return true;
}

void Runner::present(unsigned target, int tw, int th) {
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    glDisable(GL_SCISSOR_TEST);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glViewport(0, 0, tw, th);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    if (havePicture_ && lastW_ > 0 && lastH_ > 0) {
        int x0 = 0, y0 = 0, x1 = tw, y1 = th;
        if (!stretch_) {
            // Keep the PSP's own shape (480 x 272), as big as fits.
            double s = std::min((double)tw / 480.0, (double)th / 272.0);
            int dw = (int)(480.0 * s), dh = (int)(272.0 * s);
            x0 = (tw - dw) / 2; y0 = (th - dh) / 2; x1 = x0 + dw; y1 = y0 + dh;
        }
        const int dw = x1 - x0, dh = y1 - y0;
        float remaster = remaster_.load();
        bool passes = (sharpen_ || remaster > 0.01f) && dw > 0 && dh > 0 && passesReady();
        if (passes) {
            // Copy the core's picture into a texture of its own size.
            if (srcW_ != lastW_ || srcH_ != lastH_) { makeTex(&srcTex_, &srcFbo_, lastW_, lastH_); srcW_ = lastW_; srcH_ = lastH_; }
            glBindFramebuffer(GL_READ_FRAMEBUFFER, lastIsSoftware_ ? swFbo_ : fbo_);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, srcFbo_);
            glBlitFramebuffer(0, 0, lastW_, lastH_, 0, 0, lastW_, lastH_, GL_COLOR_BUFFER_BIT, GL_NEAREST);

            glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST);
            glDisable(GL_CULL_FACE); glDisable(GL_DITHER);
            glActiveTexture(GL_TEXTURE0);
            glBindSampler(0, 0);
            glBindVertexArray(vao_);
            const int gw = std::max(dw / 4, 8), gh = std::max(dh / 4, 8);
            if (remaster > 0.01f) {
                if (glowW_ != gw || glowH_ != gh) {
                    makeTex(&glowTex_[0], &glowFbo_[0], gw, gh);
                    makeTex(&glowTex_[1], &glowFbo_[1], gw, gh);
                    glowW_ = gw; glowH_ = gh;
                }
                glViewport(0, 0, gw, gh);
                glBindFramebuffer(GL_FRAMEBUFFER, glowFbo_[0]);
                glUseProgram(brightProg_);
                glBindTexture(GL_TEXTURE_2D, srcTex_);
                glUniform1i(glGetUniformLocation(brightProg_, "src"), 0);
                glUniform2f(glGetUniformLocation(brightProg_, "texel"), 0.5f / gw, 0.5f / gh);
                glDrawArrays(GL_TRIANGLES, 0, 3);
                glUseProgram(blurProg_);
                glUniform1i(glGetUniformLocation(blurProg_, "src"), 0);
                GLint uDir = glGetUniformLocation(blurProg_, "dir");
                for (int pass = 0; pass < 2; ++pass) {
                    glBindFramebuffer(GL_FRAMEBUFFER, glowFbo_[1]);
                    glBindTexture(GL_TEXTURE_2D, glowTex_[0]);
                    glUniform2f(uDir, 1.0f / gw, 0.0f);
                    glDrawArrays(GL_TRIANGLES, 0, 3);
                    glBindFramebuffer(GL_FRAMEBUFFER, glowFbo_[0]);
                    glBindTexture(GL_TEXTURE_2D, glowTex_[1]);
                    glUniform2f(uDir, 0.0f, 1.0f / gh);
                    glDrawArrays(GL_TRIANGLES, 0, 3);
                }
            }

            glBindFramebuffer(GL_FRAMEBUFFER, target);
            glViewport(x0, y0, dw, dh);
            glUseProgram(prog_);
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, remaster > 0.01f ? glowTex_[0] : srcTex_);
            glBindSampler(1, 0);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, srcTex_);
            glUniform1i(glGetUniformLocation(prog_, "src"), 0);
            glUniform1i(glGetUniformLocation(prog_, "glow"), 1);
            // Neighbours one screen pixel away, or one picture pixel when the picture is smaller.
            glUniform2f(glGetUniformLocation(prog_, "texel"), 1.0f / std::min(lastW_, dw), 1.0f / std::min(lastH_, dh));
            glUniform1f(glGetUniformLocation(prog_, "sharp"), sharpen_ ? 1.0f : 0.0f);
            glUniform1f(glGetUniformLocation(prog_, "remaster"), remaster);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            glBindVertexArray(0);
            glUseProgram(0);
            glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, 0);
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, 0);
        } else {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, lastIsSoftware_ ? swFbo_ : fbo_);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target);
            glBlitFramebuffer(0, 0, lastW_, lastH_, x0, y0, x1, y1, GL_COLOR_BUFFER_BIT, GL_LINEAR);
        }
    }
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
}

void Runner::frame(unsigned target, int w, int h) {
    if (!loaded_) return;
    r_run();
    ++frames_;
    present(target, w, h);
}

void Runner::redraw(unsigned target, int w, int h) { present(target, w, h); }

std::vector<uint8_t> Runner::readPicture(int* w, int* h) {
    std::vector<uint8_t> out;
    *w = lastW_; *h = lastH_;
    if (!havePicture_ || lastW_ <= 0 || lastH_ <= 0) return out;
    out.resize((size_t)lastW_ * lastH_ * 4);
    std::vector<uint8_t> tmp(out.size());
    glBindFramebuffer(GL_READ_FRAMEBUFFER, lastIsSoftware_ ? swFbo_ : fbo_);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glReadPixels(0, 0, lastW_, lastH_, GL_RGBA, GL_UNSIGNED_BYTE, tmp.data());
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    size_t row = (size_t)lastW_ * 4;
    for (int y = 0; y < lastH_; ++y) memcpy(&out[y * row], &tmp[(lastH_ - 1 - y) * row], row);
    return out;
}

// ---------------- save states ----------------

bool Runner::saveState(const std::string& path, std::string* err) {
    if (!loaded_) { *err = "no game is running"; return false; }
    size_t n = r_serialize_size();
    if (n == 0) { *err = "the game can't be saved right now"; return false; }
    std::vector<uint8_t> buf(n);
    if (!r_serialize(buf.data(), n)) { *err = "the game can't be saved right now"; return false; }
    std::string tmp = path + ".part";
    {
        std::ofstream f(tmp, std::ios::binary);
        if (!f) { *err = "couldn't write the save file"; return false; }
        f.write((const char*)buf.data(), (std::streamsize)n);
        if (!f) { *err = "couldn't write the save file"; return false; }
    }
    if (std::rename(tmp.c_str(), path.c_str()) != 0) { *err = "couldn't write the save file"; return false; }
    return true;
}

bool Runner::loadState(const std::string& path, std::string* err) {
    if (!loaded_) { *err = "no game is running"; return false; }
    std::ifstream f(path, std::ios::binary);
    if (!f) { *err = "there is no saved state yet"; return false; }
    std::vector<uint8_t> buf((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
    if (buf.empty() || !r_unserialize(buf.data(), buf.size())) { *err = "that saved state didn't load"; return false; }
    return true;
}

}  // namespace play
