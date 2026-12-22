// Bridge between the Android app and the Orbit PSP core.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <csignal>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <unistd.h>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include "boot/system.h"
#include "fw/firmware.h"

using namespace orbit;

namespace {
std::mutex g_lock;
std::unique_ptr<System> g_sys;
std::vector<u32> g_screen(480 * 272);

FILE* g_logFile = nullptr;

// ---- crash capture: a crash in the PSP only ends this process, and leaves a note behind ----
int g_crashFd = -1;
const char* volatile g_phase = "starting";
std::atomic<System*> g_live{nullptr};
struct sigaction g_old[32];

void put(const char* s) { if (g_crashFd >= 0) { ssize_t r = write(g_crashFd, s, strlen(s)); (void)r; } }
void putHex(u64 v) {
    char b[19] = "0x"; for (int i = 0; i < 16; ++i) b[2 + i] = "0123456789ABCDEF"[(v >> (60 - 4 * i)) & 15]; b[18] = 0; put(b);
}

void onSignal(int sig, siginfo_t* si, void*) {
    const char* name = sig == SIGSEGV ? "SIGSEGV (bad memory access)" : sig == SIGBUS ? "SIGBUS" : sig == SIGILL ? "SIGILL" :
                       sig == SIGFPE ? "SIGFPE" : sig == SIGABRT ? "SIGABRT" : "signal";
    put("Native crash: "); put(name); put(" at address "); putHex((u64)(uintptr_t)(si ? si->si_addr : nullptr));
    put(" while "); put(g_phase); put(".\n");
    if (System* s = g_live.load()) { put("PSP processor at "); putHex(s->cpu.pc); put(", instructions run "); putHex(s->cpu.cycles); put(".\n"); }
    if (g_crashFd >= 0) fsync(g_crashFd);
    sigaction(sig, &g_old[sig], nullptr);
    raise(sig);
}

std::string str(JNIEnv* e, jstring s) {
    const char* c = e->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) e->ReleaseStringUTFChars(s, c);
    return r;
}
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_OrbitNative_installCrashHandler(JNIEnv* e, jobject, jstring path) {
    std::string p = str(e, path);
    g_crashFd = open(p.c_str(), O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
    struct sigaction sa{};
    sa.sa_sigaction = onSignal;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);
    for (int sig : {SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT}) sigaction(sig, &sa, &g_old[sig]);
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_OrbitNative_setLogFile(JNIEnv* e, jobject, jstring path) {
    std::lock_guard<std::mutex> l(g_lock);
    if (g_logFile) fclose(g_logFile);
    g_logFile = fopen(str(e, path).c_str(), "w");
    if (g_sys) g_sys->log.out = g_logFile;
}

// For the automatic tests only: crash on purpose to prove the app survives it.
JNIEXPORT void JNICALL
Java_com_sheikh_orbit_OrbitNative_testCrash(JNIEnv*, jobject) {
    g_phase = "running a crash test";
    volatile int* p = nullptr; *p = 1;
}

JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_OrbitNative_unpack(JNIEnv* e, jobject, jstring pbp, jstring out) {
    g_phase = "unpacking the update file";
    FirmwareResult r = unpackFirmware(str(e, pbp), str(e, out));
    g_phase = "idle";
    std::string s = r.ok ? ("ok|" + r.version + "|" + std::to_string(r.files)) : ("error|" + r.error);
    return e->NewStringUTF(s.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_sheikh_orbit_OrbitNative_boot(JNIEnv* e, jobject, jstring flash0, jint model) {
    std::lock_guard<std::mutex> l(g_lock);
    g_live.store(nullptr);
    g_sys = std::make_unique<System>();
    g_sys->log.out = g_logFile;
    g_live.store(g_sys.get());
    g_phase = "starting Sony's kernel";
    bool ok = g_sys->boot(str(e, flash0), model);
    if (!ok) g_sys->log.add("boot  the PSP could not start (see the lines above)");
    g_phase = "running the PSP";
    __android_log_print(ANDROID_LOG_INFO, "Orbit", "boot -> %d", ok ? 1 : 0);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// Runs one frame and copies the screen as Android ARGB. Returns 0 running, 1 stopped, 2 not booted,
// 3 running but nothing has been drawn yet.
JNIEXPORT jint JNICALL
Java_com_sheikh_orbit_OrbitNative_frame(JNIEnv* e, jobject, jintArray pixels) {
    std::lock_guard<std::mutex> l(g_lock);
    if (!g_sys || !g_sys->booted) return 2;
    g_sys->runFrame();
    g_sys->readScreen(g_screen.data());
    for (u32& p : g_screen) {   // PSP ABGR (R in the low byte) -> Android ARGB, opaque.
        u32 r = p & 0xFF, gch = (p >> 8) & 0xFF, b = (p >> 16) & 0xFF;
        p = 0xFF000000u | (r << 16) | (gch << 8) | b;
    }
    e->SetIntArrayRegion(pixels, 0, 480 * 272, reinterpret_cast<const jint*>(g_screen.data()));
    return g_sys->cpu.stopped ? 1 : (g_sys->everDrew ? 0 : 3);
}

JNIEXPORT void JNICALL
Java_com_sheikh_orbit_OrbitNative_setInput(JNIEnv*, jobject, jint buttons, jint ax, jint ay) {
    std::lock_guard<std::mutex> l(g_lock);
    if (g_sys) { g_sys->buttons = (u32)buttons; g_sys->analogX = (u8)ax; g_sys->analogY = (u8)ay; }
}

JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_OrbitNative_log(JNIEnv* e, jobject) {
    std::lock_guard<std::mutex> l(g_lock);
    std::string s;
    if (g_sys) {
        size_t n = g_sys->log.lines.size(), from = n > 600 ? n - 600 : 0;
        for (size_t i = from; i < n; ++i) { s += g_sys->log.lines[i]; s += '\n'; }
        if (g_sys->cpu.stopped) s += "cpu stopped: " + g_sys->cpu.stopReason + "\n";
        s += "pc " + hex(g_sys->cpu.pc) + "  frames " + std::to_string(g_sys->frames) + "\n";
    } else s = "The PSP has not started yet.\n";
    return e->NewStringUTF(s.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_OrbitNative_stopReason(JNIEnv* e, jobject) {
    std::lock_guard<std::mutex> l(g_lock);
    std::string s = (g_sys && g_sys->cpu.stopped) ? g_sys->cpu.stopReason : "";
    return e->NewStringUTF(s.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_sheikh_orbit_OrbitNative_inGame(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> l(g_lock);
    return (g_sys && g_sys->inGame) ? JNI_TRUE : JNI_FALSE;
}

}
