// Orbit Remaster: AI texture upscaling on the phone.
// Runs a small Real-ESRGAN network (realesr-animevideov3, BSD-3-Clause, by Xintao Wang
// and others) through ncnn (BSD-3-Clause, Tencent). The game's own textures are saved
// by the core while playing; this makes each one 2x or 4x bigger and sharper.
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include "net.h"
#include "gpu.h"

namespace {
std::mutex g_lock;
std::unique_ptr<ncnn::Net> g_net2, g_net4;
bool g_gpu = false;
std::string g_status = "not started";

bool loadNet(std::unique_ptr<ncnn::Net>& net, const std::string& dir, int scale, bool gpu) {
    net.reset(new ncnn::Net());
    net->opt.use_vulkan_compute = gpu;
    net->opt.num_threads = 2;
    net->opt.use_fp16_packed = true;
    net->opt.use_fp16_storage = true;
    net->opt.use_fp16_arithmetic = false;
    std::string base = dir + "/realesr-animevideov3-x" + std::to_string(scale);
    if (net->load_param((base + ".param").c_str()) != 0) return false;
    if (net->load_model((base + ".bin").c_str()) != 0) return false;
    return true;
}

// Bilinear resize of one channel, for the alpha the network doesn't see.
void resizeAlpha(const uint8_t* in, int w, int h, int stride, uint8_t* out, int ow, int oh) {
    for (int y = 0; y < oh; ++y) {
        float fy = std::max(0.0f, (y + 0.5f) * h / oh - 0.5f);
        int y0 = std::min((int)fy, h - 1), y1 = std::min(y0 + 1, h - 1);
        float ty = fy - y0;
        for (int x = 0; x < ow; ++x) {
            float fx = std::max(0.0f, (x + 0.5f) * w / ow - 0.5f);
            int x0 = std::min((int)fx, w - 1), x1 = std::min(x0 + 1, w - 1);
            float tx = fx - x0;
            float a = in[(y0 * w + x0) * stride] * (1 - tx) + in[(y0 * w + x1) * stride] * tx;
            float b = in[(y1 * w + x0) * stride] * (1 - tx) + in[(y1 * w + x1) * stride] * tx;
            out[(y * ow + x) * 4] = (uint8_t)std::lround(a * (1 - ty) + b * ty);
        }
    }
}
}  // namespace

extern "C" {

/** Loads the networks from `dir`. Returns "gpu", "cpu" or "error|why". */
JNIEXPORT jstring JNICALL
Java_com_sheikh_orbit_Remaster_init(JNIEnv* e, jclass, jstring jdir, jboolean allowGpu) {
    std::lock_guard<std::mutex> l(g_lock);
    if (g_net2 && g_net4) return e->NewStringUTF(g_gpu ? "gpu" : "cpu");
    const char* c = e->GetStringUTFChars(jdir, nullptr);
    std::string dir = c; e->ReleaseStringUTFChars(jdir, c);
    bool gpu = false;
#if NCNN_VULKAN
    if (allowGpu) {
        ncnn::create_gpu_instance();
        gpu = ncnn::get_gpu_count() > 0;
    }
#endif
    if (!loadNet(g_net2, dir, 2, gpu) || !loadNet(g_net4, dir, 4, gpu)) {
        if (gpu && loadNet(g_net2, dir, 2, false) && loadNet(g_net4, dir, 4, false)) {
            gpu = false;
        } else {
            g_net2.reset(); g_net4.reset();
            g_status = "error|the upscaling network couldn't be loaded from " + dir;
            return e->NewStringUTF(g_status.c_str());
        }
    }
    g_gpu = gpu;
    g_status = gpu ? "gpu" : "cpu";
    __android_log_print(ANDROID_LOG_INFO, "Orbit", "Remaster upscaler ready (%s)", g_status.c_str());
    return e->NewStringUTF(g_status.c_str());
}

/** RGBA in, RGBA out (w*scale by h*scale). scale is 2 or 4. Null if it fails. */
JNIEXPORT jbyteArray JNICALL
Java_com_sheikh_orbit_Remaster_upscale(JNIEnv* e, jclass, jbyteArray jrgba, jint w, jint h, jint scale) {
    std::lock_guard<std::mutex> l(g_lock);
    ncnn::Net* net = scale == 4 ? g_net4.get() : g_net2.get();
    if (!net || w <= 0 || h <= 0 || e->GetArrayLength(jrgba) < w * h * 4) return nullptr;
    std::vector<uint8_t> rgba((size_t)w * h * 4);
    e->GetByteArrayRegion(jrgba, 0, (jsize)rgba.size(), (jbyte*)rgba.data());

    // Pad the edges so the network has room to work right up to them.
    const int pad = 6;
    const int pw = w + pad * 2, ph = h + pad * 2;
    ncnn::Mat in(pw, ph, 3);
    for (int ch = 0; ch < 3; ++ch) {
        float* p = in.channel(ch);
        for (int y = 0; y < ph; ++y) {
            int sy = std::min(std::max(y - pad, 0), h - 1);
            for (int x = 0; x < pw; ++x) {
                int sx = std::min(std::max(x - pad, 0), w - 1);
                p[y * pw + x] = rgba[((size_t)sy * w + sx) * 4 + ch] * (1.0f / 255.0f);
            }
        }
    }
    ncnn::Mat out;
    {
        ncnn::Extractor ex = net->create_extractor();
        if (ex.input("data", in) != 0 || ex.extract("output", out) != 0) return nullptr;
    }
    const int ow = w * scale, oh = h * scale;
    if (out.c != 3 || out.w < (pw - pad) * scale || out.h < (ph - pad) * scale) return nullptr;

    std::vector<uint8_t> res((size_t)ow * oh * 4);
    const int off = pad * scale;
    for (int ch = 0; ch < 3; ++ch) {
        const float* p = out.channel(ch);
        for (int y = 0; y < oh; ++y)
            for (int x = 0; x < ow; ++x) {
                float v = p[(y + off) * out.w + (x + off)] * 255.0f;
                res[((size_t)y * ow + x) * 4 + ch] = (uint8_t)std::min(255.0f, std::max(0.0f, v + 0.5f));
            }
    }
    bool opaque = true;
    for (size_t i = 3; i < rgba.size(); i += 4) if (rgba[i] != 255) { opaque = false; break; }
    if (opaque) for (size_t i = 3; i < res.size(); i += 4) res[i] = 255;
    else resizeAlpha(rgba.data() + 3, w, h, 4, res.data() + 3, ow, oh);

    jbyteArray r = e->NewByteArray((jsize)res.size());
    e->SetByteArrayRegion(r, 0, (jsize)res.size(), (const jbyte*)res.data());
    return r;
}

}  // extern "C"
