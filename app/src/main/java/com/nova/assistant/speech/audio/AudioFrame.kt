package com.nova.assistant.speech.audio

/**
 * Reusable frame container holding PCM 16-bit samples.
 * Backing array is owned and reused by the capture loop to avoid allocations.
 */
class AudioFrame(
    val samples: ShortArray,
    var sampleCount: Int = 0,
    var frameIndex: Long = 0L,
    var timestampMillis: Long = 0L
)

/**
 * Immutable analysis metrics computed from one PCM frame.
 *
 * IMPORTANT: dBFS measures digital audio amplitude relative to full scale (0 dBFS).
 * It is NOT a calibrated environmental sound pressure level (dB SPL).
 */
data class AudioFrameMetrics(
    val rms: Double,
    val peak: Double,
    val normalizedAmplitude: Float,
    val dbfs: Double,
    val isClipping: Boolean
) {
    companion object {
        const val SILENCE_FLOOR_DBFS = -96.0
        val ZERO = AudioFrameMetrics(
            rms = 0.0,
            peak = 0.0,
            normalizedAmplitude = 0f,
            dbfs = SILENCE_FLOOR_DBFS,
            isClipping = false
        )
    }
}
