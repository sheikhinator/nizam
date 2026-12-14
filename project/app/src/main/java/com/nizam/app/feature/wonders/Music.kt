package com.nizam.app.feature.wonders

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * "Your day as a song": a small synthesiser that turns a mood, a pace and a handful of moments into a
 * short piece of music, written as a WAV file. No samples, no internet: every note is made here.
 */
object Music {
    data class Plan(val mood: Double, val energy: Double, val seed: Long, val moments: Int, val title: String)

    private const val RATE = 22050

    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val PENTA = intArrayOf(0, 2, 4, 7, 9)

    private fun freq(midi: Int) = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)

    /** About 40 to 70 seconds: a chord bed, a melody that follows the day's shape, and a soft pulse. */
    fun compose(plan: Plan, out: File): File {
        val r = Random(plan.seed)
        val scale = when { plan.mood > 0.3 -> MAJOR; plan.mood < -0.05 -> MINOR; else -> PENTA }
        val root = 50 + r.nextInt(0, 7)
        val bpm = (68 + plan.energy * 60).toInt().coerceIn(60, 132)
        val beat = 60.0 / bpm
        val bars = (12 + plan.moments * 2).coerceIn(12, 28)
        val seconds = bars * 4 * beat
        val n = (seconds * RATE).toInt() + RATE
        val buf = FloatArray(n)
        val prog = listOf(0, 5, 3, 4, 0, 3, 4, 0).map { it % scale.size }

        fun note(start: Double, dur: Double, midi: Int, vol: Double, bright: Double) {
            val s0 = (start * RATE).toInt(); val len = (dur * RATE).toInt()
            val f = freq(midi)
            for (i in 0 until len) {
                val idx = s0 + i; if (idx >= n) break
                val t = i.toDouble() / RATE
                val env = (1 - exp(-t * 60)) * exp(-t * (1.2 / dur.coerceAtLeast(0.2)))
                val w = sin(2 * PI * f * t) + bright * 0.35 * sin(4 * PI * f * t) + bright * 0.12 * sin(6 * PI * f * t)
                buf[idx] += (w * env * vol).toFloat()
            }
        }

        var melodyDeg = 2
        for (bar in 0 until bars) {
            val t0 = bar * 4 * beat
            val chordDeg = prog[bar % prog.size]
            // chord bed
            for (k in 0..2) {
                val d = chordDeg + k * 2
                val midi = root + scale[d % scale.size] + 12 * (d / scale.size)
                note(t0, 4 * beat, midi, 0.07, 0.2)
            }
            // bass
            note(t0, 2 * beat, root - 12 + scale[chordDeg], 0.12, 0.1)
            note(t0 + 2 * beat, 2 * beat, root - 12 + scale[chordDeg], 0.09, 0.1)
            // melody: a walk that leans up on good days and down on heavy ones
            val steps = if (plan.energy > 0.55) 8 else 4
            for (s in 0 until steps) {
                if (r.nextDouble() < 0.18) continue
                val lean = if (plan.mood > 0.15) 1 else if (plan.mood < -0.05) -1 else 0
                melodyDeg = (melodyDeg + r.nextInt(-2, 3) + if (r.nextDouble() < 0.3) lean else 0).coerceIn(0, scale.size * 2)
                val midi = root + 12 + scale[melodyDeg % scale.size] + 12 * (melodyDeg / scale.size)
                note(t0 + s * (4 * beat / steps), 4 * beat / steps * 1.6, midi, 0.13, 0.5 + plan.energy * 0.4)
            }
            // a soft pulse on lively days
            if (plan.energy > 0.45) for (b in 0 until 4) {
                val s0 = ((t0 + b * beat) * RATE).toInt()
                for (i in 0 until 1500) { val idx = s0 + i; if (idx < n) buf[idx] += ((r.nextDouble() * 2 - 1) * exp(-i / 180.0) * 0.05).toFloat() }
            }
        }
        // fade out and normalise
        val peak = buf.maxOf { kotlin.math.abs(it) }.coerceAtLeast(0.01f)
        val fade = RATE * 3
        for (i in buf.indices) {
            var v = buf[i] / peak * 0.85f
            if (i > n - fade) v *= (n - i).toFloat() / fade
            buf[i] = v
        }
        writeWav(buf, out)
        return out
    }

    private fun writeWav(samples: FloatArray, out: File) {
        out.parentFile?.mkdirs()
        RandomAccessFile(out, "rw").use { f ->
            f.setLength(0)
            val data = samples.size * 2
            fun i32(v: Int) { f.write(v and 0xff); f.write((v shr 8) and 0xff); f.write((v shr 16) and 0xff); f.write((v shr 24) and 0xff) }
            fun i16(v: Int) { f.write(v and 0xff); f.write((v shr 8) and 0xff) }
            f.writeBytes("RIFF"); i32(36 + data); f.writeBytes("WAVE")
            f.writeBytes("fmt "); i32(16); i16(1); i16(1); i32(RATE); i32(RATE * 2); i16(2); i16(16)
            f.writeBytes("data"); i32(data)
            val bytes = ByteArray(data)
            samples.forEachIndexed { i, s -> val v = (s * 32767).toInt().coerceIn(-32768, 32767); bytes[i * 2] = (v and 0xff).toByte(); bytes[i * 2 + 1] = ((v shr 8) and 0xff).toByte() }
            f.write(bytes)
        }
    }
}
