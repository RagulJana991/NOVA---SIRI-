package com.nova.assistant.speech.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Pure Kotlin digital audio level analyzer for PCM 16-bit samples.
 * Zero allocations inside [analyze].
 *
 * IMPORTANT: dBFS represents digital level relative to full scale (0.0 dBFS max).
 * It is NOT calibrated environmental sound pressure level (dB SPL).
 */
object AudioLevelCalculator {
    private const val PCM16_FULL_SCALE = 32_768.0
    private const val CLIPPING_THRESHOLD_ABS = 32_767
    private const val MIN_RMS_FOR_LOG = 1e-10

    fun analyze(samples: ShortArray, sampleCount: Int = samples.size): AudioFrameMetrics {
        val count = sampleCount.coerceIn(0, samples.size)
        if (count == 0) return AudioFrameMetrics.ZERO

        var sumSquares = 0.0
        var maxAbs = 0
        var clipping = false

        for (i in 0 until count) {
            val raw = samples[i].toInt()
            val absValue = if (raw == Short.MIN_VALUE.toInt()) 32_768 else abs(raw)
            if (absValue > maxAbs) maxAbs = absValue
            if (absValue >= CLIPPING_THRESHOLD_ABS) clipping = true
            val normalized = raw.toDouble() / PCM16_FULL_SCALE
            sumSquares += normalized * normalized
        }

        val rms = sqrt(sumSquares / count.toDouble()).coerceIn(0.0, 1.0)
        val peak = (maxAbs.toDouble() / PCM16_FULL_SCALE).coerceIn(0.0, 1.0)
        val dbfs = rmsToDbFs(rms)
        // Map [-60 dBFS, 0 dBFS] linearly to [0f, 1f] for human-readable UI meter display.
        val normalizedAmplitude = ((dbfs + 60.0) / 60.0).toFloat().coerceIn(0f, 1f)

        return AudioFrameMetrics(
            rms = rms,
            peak = peak,
            normalizedAmplitude = normalizedAmplitude,
            dbfs = dbfs,
            isClipping = clipping
        )
    }

    fun rmsToDbFs(rms: Double): Double {
        if (rms.isNaN() || rms <= MIN_RMS_FOR_LOG) {
            return AudioFrameMetrics.SILENCE_FLOOR_DBFS
        }
        return (20.0 * log10(rms.coerceAtMost(1.0)))
            .coerceIn(AudioFrameMetrics.SILENCE_FLOOR_DBFS, 0.0)
    }
}
