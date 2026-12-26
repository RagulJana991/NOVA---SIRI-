package com.nova.assistant.speech.audio

import com.nova.assistant.core.AppRuntimeMode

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
 * Immutable telemetry snapshot emitted from the capture engine at ~20-30 FPS.
 * Contains only aggregated digital levels and normalized waveform display points.
 */
data class AudioTelemetrySnapshot(
    val waveform: List<Float> = List(64) { 0f },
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
    val readErrors: Long = 0L,
    val bufferUtilization: Float = 0f,
    val bufferSamples: Int = 0,
    val bufferCapacitySamples: Int = 80_000,
    val isClientSilenced: Boolean = false
)

/**
 * Immutable presentation state consumed by the Audio Diagnostics Compose screen.
 */
data class AudioDiagnosticsUiState(
    val runtimeMode: AppRuntimeMode = AppRuntimeMode.SIMULATION,
    val permissionStatus: MicrophonePermissionStatus = MicrophonePermissionStatus.NOT_REQUESTED,
    val captureStatus: CaptureStatus = CaptureStatus.IDLE,
    val globalMicDisabled: Boolean = false,
    val config: AudioCaptureConfig = AudioCaptureConfig(),
    val telemetry: AudioTelemetrySnapshot = AudioTelemetrySnapshot(
        waveform = List(AudioCaptureConfig().waveformBarCount) { 0f },
        bufferCapacitySamples = AudioCaptureConfig().ringBufferCapacitySamples
    ),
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
