package com.nova.assistant.speech.audio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates foreground microphone permission state, global microphone-off switch,
 * lifecycle/lock cleanup, and [AudioCaptureEngine] telemetry for Audio Diagnostics UI.
 *
 * Never requests permissions automatically and never auto-restarts recording.
 */
class AudioCaptureViewModel(
    private val engine: AudioCaptureEngine,
    private val scopeOverride: CoroutineScope? = null
) : ViewModel() {

    private val workScope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    private var hasPreviouslyBeenGranted: Boolean = false
    private var hasRequestedPermissionBefore: Boolean = false
    private var sessionCounter: Int = 0

    private val _uiState = MutableStateFlow(
        AudioDiagnosticsUiState(
            config = engine.config,
            telemetry = engine.telemetry.value
        )
    )
    val uiState: StateFlow<AudioDiagnosticsUiState> = _uiState.asStateFlow()

    init {
        workScope.launch {
            engine.status.collect { status ->
                val current = _uiState.value
                val detail = when (status) {
                    CaptureStatus.IDLE -> "Ready for foreground microphone test."
                    CaptureStatus.REQUESTING_PERMISSION -> "Waiting for Android microphone permission..."
                    CaptureStatus.INITIALIZING -> "Initializing AudioRecord (16 kHz mono PCM 16-bit)..."
                    CaptureStatus.LISTENING -> "Microphone active in foreground only. Audio stays in RAM."
                    CaptureStatus.STOPPED -> current.statusDetail
                    CaptureStatus.INTERRUPTED -> AudioSourceError.INTERRUPTED_BY_SYSTEM.label
                        ?: "Capture interrupted."
                    CaptureStatus.ERROR -> engine.lastError.value.label ?: "Audio capture error."
                }
                _uiState.value = current.copy(
                    captureStatus = status,
                    statusDetail = detail,
                    lastError = engine.lastError.value
                )
            }
        }
        workScope.launch {
            engine.telemetry.collect { telemetry ->
                _uiState.value = _uiState.value.copy(telemetry = telemetry)
            }
        }
        workScope.launch {
            engine.lastError.collect { error ->
                _uiState.value = _uiState.value.copy(lastError = error)
            }
        }
    }

    /**
     * Synchronizes current Android permission status (e.g., on screen entry or return from Settings).
     * Never starts recording automatically.
     */
    fun syncPermissionState(isGranted: Boolean, shouldShowRationale: Boolean) {
        if (isGranted) {
            hasPreviouslyBeenGranted = true
            _uiState.value = _uiState.value.copy(
                permissionStatus = MicrophonePermissionStatus.GRANTED,
                isPermissionSettingsPromptVisible = false,
                lastError = if (_uiState.value.lastError == AudioSourceError.PERMISSION_DENIED) {
                    AudioSourceError.NONE
                } else {
                    _uiState.value.lastError
                }
            )
            return
        }

        // Permission is NOT granted. Check engine status directly so no race window exists.
        if (isEngineActive()) {
            engine.stop(AudioStopReason.PERMISSION_REVOKED)
        } else {
            engine.clearBuffer()
        }

        val status = when {
            hasPreviouslyBeenGranted -> MicrophonePermissionStatus.REVOKED
            hasRequestedPermissionBefore && !shouldShowRationale ->
                MicrophonePermissionStatus.PERMANENTLY_DENIED
            hasRequestedPermissionBefore -> MicrophonePermissionStatus.DENIED
            else -> MicrophonePermissionStatus.NOT_REQUESTED
        }

        _uiState.value = _uiState.value.copy(
            permissionStatus = status,
            isPermissionSettingsPromptVisible =
                status == MicrophonePermissionStatus.PERMANENTLY_DENIED ||
                    status == MicrophonePermissionStatus.REVOKED,
            statusDetail = when (status) {
                MicrophonePermissionStatus.REVOKED ->
                    "Microphone permission was revoked or expired. Buffer cleared."
                MicrophonePermissionStatus.PERMANENTLY_DENIED ->
                    "Permission denied repeatedly. Enable Microphone in Android App Settings."
                MicrophonePermissionStatus.DENIED ->
                    "Microphone permission denied. Diagnostics dashboard remains available."
                else -> "Permission not yet requested. Tap Start Microphone Test to request."
            }
        )
    }

    fun markPermissionRequestLaunched() {
        hasRequestedPermissionBefore = true
        _uiState.value = _uiState.value.copy(
            captureStatus = CaptureStatus.REQUESTING_PERMISSION,
            statusDetail = "Waiting for Android microphone permission..."
        )
    }

    fun onPermissionResult(granted: Boolean, shouldShowRationale: Boolean) {
        hasRequestedPermissionBefore = true
        syncPermissionState(isGranted = granted, shouldShowRationale = shouldShowRationale)
        if (granted) {
            startCaptureIfAllowed()
        } else {
            _uiState.value = _uiState.value.copy(
                captureStatus = CaptureStatus.IDLE,
                lastError = AudioSourceError.PERMISSION_DENIED
            )
        }
    }

    fun startCaptureIfAllowed(): Boolean {
        val current = _uiState.value
        if (current.globalMicDisabled) {
            _uiState.value = current.copy(
                lastError = AudioSourceError.MICROPHONE_DISABLED,
                statusDetail = AudioSourceError.MICROPHONE_DISABLED.label
                    ?: "Global microphone switch is off."
            )
            return false
        }
        if (current.permissionStatus != MicrophonePermissionStatus.GRANTED) {
            _uiState.value = current.copy(
                lastError = AudioSourceError.PERMISSION_DENIED,
                statusDetail = "Grant microphone permission before starting."
            )
            return false
        }
        val started = engine.start(workScope)
        if (started) {
            sessionCounter += 1
            _uiState.value = _uiState.value.copy(
                sessionCount = sessionCounter,
                lastError = AudioSourceError.NONE,
                statusDetail = "Starting foreground microphone capture..."
            )
        }
        return started
    }

    fun stopCapture(reason: AudioStopReason = AudioStopReason.USER_STOP) {
        engine.stop(reason)
        _uiState.value = _uiState.value.copy(
            captureStatus = when (reason) {
                AudioStopReason.SYSTEM_INTERRUPTED -> CaptureStatus.INTERRUPTED
                AudioStopReason.CAPTURE_ERROR -> CaptureStatus.ERROR
                else -> CaptureStatus.STOPPED
            },
            statusDetail = reason.message
        )
    }

    fun cancelCapture() {
        stopCapture(AudioStopReason.USER_CANCEL)
    }

    fun setGlobalMicDisabled(disabled: Boolean) {
        if (disabled) {
            engine.stop(AudioStopReason.MICROPHONE_DISABLED)
            engine.clearBuffer()
            _uiState.value = _uiState.value.copy(
                globalMicDisabled = true,
                captureStatus = CaptureStatus.STOPPED,
                lastError = AudioSourceError.MICROPHONE_DISABLED,
                statusDetail = AudioStopReason.MICROPHONE_DISABLED.message
            )
        } else {
            _uiState.value = _uiState.value.copy(
                globalMicDisabled = false,
                lastError = if (_uiState.value.lastError == AudioSourceError.MICROPHONE_DISABLED) {
                    AudioSourceError.NONE
                } else {
                    _uiState.value.lastError
                },
                statusDetail = "Global microphone switch enabled. Tap Start Microphone Test to begin."
            )
        }
    }

    fun onScreenLeft() {
        if (isEngineActive()) {
            stopCapture(AudioStopReason.NAVIGATED_AWAY)
        } else {
            engine.clearBuffer()
        }
    }

    fun onAppBackgrounded() {
        if (isEngineActive()) {
            stopCapture(AudioStopReason.APP_BACKGROUNDED)
        } else {
            engine.clearBuffer()
        }
    }

    fun onDeviceLocked() {
        if (isEngineActive()) {
            stopCapture(AudioStopReason.DEVICE_LOCKED)
        } else {
            engine.clearBuffer()
        }
    }

    private fun isEngineActive(): Boolean {
        val engineStatus = engine.status.value
        return engineStatus == CaptureStatus.INITIALIZING ||
            engineStatus == CaptureStatus.LISTENING ||
            engineStatus == CaptureStatus.REQUESTING_PERMISSION
    }

    override fun onCleared() {
        engine.stop(AudioStopReason.VIEWMODEL_CLEARED)
        engine.clearBuffer()
        super.onCleared()
    }

    class Factory(
        private val engine: AudioCaptureEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(AudioCaptureViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return AudioCaptureViewModel(engine = engine) as T
        }
    }
}
