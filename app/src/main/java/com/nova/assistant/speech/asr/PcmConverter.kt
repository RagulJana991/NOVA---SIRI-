package com.nova.assistant.speech.asr

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure Kotlin PCM16 → Float32 converter for Whisper inference.
 * Formula: floatSample = pcmSample / 32768.0f
 *
 * Preserves exact valid sample count and never reads uninitialized buffer regions.
 */
object PcmConverter {

    const val PCM16_DIVISOR = 32768.0f
    const val DEFAULT_SILENCE_RMS_THRESHOLD = 0.004f
    const val MIN_UTTERANCE_SAMPLES = 4_800 // 300 ms @ 16 kHz

    data class ConversionSummary(
        val samplesConverted: Int,
        val rms: Float,
        val peakAbs: Float,
        val isLikelySilence: Boolean
    )

    /**
     * Converts [count] signed PCM16 samples from [pcm16] into [dest].
     * Clamps only to [-1.0f, 1.0f] (Short.MIN_VALUE = -32768 maps cleanly to -1.0f).
     */
    fun convertInto(
        pcm16: ShortArray,
        count: Int,
        dest: FloatArray,
        silenceRmsThreshold: Float = DEFAULT_SILENCE_RMS_THRESHOLD
    ): ConversionSummary {
        val validCount = count.coerceIn(0, minOf(pcm16.size, dest.size))
        if (validCount == 0) {
            return ConversionSummary(
                samplesConverted = 0,
                rms = 0f,
                peakAbs = 0f,
                isLikelySilence = true
            )
        }

        var sumSquares = 0.0
        var peakAbs = 0f
        for (i in 0 until validCount) {
            val f = (pcm16[i].toFloat() / PCM16_DIVISOR).coerceIn(-1.0f, 1.0f)
            dest[i] = f
            sumSquares += (f * f).toDouble()
            val a = abs(f)
            if (a > peakAbs) peakAbs = a
        }

        val rms = sqrt(sumSquares / validCount.toDouble()).toFloat()
        return ConversionSummary(
            samplesConverted = validCount,
            rms = rms,
            peakAbs = peakAbs,
            isLikelySilence = rms < silenceRmsThreshold
        )
    }

    /**
     * Allocates a tight FloatArray matching exact valid sample count [count].
     */
    fun toFloatArray(pcm16: ShortArray, count: Int = pcm16.size): FloatArray {
        val validCount = count.coerceIn(0, pcm16.size)
        val out = FloatArray(validCount)
        convertInto(pcm16, validCount, out)
        return out
    }
}
