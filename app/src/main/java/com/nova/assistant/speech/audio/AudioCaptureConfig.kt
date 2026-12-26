package com.nova.assistant.speech.audio

/**
 * Immutable configuration for foreground PCM audio capture and analysis.
 *
 * Audio processing stays at full 50 frames/sec (16 kHz / 20 ms / 320 samples / 5 s buffer).
 * UI telemetry streams are throttled independently to keep main-thread and RenderThread load low.
 */
data class AudioCaptureConfig(
    val sampleRateHz: Int = 16_000,
    val channelCount: Int = 1,
    val bytesPerSample: Int = 2,
    val frameDurationMs: Int = 20,
    val ringBufferDurationSeconds: Int = 5,
    val waveformBarCount: Int = 64,
    val waveformEmitIntervalMs: Long = 66L,    // ~15 FPS
    val levelMeterEmitIntervalMs: Long = 100L,  // 10 FPS
    val statsEmitIntervalMs: Long = 500L,       // 2 FPS
    val durationEmitIntervalMs: Long = 1000L,   // 1 FPS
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
        require(waveformEmitIntervalMs > 0L) { "waveformEmitIntervalMs must be positive" }
        require(levelMeterEmitIntervalMs > 0L) { "levelMeterEmitIntervalMs must be positive" }
        require(statsEmitIntervalMs > 0L) { "statsEmitIntervalMs must be positive" }
        require(durationEmitIntervalMs > 0L) { "durationEmitIntervalMs must be positive" }
    }

    val samplesPerFrame: Int = (sampleRateHz * frameDurationMs) / 1000
    val bytesPerFrame: Int = samplesPerFrame * bytesPerSample
    val ringBufferCapacitySamples: Int = sampleRateHz * ringBufferDurationSeconds
    val channelLabel: String = "MONO"
    val encodingLabel: String = "PCM 16-bit"
}
