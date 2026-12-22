package com.sheikh.orbit

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** The menu's own small sounds, made in code: a soft tick to move, a chime to open, a low note to go back. */
class Sounds {
    private val rate = 44100
    private val move = make(floatArrayOf(1760f), 0.035f, 0.22f)
    private val open = make(floatArrayOf(880f, 1320f), 0.16f, 0.25f)
    private val back = make(floatArrayOf(660f, 440f), 0.12f, 0.22f)
    private val side = make(floatArrayOf(1175f), 0.05f, 0.22f)
    var enabled = true

    private fun make(freqs: FloatArray, len: Float, vol: Float): AudioTrack? = try {
        val n = (rate * len).toInt()
        val pcm = ShortArray(n)
        val part = n / freqs.size
        for (i in 0 until n) {
            val f = freqs[(i / part).coerceAtMost(freqs.size - 1)]
            val t = i.toFloat() / rate
            val env = exp(-6.0 * i / n) * minOf(1.0, i / 60.0)
            pcm[i] = (sin(2 * PI * f * t) * env * vol * 32767).toInt().toShort()
        }
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
            .also { it.write(pcm, 0, n) }
    } catch (e: Exception) { null }

    private fun play(t: AudioTrack?) {
        if (!enabled || t == null) return
        try { t.stop(); t.reloadStaticData(); t.play() } catch (_: Exception) {}
    }

    fun move() = play(move)
    fun side() = play(side)
    fun open() = play(open)
    fun back() = play(back)
    fun release() { listOf(move, open, back, side).forEach { it?.release() } }
}
