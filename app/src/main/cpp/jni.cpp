// Bridge between the Android app and the Orbit PSP core.
#include <jni.h>
#include <android/log.h>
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

std::string str(JNIEnv* e, jstring s) {
    const char* c = e->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) e->ReleaseStringUTFChars(s, c);
    return r;
}
}

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_OrbitNative_unpack(JNIEnv* e, jobject, jstring pbp, jstring out) {
    FirmwareResult r = unpackFirmware(str(e, pbp), str(e, out));
    std::string s = r.ok ? ("ok|" + r.version + "|" + std::to_string(r.files)) : ("error|" + r.error);
    return e->NewStringUTF(s.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_sheikh_orbit_OrbitNative_boot(JNIEnv* e, jobject, jstring flash0, jint model) {
    std::lock_guard<std::mutex> l(g_lock);
    g_sys = std::make_unique<System>();
    bool ok = g_sys->boot(str(e, flash0), model);
    __android_log_print(ANDROID_LOG_INFO, "Orbit", "boot -> %d", ok ? 1 : 0);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// Runs one frame and copies the screen as Android ARGB. Returns 0 running, 1 stopped, 2 not booted.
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
    return g_sys->cpu.stopped ? 1 : 0;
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
