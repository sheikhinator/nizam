#include <jni.h>
#include "vlm_core.h"

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_sheikhinator_seal_ai_Vlm_nativeLoad(JNIEnv * env, jclass, jstring model, jstring mmproj, jint threads, jint nctx) {
    const char * m = env->GetStringUTFChars(model, nullptr);
    const char * p = env->GetStringUTFChars(mmproj, nullptr);
    Vlm * v = vlm_load(m, p, threads, nctx);
    env->ReleaseStringUTFChars(model, m);
    env->ReleaseStringUTFChars(mmproj, p);
    return (jlong) v;
}

JNIEXPORT jbyteArray JNICALL
Java_com_sheikhinator_seal_ai_Vlm_nativeRun(JNIEnv * env, jclass, jlong h, jstring system, jstring prompt,
                                            jbyteArray rgb, jint w, jint hh, jint maxTokens, jfloat temp, jint seed) {
    const char * s = env->GetStringUTFChars(system, nullptr);
    const char * p = env->GetStringUTFChars(prompt, nullptr);
    std::string ss(s), pp(p);
    env->ReleaseStringUTFChars(system, s);
    env->ReleaseStringUTFChars(prompt, p);
    VlmImage img;
    VlmImage * ip = nullptr;
    if (rgb != nullptr && w > 0 && hh > 0) {
        jsize n = env->GetArrayLength(rgb);
        if (n == w * hh * 3) {
            img.w = w; img.h = hh; img.rgb.resize(n);
            env->GetByteArrayRegion(rgb, 0, n, (jbyte *) img.rgb.data());
            ip = &img;
        }
    }
    std::string out = vlm_run((Vlm *) h, ss, pp, ip, maxTokens, temp, (uint32_t) seed);
    // Raw UTF-8 bytes; Kotlin decodes them (NewStringUTF can't take every character).
    jbyteArray res = env->NewByteArray((jsize) out.size());
    env->SetByteArrayRegion(res, 0, (jsize) out.size(), (const jbyte *) out.data());
    return res;
}

JNIEXPORT void JNICALL
Java_com_sheikhinator_seal_ai_Vlm_nativeAbort(JNIEnv *, jclass, jboolean on) { vlm_abort(on); }

extern "C" JNIEXPORT jint JNICALL
Java_com_sheikhinator_seal_ai_Vlm_nativeProgress(JNIEnv *, jclass) { return vlm_progress(); }

JNIEXPORT void JNICALL
Java_com_sheikhinator_seal_ai_Vlm_nativeFree(JNIEnv *, jclass, jlong h) { vlm_free((Vlm *) h); }

}
