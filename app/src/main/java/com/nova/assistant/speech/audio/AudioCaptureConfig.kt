package com.nova.assistant.speech.audio

/**
 * Immutable configuration for foreground PCM audio capture and analysis.
 *
 * Audio processing stays at full 50 frames/sec (16 kHz / 20 ms / 320 samples / 5 s buffer).
 * All UI visualization streams are driven by a single synchronized [uiTickIntervalMs]
 * scheduler so Choreographer wakes once per tick instead of on overlapping timers:
 * - Waveform & Level Meter bar: 10 FPS (every 1 tick, 100 ms)
 * - Numerical stats & formatted dBFS/RMS/Peak text: 2 FPS (every 5 ticks, 500 ms)
 * - Recording duration: 1 FPS (every 10 ticks, 1000 ms)
 */
data class AudioCaptureConfig(
    val sampleRateHz: Int = 16_000,
    val channelCount: Int = 1,
    val bytesPerSample: Int = 2,
    val frameDurationMs: Int = 20,
    val ringBufferDurationSeconds: Int = 5,
    val waveformBarCount: Int = 64,
    val uiTickIntervalMs: Long = 100L,         // Shared 10 FPS base tick
    val statsTicksPerUpdate: Int = 5,           // 2 FPS (5 x 100 ms)
    val durationTicksPerUpdate: Int = 10,       // 1 FPS (10 x 100 ms)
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
        require(uiTickIntervalMs > 0L) { "uiTickIntervalMs must be positive" }
        require(statsTicksPerUpdate > 0) { "statsTicksPerUpdate must be positive" }
        require(durationTicksPerUpdate > 0) { "durationTicksPerUpdate must be positive" }
    }

    val samplesPerFrame: Int = (sampleRateHz * frameDurationMs) / 1000
    val bytesPerFrame: Int = samplesPerFrame * bytesPerSample
    val ringBufferCapacitySamples: Int = sampleRateHz * ringBufferDurationSeconds
    val channelLabel: String = "MONO"
    val encodingLabel: String = "PCM 16-bit"
}
