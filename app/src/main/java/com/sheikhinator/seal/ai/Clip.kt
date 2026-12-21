package com.sheikhinator.seal.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The on-device CLIP model: turns pictures and phrases into comparable vectors. */
class Clip(dir: File) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
    private val vision = env.createSession(File(dir, "vision.onnx").path, opts)
    private val text = env.createSession(File(dir, "text.onnx").path, opts)
    private val tok = ClipTokenizer(File(dir, "vocab.json"), File(dir, "merges.txt"))
    private val visionIn = vision.inputNames.first()
    private val visionOut = vision.outputNames.firstOrNull { it.contains("embeds") } ?: vision.outputNames.first()
    private val textOut = text.outputNames.firstOrNull { it.contains("embeds") } ?: text.outputNames.first()

    @Synchronized
    fun image(src: Bitmap): FloatArray {
        val s = 224
        val bmp0 = if (src.config == Bitmap.Config.HARDWARE || src.config == null) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val scale = s.toFloat() / minOf(bmp0.width, bmp0.height)
        val w = max(s, (bmp0.width * scale).roundToInt())
        val h = max(s, (bmp0.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(bmp0, w, h, true)
        val crop = Bitmap.createBitmap(scaled, (w - s) / 2, (h - s) / 2, s, s)
        val px = IntArray(s * s)
        crop.getPixels(px, 0, s, 0, 0, s, s)
        val mean = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
        val std = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
        val fb = FloatBuffer.allocate(3 * s * s)
        for (c in 0 until 3) {
            val shift = 16 - c * 8
            for (i in 0 until s * s) fb.put((((px[i] shr shift) and 0xff) / 255f - mean[c]) / std[c])
        }
        fb.rewind()
        return OnnxTensor.createTensor(env, fb, longArrayOf(1, 3, s.toLong(), s.toLong())).use { t ->
            vision.run(mapOf(visionIn to t)).use { r -> read(r, visionOut) }
        }
    }

    @Synchronized
    fun text(phrase: String): FloatArray {
        val ids = tok.encode(phrase)
        val shape = longArrayOf(1, ids.size.toLong())
        val tensors = text.inputNames.associateWith { name ->
            val data = if (name.contains("mask")) LongArray(ids.size) { 1L } else ids
            OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)
        }
        try {
            return text.run(tensors).use { r -> read(r, textOut) }
        } finally {
            tensors.values.forEach { it.close() }
        }
    }

    private fun read(r: OrtSession.Result, name: String): FloatArray {
        val v = r.get(name).orElse(null) ?: r.get(0)
        val fb = (v as OnnxTensor).floatBuffer
        val a = FloatArray(fb.remaining())
        fb.get(a)
        return norm(a)
    }

    override fun close() {
        runCatching { vision.close() }
        runCatching { text.close() }
    }

    companion object {
        fun norm(a: FloatArray): FloatArray {
            var s = 0f
            for (x in a) s += x * x
            val n = sqrt(s).coerceAtLeast(1e-6f)
            for (i in a.indices) a[i] /= n
            return a
        }

        fun dot(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in 0 until minOf(a.size, b.size)) s += a[i] * b[i]
            return s
        }
    }
}
