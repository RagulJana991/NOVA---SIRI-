package com.nova.assistant.speech.audio

import androidx.compose.runtime.Immutable
import com.nova.assistant.core.AppRuntimeMode
import java.util.Locale

enum class CaptureStatus(val label: String) {
    IDLE("Idle"),
    REQUESTING_PERMISSION("Requesting permission"),
    INITIALIZING("Initializing"),
    LISTENING("Listening"),
    STOPPED("Stopped"),
    INTERRUPTED("Interrupted"),
    ERROR("Error")
}

enum class MicrophonePermissionStatus(val label: String) {
    GRANTED("Granted"),
    DENIED("Denied"),
    PERMANENTLY_DENIED("Repeatedly denied (open Settings)"),
    REVOKED("Revoked"),
    NOT_REQUESTED("Not requested"),
    UNAVAILABLE("Unavailable")
}

enum class AudioStopReason(val message: String) {
    USER_STOP("Stopped by user"),
    USER_CANCEL("Cancelled by user"),
    NAVIGATED_AWAY("Stopped after leaving Audio Diagnostics"),
    APP_BACKGROUNDED("Stopped when app left foreground"),
    DEVICE_LOCKED("Stopped when device locked"),
    PERMISSION_REVOKED("Stopped after microphone permission was revoked"),
    MICROPHONE_DISABLED("Stopped because global microphone switch is off"),
    SYSTEM_INTERRUPTED("Capture silenced or interrupted by system"),
    CAPTURE_ERROR("Stopped due to audio capture error"),
    VIEWMODEL_CLEARED("Released when screen closed")
}

enum class AudioSourceError(val label: String?) {
    NONE(null),
    PERMISSION_DENIED("Microphone permission is required for the foreground mic test."),
    MICROPHONE_DISABLED("Global microphone switch is turned off."),
    UNSUPPORTED_CONFIG("Device does not support 16 kHz mono PCM 16-bit capture."),
    INIT_FAILED("AudioRecord failed to initialize."),
    START_FAILED("AudioRecord failed to start recording."),
    READ_ERROR("Audio stream read error occurred. Buffer cleared."),
    INTERRUPTED_BY_SYSTEM("Audio capture was silenced or interrupted by Android or another app."),
    DEVICE_LOCKED("Device locked. Capture stopped and buffer cleared."),
    LIFECYCLE_STOPPED("Capture stopped because screen is no longer active.")
}

/**
 * Profiling telemetry isolation modes (enabled on debug & profileable builds only;
 * strictly disabled in release builds). Never alters real 50 fps audio processing.
 */
enum class TelemetryDisplayMode(val label: String, val shortCode: String) {
    FULL("A: Full live UI", "A"),
    NO_WAVEFORM("B: Waveform disabled", "B"),
    NO_METRICS("C: Metrics frozen", "C"),
    FROZEN_ALL("D: All telemetry frozen", "D")
}

/**
 * Low-frequency control, permission, and status state (emitted on change only).
 */
@Immutable
data class AudioControlState(
    val runtimeMode: AppRuntimeMode = AppRuntimeMode.SIMULATION,
    val permissionStatus: MicrophonePermissionStatus = MicrophonePermissionStatus.NOT_REQUESTED,
    val captureStatus: CaptureStatus = CaptureStatus.IDLE,
    val globalMicDisabled: Boolean = false,
    val config: AudioCaptureConfig = AudioCaptureConfig(),
    val lastError: AudioSourceError = AudioSourceError.NONE,
    val statusDetail: String = "Ready for foreground microphone test.",
    val isPermissionSettingsPromptVisible: Boolean = false,
    val sessionCount: Int = 0
) {
    val isListening: Boolean
        get() = captureStatus == CaptureStatus.LISTENING

    val isBusy: Boolean
        get() = captureStatus == CaptureStatus.INITIALIZING ||
            captureStatus == CaptureStatus.LISTENING ||
            captureStatus == CaptureStatus.REQUESTING_PERMISSION

    val canStart: Boolean
        get() = !globalMicDisabled &&
            captureStatus != CaptureStatus.INITIALIZING &&
            captureStatus != CaptureStatus.LISTENING &&
            captureStatus != CaptureStatus.REQUESTING_PERMISSION
}

/**
 * Bounded waveform snapshot updated on the shared 10 FPS visualization tick.
 * Uses an immutable-after-publish [FloatArray] snapshot (zero Float boxing).
 */
@Immutable
class WaveformState(
    val samples: FloatArray,
    val sequence: Long = 0L,
    val isActive: Boolean = false,
    val isClipping: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WaveformState) return false
        return sequence == other.sequence &&
            isActive == other.isActive &&
            isClipping == other.isClipping
    }

    override fun hashCode(): Int {
        var result = sequence.hashCode()
        result = 31 * result + isActive.hashCode()
        result = 31 * result + isClipping.hashCode()
        return result
    }

    companion object {
        fun empty(barCount: Int = 64): WaveformState =
            WaveformState(samples = FloatArray(barCount), sequence = 0L, isActive = false, isClipping = false)
    }
}

/**
 * Draw-phase audio level meter state updated on the shared 10 FPS visualization tick.
 * Formatted numerical text lives in [AudioStatsState] (2 FPS) so text layout never runs at 10 FPS.
 */
@Immutable
data class LevelMeterState(
    val normalizedAmplitude: Float = 0f,
    val isClipping: Boolean = false,
    val isActive: Boolean = false
)

/**
 * Low-frequency numerical audio statistics state updated at 2 FPS (every 5th shared tick).
 * Pre-formatted labels are computed off the main thread and skipped when unchanged.
 */
@Immutable
data class AudioStatsState(
    val dbfs: Double = AudioFrameMetrics.SILENCE_FLOOR_DBFS,
    val dbfsLabel: String = "-∞ dBFS",
    val levelPercentLabel: String = "0%",
    val rms: Double = 0.0,
    val peak: Double = 0.0,
    val rmsPeakLabel: String = "0.0000 / 0.0000",
    val peakHoldDbfs: Double = AudioFrameMetrics.SILENCE_FLOOR_DBFS,
    val peakHoldLabel: String = "-∞ dBFS",
    val isClipping: Boolean = false,
    val clippingCount: Long = 0L,
    val isCalibrating: Boolean = false,
    val isAudioActive: Boolean = false,
    val silenceDurationMs: Long = 0L,
    val silenceDurationLabel: String = "00:00.0",
    val activeThresholdDbFs: Double = -47.0,
    val framesProcessed: Long = 0L,
    val framesPerSecond: Double = 0.0,
    val framesPerSecondLabel: String = "0.0 fps",
    val readErrors: Long = 0L,
    val droppedSamples: Long = 0L,
    val bufferUtilization: Float = 0f,
    val bufferSamples: Int = 0,
    val bufferCapacitySamples: Int = 80_000,
    val stopLatencyMs: Long? = null,
    val stopLatencyLabel: String = "Unavailable",
    val isClientSilenced: Boolean = false
)

/**
 * Aggregated telemetry snapshot kept at 2 FPS for diagnostics/tests.
 */
@Immutable
data class AudioTelemetrySnapshot(
    val rms: Double = 0.0,
    val peak: Double = 0.0,
    val normalizedAmplitude: Float = 0f,
    val dbfs: Double = AudioFrameMetrics.SILENCE_FLOOR_DBFS,
    val peakHoldDbfs: Double = AudioFrameMetrics.SILENCE_FLOOR_DBFS,
    val isClipping: Boolean = false,
    val clippingCount: Long = 0L,
    val isCalibrating: Boolean = false,
    val isAudioActive: Boolean = false,
    val silenceDurationMs: Long = 0L,
    val activeThresholdDbFs: Double = -47.0,
    val recordingDurationMs: Long = 0L,
    val framesProcessed: Long = 0L,
    val framesPerSecond: Double = 0.0,
    val readErrors: Long = 0L,
    val droppedSamples: Long = 0L,
    val bufferUtilization: Float = 0f,
    val bufferSamples: Int = 0,
    val bufferCapacitySamples: Int = 80_000,
    val isClientSilenced: Boolean = false
)

object AudioTelemetryFormatting {
    fun formatDbFs(dbfs: Double): String {
        if (dbfs <= AudioFrameMetrics.SILENCE_FLOOR_DBFS + 0.1) return "-∞ dBFS"
        return String.format(Locale.US, "%.1f dBFS", dbfs)
    }

    fun formatPercent(normalized: Float): String = "${(normalized.coerceIn(0f, 1f) * 100f).toInt()}%"

    fun formatRmsPeak(rms: Double, peak: Double): String =
        String.format(Locale.US, "%.4f / %.4f", rms, peak)

    fun formatDurationMs(durationMs: Long): String {
        val safeMs = durationMs.coerceAtLeast(0L)
        val totalSeconds = safeMs / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val tenths = (safeMs % 1000L) / 100L
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    fun formatDurationSeconds(totalSeconds: Long): String {
        val safeSec = totalSeconds.coerceAtLeast(0L)
        val minutes = safeSec / 60L
        val seconds = safeSec % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    fun formatFps(fps: Double): String = String.format(Locale.US, "%.1f fps", fps)

    fun formatStopLatency(latencyMs: Long?): String =
        if (latencyMs == null || latencyMs < 0L) "Unavailable" else "${latencyMs} ms"
}
