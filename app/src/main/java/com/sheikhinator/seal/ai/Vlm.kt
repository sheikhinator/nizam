package com.sheikhinator.seal.ai

/** The on-device describer engine (llama.cpp), compiled into the app. */
object Vlm {
    private val loaded: Boolean by lazy { runCatching { System.loadLibrary("sealvlm") }.isSuccess }

    val available: Boolean get() = loaded

    fun load(model: String, mmproj: String, threads: Int, nctx: Int): Long =
        if (loaded) nativeLoad(model, mmproj, threads, nctx) else 0L

    fun run(h: Long, system: String, prompt: String, rgb: ByteArray?, w: Int, hgt: Int, maxTokens: Int, temp: Float, seed: Int): String =
        nativeRun(h, system, prompt, rgb, w, hgt, maxTokens, temp, seed)?.toString(Charsets.UTF_8) ?: ""

    fun abort(on: Boolean) { if (loaded) nativeAbort(on) }

    /** 0 to 100 for the run in progress. */
    fun progress(): Int = if (loaded) nativeProgress() else 0

    fun free(h: Long) { if (loaded && h != 0L) nativeFree(h) }

    @JvmStatic private external fun nativeLoad(model: String, mmproj: String, threads: Int, nctx: Int): Long
    @JvmStatic private external fun nativeRun(
        h: Long, system: String, prompt: String, rgb: ByteArray?, w: Int, hgt: Int, maxTokens: Int, temp: Float, seed: Int,
    ): ByteArray?
    @JvmStatic private external fun nativeAbort(on: Boolean)
    @JvmStatic private external fun nativeProgress(): Int
    @JvmStatic private external fun nativeFree(h: Long)
}
