package com.nova.assistant.speech.audio

/**
 * Immutable configuration for foreground PCM audio capture and analysis.
 * Initial Release 1 baseline: 16 kHz, mono, PCM 16-bit, 20 ms frames, 5 s buffer.
 */
data class AudioCaptureConfig(
    val sampleRateHz: Int = 16_000,
    val channelCount: Int = 1,
    val bytesPerSample: Int = 2,
    val frameDurationMs: Int = 20,
    val ringBufferDurationSeconds: Int = 5,
    val waveformBarCount: Int = 64,
    val uiEmitIntervalMs: Long = 40L,
    val calibrationDurationMs: Long = 500L,
    val defaultNoiseFloorDbFs: Double = -55.0,
    val minActivityThresholdDbFs: Double = -48.0,
    val activityMarginAboveFloorDb: Double = 8.0,
    val hysteresisDb: Double = 4.0,
    val minSilenceDurationMs: Long = 300L
) {
    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        require(channelCount == 1) { "Only mono (channelCount=1) is supported in Phase 1B" }
        require(bytesPerSample == 2) { "Only PCM 16-bit (bytesPerSample=2) is supported in Phase 1B" }
        require(frameDurationMs > 0) { "frameDurationMs must be positive" }
        require(ringBufferDurationSeconds > 0) { "ringBufferDurationSeconds must be positive" }
        require(waveformBarCount > 0) { "waveformBarCount must be positive" }
        require(uiEmitIntervalMs > 0L) { "uiEmitIntervalMs must be positive" }
    }

    val samplesPerFrame: Int = (sampleRateHz * frameDurationMs) / 1000
    val bytesPerFrame: Int = samplesPerFrame * bytesPerSample
    val ringBufferCapacitySamples: Int = sampleRateHz * ringBufferDurationSeconds
    val channelLabel: String = "MONO"
    val encodingLabel: String = "PCM 16-bit"
}
