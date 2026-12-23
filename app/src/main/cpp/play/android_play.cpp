// The phone side of Orbit's player: the screen (EGL on the app's SurfaceView), sound
// (AAudio), the controls, and the thread that runs the PSP at its own 59.94 frames a second.
#include <cstdlib>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <time.h>
#include <unistd.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <deque>
#include <functional>
#include <mutex>
#include <string>
#include <thread>
#include <pthread.h>
#include <cstring>

#include "runner.h"
#include "vfs.h"
#include <fcntl.h>
#include <sys/stat.h>

namespace {

const char* TAG = "OrbitPlay";

// ---------------- the system log ----------------

std::mutex g_logLock;
std::deque<std::string> g_lines;
FILE* g_logFile = nullptr;

std::string g_lastError;   // the core's last error line (under g_logLock)

void addLog(const std::string& s) {
    // PPSSPP's core tries to hook its threads up to Java for its own file picker, which we
    // don't use. Harmless, and it floods the log.
    if (s.find("g_attach not set") != std::string::npos) return;
    __android_log_print(ANDROID_LOG_INFO, TAG, "%s", s.c_str());
    std::lock_guard<std::mutex> g(g_logLock);
    g_lines.push_back(s);
    while (g_lines.size() > 600) g_lines.pop_front();
    if (g_logFile) { fputs(s.c_str(), g_logFile); fputc('\n', g_logFile); fflush(g_logFile); }
}

// ---------------- shared state between Kotlin and the PSP thread ----------------

struct Job {
    std::function<std::string()> run;
    std::string result;
    bool done = false;
};

struct State {
    std::mutex lock;
    std::condition_variable cv;
    ANativeWindow* pendingWindow = nullptr;   // a new window to start drawing on
    bool windowChange = false;                 // the window changed (new one, or gone)
    bool windowReleased = true;                // the PSP thread let go of the old one
    bool paused = false;
    bool quit = false;
    std::deque<Job*> jobs;

    std::atomic<int> phase{0};        // 0 starting, 1 running, 2 failed, 3 stopped by the game
    std::string failure;              // why it failed (under lock)
    std::atomic<uint64_t> frames{0}, pictures{0};
    std::atomic<int> fpsX10{0};
    std::atomic<bool> inLoop{false};  // the PSP thread is in its frame loop and may hold a window
    std::string toast;                // a short note for the screen (under lock)
} g;

play::Runner* g_runner = nullptr;
bool g_started = false;

// ---------------- sound ----------------

AAudioStream* g_stream = nullptr;

aaudio_data_callback_result_t onAudio(AAudioStream*, void*, void* data, int32_t frames) {
    if (g_runner) g_runner->audio.read((int16_t*)data, (size_t)frames);
    else memset(data, 0, (size_t)frames * 4);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void onAudioError(AAudioStream*, void*, aaudio_result_t err);

void openAudio(int rate) {
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) { addLog("Orbit: no sound output (AAudio unavailable)"); return; }
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, rate);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setDataCallback(b, onAudio, nullptr);
    AAudioStreamBuilder_setErrorCallback(b, onAudioError, nullptr);
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &g_stream);
    AAudioStreamBuilder_delete(b);
    if (r != AAUDIO_OK) { addLog(std::string("Orbit: sound didn't open: ") + AAudio_convertResultToText(r)); g_stream = nullptr; return; }
    AAudioStream_requestStart(g_stream);
    char line[120];
    snprintf(line, sizeof line, "Orbit: sound on, %d Hz, %d frames a burst", AAudioStream_getSampleRate(g_stream),
             AAudioStream_getFramesPerBurst(g_stream));
    addLog(line);
}

void closeAudio() {
    if (g_stream) { AAudioStream_requestStop(g_stream); AAudioStream_close(g_stream); g_stream = nullptr; }
}

std::atomic<bool> g_audioRestart{false};
void onAudioError(AAudioStream*, void*, aaudio_result_t err) {
    // Headphones plugged in or out: the PSP thread reopens the sound.
    if (err == AAUDIO_ERROR_DISCONNECTED) g_audioRestart = true;
}

// ---------------- the PSP thread ----------------

struct Egl {
    EGLDisplay dpy = EGL_NO_DISPLAY;
    EGLConfig cfg = nullptr;
    EGLContext ctx = EGL_NO_CONTEXT;
    EGLSurface idle = EGL_NO_SURFACE;     // a tiny off-screen surface, so the context lives on while hidden
    EGLSurface win = EGL_NO_SURFACE;
    ANativeWindow* window = nullptr;

    bool init(std::string* err) {
        dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (dpy == EGL_NO_DISPLAY || !eglInitialize(dpy, nullptr, nullptr)) { *err = "no OpenGL display"; return false; }
        const EGLint attr[] = { EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 0, EGL_STENCIL_SIZE, 0, EGL_NONE };
        EGLint n = 0;
        if (!eglChooseConfig(dpy, attr, &cfg, 1, &n) || n == 0) { *err = "this phone has no OpenGL ES 3 screen mode"; return false; }
        const EGLint ca[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
        ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ca);
        if (ctx == EGL_NO_CONTEXT) { *err = "couldn't make an OpenGL ES 3 context"; return false; }
        const EGLint pb[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
        idle = eglCreatePbufferSurface(dpy, cfg, pb);
        if (!eglMakeCurrent(dpy, idle, idle, ctx)) { *err = "couldn't start OpenGL"; return false; }
        char line[256];
        snprintf(line, sizeof line, "Orbit: GPU %s, %s", (const char*)glGetString(GL_RENDERER), (const char*)glGetString(GL_VERSION));
        addLog(line);
        return true;
    }
    void dropWindow() {
        eglMakeCurrent(dpy, idle, idle, ctx);
        if (win != EGL_NO_SURFACE) { eglDestroySurface(dpy, win); win = EGL_NO_SURFACE; }
        if (window) { ANativeWindow_release(window); window = nullptr; }
    }
    bool useWindow(ANativeWindow* w) {
        dropWindow();
        window = w;
        win = eglCreateWindowSurface(dpy, cfg, w, nullptr);
        if (win == EGL_NO_SURFACE || !eglMakeCurrent(dpy, win, win, ctx)) { addLog("Orbit: couldn't draw on the screen"); dropWindow(); return false; }
        eglSwapInterval(dpy, 0);
        return true;
    }
    void size(int* w, int* h) {
        EGLint ew = 0, eh = 0;
        eglQuerySurface(dpy, win, EGL_WIDTH, &ew);
        eglQuerySurface(dpy, win, EGL_HEIGHT, &eh);
        *w = ew; *h = eh;
    }
};

void fail(const std::string& why) {
    addLog("Orbit: " + why);
    { std::lock_guard<std::mutex> l(g.lock); g.failure = why; }
    g.phase = 2;
}

int64_t nowNs() {
    timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return (int64_t)t.tv_sec * 1000000000LL + t.tv_nsec;
}

std::atomic<int> g_speed{1};   // 1 = normal, 2 or 3 = fast forward

void sleepUntil(int64_t t) {
    timespec ts{ (time_t)(t / 1000000000LL), (long)(t % 1000000000LL) };
    clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &ts, nullptr);
}

/** Checks the game can be read before the core gets it, so a missing file gets a plain message. */
bool gameReadable(const std::string& game, std::string* err) {
    const auto* t = play::vfs::table();
    retro_vfs_file_handle* h = t->open(game.c_str(), RETRO_VFS_FILE_ACCESS_READ, 0);
    if (!h) {
        *err = "The game file couldn't be opened (" + std::string(strerror(errno)) + "). It may have been moved or deleted.";
        return false;
    }
    char head[4] = {};
    int64_t size = t->size(h);
    int64_t n = t->read(h, head, sizeof head);
    t->close(h);
    if (size <= 0 || n != (int64_t)sizeof head) {
        *err = "The game file is empty or couldn't be read.";
        return false;
    }
    addLog("Orbit: game file OK, " + std::to_string(size / (1024 * 1024)) + " MB");
    return true;
}

void pspThread(play::Config cfg, std::string game) {
    Egl egl;
    std::string err;
    if (!egl.init(&err)) { fail(err); return; }
    auto* r = new play::Runner();
    cfg.log = [](int lvl, const std::string& s) {
        if (lvl >= RETRO_LOG_ERROR && s.find("g_attach") == std::string::npos) {
            std::lock_guard<std::mutex> l(g_logLock);
            g_lastError = s;
        }
        if (lvl >= RETRO_LOG_INFO) addLog(s);
    };
    cfg.message = [](const std::string& s) { std::lock_guard<std::mutex> l(g.lock); g.toast = s; };
    // Orbit's own picture settings travel with the core's and are taken out here.
    bool sharpen = false;
    auto sh = cfg.options.find("orbit_sharpen");
    if (sh != cfg.options.end()) { sharpen = sh->second == "on"; cfg.options.erase(sh); }
    float remaster = 0.0f;
    auto rm = cfg.options.find("orbit_remaster");
    if (rm != cfg.options.end()) { remaster = (float)atof(rm->second.c_str()); cfg.options.erase(rm); }
    g_speed.store(1);
    if (!r->open(cfg, &err)) { fail(err); return; }
    r->setSharpen(sharpen);
    r->setRemaster(remaster);
    addLog("Orbit: starting " + game);
    if (!gameReadable(game, &err)) { fail(err); return; }
    if (!r->load(game, &err)) { fail(err); return; }
    g_runner = r;
    openAudio((int)(r->sampleRate() + 0.5));
    g.phase = 1;
    g.inLoop = true;

    const double fps = r->fps();
    const int64_t period = (int64_t)(1e9 / fps);
    const size_t audioTarget = (size_t)(r->sampleRate() * 0.07);   // about 70 ms of sound queued
    const double rate = r->sampleRate();
    uint64_t soundBefore = r->soundMade();
    int64_t next = nowNs();
    int64_t fpsStart = next; uint64_t fpsFrames = 0;
    int w = 0, h = 0;

    for (;;) {
        // Kotlin's requests: a new window, pause, quit, save or load a state.
        Job* job = nullptr;
        bool paused;
        {
            std::unique_lock<std::mutex> l(g.lock);
            if (g.windowChange) {
                g.windowChange = false;
                ANativeWindow* nw = g.pendingWindow;
                g.pendingWindow = nullptr;
                l.unlock();
                if (nw) egl.useWindow(nw); else egl.dropWindow();
                l.lock();
                g.windowReleased = true;
                g.cv.notify_all();
                if (egl.win != EGL_NO_SURFACE) egl.size(&w, &h);
                next = nowNs();
            }
            if (g.quit) break;
            if (!g.jobs.empty()) { job = g.jobs.front(); g.jobs.pop_front(); }
            paused = g.paused;
        }
        if (job) {
            job->result = job->run();
            std::lock_guard<std::mutex> l(g.lock);
            job->done = true;
            g.cv.notify_all();
            continue;
        }
        if (g_audioRestart.exchange(false)) { closeAudio(); openAudio((int)(r->sampleRate() + 0.5)); }
        if (paused || egl.win == EGL_NO_SURFACE) {
            if (egl.win != EGL_NO_SURFACE && paused) { r->redraw(0, w, h); eglSwapBuffers(egl.dpy, egl.win); }
            std::unique_lock<std::mutex> l(g.lock);
            g.cv.wait_for(l, std::chrono::milliseconds(50));
            next = nowNs();
            r->audio.clear();
            continue;
        }

        egl.size(&w, &h);
        r->frame(0, w, h);
        eglSwapBuffers(egl.dpy, egl.win);
        g.frames = r->framesRun();
        g.pictures = r->framesDrawn();
        if (r->wantsShutdown()) {
            // The core gives up on a game it can't start by asking to shut down. Running it
            // any further would only crash, so stop here and say why.
            std::string last;
            { std::lock_guard<std::mutex> l(g_logLock); last = g_lastError; }
            if (r->framesRun() < 600) {
                fail("The game couldn't start." + (last.empty() ? std::string() : " The PSP said: " + last));
            } else {
                std::lock_guard<std::mutex> l(g.lock);
                g.phase = 3;
                g.failure = "The game finished.";
            }
            break;
        }

        // Keep time by the PSP's own clock. One run() covers as much PSP time as the core
        // says through its sound: a 60 fps game makes 1/60 s of sound per run, a 30 fps game
        // (GTA, most 3D games) makes 1/30 s, because the core runs until the next new
        // picture. Pacing by the screen instead ran those games at double speed.
        uint64_t made = r->soundMade();
        uint64_t got = made - soundBefore;
        soundBefore = made;
        int64_t step = got > 0 ? (int64_t)((double)got * 1e9 / rate) : period;
        if (step > period * 6) step = period * 6;    // a load screen that made a lot at once
        int speed = g_speed.load();
        if (speed > 1) {
            // Fast forward: the same PSP time in a fraction of the wait, sound off.
            step /= speed;
            r->audio.clear();
        } else {
            // A small lean on the sound queue so it neither runs dry nor piles up.
            size_t q = r->audio.queued();
            if (q > audioTarget * 2) step += step / 50;
            else if (q < audioTarget / 2) step -= step / 50;
        }
        next += step;
        int64_t now = nowNs();
        if (next > now) sleepUntil(next);
        else if (now - next > period * 4) next = now;   // too far behind: don't rush to catch up

        ++fpsFrames;
        if (now - fpsStart >= 1000000000LL) {
            g.fpsX10 = (int)(fpsFrames * 10000000000LL / (now - fpsStart));
            fpsStart = now; fpsFrames = 0;
        }
    }
    closeAudio();
    egl.dropWindow();
    {
        std::lock_guard<std::mutex> l(g.lock);
        g.inLoop = false;
        g.windowReleased = true;
        g.cv.notify_all();
    }
    // PPSSPP's core keeps threads of its own; the game ends with the whole PSP process.
}

struct StartArg { play::Config cfg; std::string game; };

std::string jstr(JNIEnv* e, jstring s) {
    if (!s) return "";
    const char* c = e->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) e->ReleaseStringUTFChars(s, c);
    return r;
}

/** Runs `fn` on the PSP thread and waits for its answer. */
std::string onPspThread(std::function<std::string()> fn, int timeoutMs) {
    Job* j = new Job();
    j->run = std::move(fn);
    std::unique_lock<std::mutex> l(g.lock);
    g.jobs.push_back(j);
    g.cv.notify_all();
    if (!g.cv.wait_for(l, std::chrono::milliseconds(timeoutMs), [&] { return j->done; }))
        return "error|the PSP is busy, try again";   // the job stays queued and frees itself? keep it simple: leak
    std::string r = j->result;
    delete j;
    return r;
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setLogFile(JNIEnv* e, jobject, jstring path) {
    std::lock_guard<std::mutex> l(g_logLock);
    if (g_logFile) fclose(g_logFile);
    g_logFile = fopen(jstr(e, path).c_str(), "w");
}

JNIEXPORT jboolean JNICALL
Java_com_sheikh_orbit_Player_start(JNIEnv* e, jobject, jstring core, jstring sys, jstring save, jstring game,
                                   jint gameFd, jstring options, jstring nick) {
    if (g_started) return JNI_FALSE;
    // A game picked from a folder arrives already open: the core reads it through our file layer.
    if (gameFd >= 0) play::vfs::addOpenFile(jstr(e, game), gameFd);
    play::Config cfg;
    cfg.corePath = jstr(e, core);
    cfg.systemDir = jstr(e, sys);
    cfg.saveDir = jstr(e, save);
    cfg.nickname = jstr(e, nick);
    // "key=value" lines.
    std::string opts = jstr(e, options);
    size_t p = 0;
    while (p < opts.size()) {
        size_t nl = opts.find('\n', p); if (nl == std::string::npos) nl = opts.size();
        std::string line = opts.substr(p, nl - p);
        size_t eq = line.find('=');
        if (eq != std::string::npos) cfg.options[line.substr(0, eq)] = line.substr(eq + 1);
        p = nl + 1;
    }
    auto* arg = new StartArg{cfg, jstr(e, game)};
    // A big stack: the core's start-up work runs on this thread.
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, 16 << 20);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    pthread_t t;
    int rc = pthread_create(&t, &attr, [](void* a) -> void* {
        auto* sa = (StartArg*)a;
        pthread_setname_np(pthread_self(), "psp-play");
        pspThread(sa->cfg, sa->game);
        delete sa;
        return nullptr;
    }, arg);
    pthread_attr_destroy(&attr);
    if (rc != 0) { delete arg; return JNI_FALSE; }
    g_started = true;
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setSurface(JNIEnv* e, jobject, jobject surface) {
    ANativeWindow* w = surface ? ANativeWindow_fromSurface(e, surface) : nullptr;
    std::unique_lock<std::mutex> l(g.lock);
    if (g.pendingWindow) ANativeWindow_release(g.pendingWindow);
    g.pendingWindow = w;
    g.windowChange = true;
    g.windowReleased = false;
    g.cv.notify_all();
    if (!surface) {
        // Android needs the old window let go before this returns. If the PSP thread
        // hasn't started its loop yet it holds no window, so don't wait for it.
        g.cv.wait_for(l, std::chrono::seconds(3), [] { return g.windowReleased || !g.inLoop.load(); });
    }
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setPaused(JNIEnv*, jobject, jboolean p) {
    std::lock_guard<std::mutex> l(g.lock);
    g.paused = p;
    g.cv.notify_all();
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setInput(JNIEnv*, jobject, jint bits, jint x, jint y) {
    if (g_runner) { g_runner->setButtons((uint32_t)bits); g_runner->setStick(x, y); }
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setSpeed(JNIEnv*, jobject, jint s) {
    int v = s < 1 ? 1 : (s > 4 ? 4 : (int)s);
    g_speed.store(v);
    if (g_runner) { g_runner->setMuted(v > 1); if (v > 1) g_runner->audio.clear(); }
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setSharpen(JNIEnv*, jobject, jboolean s) {
    if (g_runner) g_runner->setSharpen(s);
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setStretch(JNIEnv*, jobject, jboolean s) {
    if (g_runner) g_runner->setStretch(s);
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_setOption(JNIEnv* e, jobject, jstring k, jstring v) {
    if (g_runner) g_runner->setOption(jstr(e, k), jstr(e, v));
}

/** "ok|" or "error|why". */
JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_Player_saveState(JNIEnv* e, jobject, jstring path) {
    std::string p = jstr(e, path);
    if (g.phase != 1) return e->NewStringUTF("error|the game isn't running");
    std::string r = onPspThread([p] {
        std::string err;
        return g_runner->saveState(p, &err) ? std::string("ok|") : "error|" + err;
    }, 15000);
    return e->NewStringUTF(r.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_Player_loadState(JNIEnv* e, jobject, jstring path) {
    std::string p = jstr(e, path);
    if (g.phase != 1) return e->NewStringUTF("error|the game isn't running");
    std::string r = onPspThread([p] {
        std::string err;
        return g_runner->loadState(p, &err) ? std::string("ok|") : "error|" + err;
    }, 15000);
    return e->NewStringUTF(r.c_str());
}

/** "phase|frames|pictures|fps*10|why|note" */
JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_Player_status(JNIEnv* e, jobject) {
    std::string why, note;
    { std::lock_guard<std::mutex> l(g.lock); why = g.failure; note = g.toast; g.toast.clear(); }
    for (auto* s : { &why, &note }) for (auto& c : *s) if (c == '|' || c == '\n') c = ' ';
    char buf[96];
    snprintf(buf, sizeof buf, "%d|%llu|%llu|%d|", g.phase.load(), (unsigned long long)g.frames.load(),
             (unsigned long long)g.pictures.load(), g.fpsX10.load());
    std::string s = buf + why + "|" + note;
    return e->NewStringUTF(s.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_Player_log(JNIEnv* e, jobject) {
    std::string s;
    { std::lock_guard<std::mutex> l(g_logLock); for (auto& x : g_lines) { s += x; s += '\n'; } }
    // Keep it valid "modified UTF-8": drop anything that isn't plain text.
    for (auto& c : s) if ((unsigned char)c >= 0x80) c = '?';
    return e->NewStringUTF(s.c_str());
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_Player_addLog(JNIEnv* e, jobject, jstring line) { addLog(jstr(e, line)); }

}  // extern "C"
