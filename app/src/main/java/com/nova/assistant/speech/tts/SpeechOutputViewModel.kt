package com.nova.assistant.speech.tts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nova.assistant.core.Clock
import com.nova.assistant.core.SystemClockProvider
import com.nova.assistant.speech.coordination.AudioCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Coordinates offline TTS voice resolution, parameter bounds, mutual exclusion
 * with microphone capture via [AudioCoordinator], latency tracking, and the
 * user-initiated 30-run warm benchmark.
 *
 * Privacy guarantees:
 * - Never persists custom text input (clears on [onCleared]).
 * - Never logs spoken text.
 * - Never auto-downloads voices or falls back to network voices.
 * - Never auto-restarts microphone capture after playback ends.
 */
class SpeechOutputViewModel(
    private val engine: SpeechOutputEngine,
    private val coordinator: AudioCoordinator,
    private val focusController: AudioFocusController,
    private val stopMicrophoneAndClear: () -> Unit,
    private val config: SpeechOutputConfig = SpeechOutputConfig(),
    private val clock: Clock = SystemClockProvider,
    private val scopeOverride: CoroutineScope? = null
) : ViewModel(), SpeechCallbackListener {

    private val workScope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    private val latencyTracker = SpeechLatencyTracker(clock)
    private var allDiscoveredVoices: List<VoiceDescriptor> = emptyList()

    @Volatile
    private var activeUtteranceId: String? = null

    @Volatile
    private var benchmarkActive: Boolean = false

    @Volatile
    private var benchmarkIndex: Int = 0

    private val _uiState = MutableStateFlow(SpeechOutputUiState())
    val uiState: StateFlow<SpeechOutputUiState> = _uiState.asStateFlow()

    init {
        engine.setListener(this)
        workScope.launch {
            coordinator.ownershipState.collect { ownership ->
                _uiState.value = _uiState.value.copy(audioOwnershipState = ownership)
            }
        }
        workScope.launch {
            coordinator.lastEvent.collect { event ->
                _uiState.value = _uiState.value.copy(coordinationDetail = event)
            }
        }
    }

    fun initializeEngine() {
        val current = _uiState.value
        if (current.initState == TtsInitState.INITIALIZING || current.initState == TtsInitState.READY) {
            return
        }
        latencyTracker.onInitRequested()
        _uiState.value = current.copy(
            initState = TtsInitState.INITIALIZING,
            errorMessage = null,
            statusMessage = "Initializing local Android TextToSpeech engine..."
        )
        engine.initialize(config.initTimeoutMs)
    }

    fun selectVoice(voice: VoiceDescriptor) {
        if (!voice.isOfflineEligible) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Rejected '${voice.name}': ${voice.eligibilityLabel}."
            )
            return
        }
        val applied = engine.applyVoice(voice)
        if (!applied) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Engine failed to apply voice '${voice.name}'."
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            selectedVoice = voice,
            errorMessage = null,
            statusMessage = "Selected offline voice: ${voice.name} (${voice.languageTag})"
        )
    }

    fun setSpeechRate(rate: Float) {
        val clamped = SpeechOutputConfig.clampRate(rate)
        engine.applySpeechRate(clamped)
        _uiState.value = _uiState.value.copy(speechRate = clamped)
    }

    fun setPitch(pitch: Float) {
        val clamped = SpeechOutputConfig.clampPitch(pitch)
        engine.applyPitch(clamped)
        _uiState.value = _uiState.value.copy(pitch = clamped)
    }

    fun resetVoiceSettings() {
        val resolution = OfflineVoiceResolver.resolve(allDiscoveredVoices)
        val defaultRate = SpeechOutputConfig.DEFAULT_SPEECH_RATE
        val defaultPitch = SpeechOutputConfig.DEFAULT_PITCH
        engine.applySpeechRate(defaultRate)
        engine.applyPitch(defaultPitch)
        resolution.selectedVoice?.let { engine.applyVoice(it) }
        _uiState.value = _uiState.value.copy(
            speechRate = defaultRate,
            pitch = defaultPitch,
            selectedVoice = resolution.selectedVoice,
            errorMessage = null,
            statusMessage = "Voice settings reset (rate 0.95, pitch 1.00)."
        )
    }

    fun selectTestUtterance(utteranceId: String) {
        _uiState.value = _uiState.value.copy(
            selectedUtteranceId = utteranceId,
            errorMessage = null
        )
    }

    fun updateCustomText(text: String) {
        _uiState.value = _uiState.value.copy(
            customText = text.take(config.maxCustomTextLength)
        )
    }

    fun clearCustomText() {
        _uiState.value = _uiState.value.copy(customText = "")
    }

    fun setAirplaneModeVerification(status: AirplaneModeVerification) {
        _uiState.value = _uiState.value.copy(airplaneModeVerification = status)
    }

    fun speakSelectedOrCustom() {
        val state = _uiState.value
        val textToSpeak = if (state.customText.isNotBlank()) {
            state.customText.trim()
        } else {
            SpeechOutputConfig.predefinedUtterances
                .firstOrNull { it.id == state.selectedUtteranceId }
                ?.text
                .orEmpty()
        }
        speakInternal(textToSpeak, isBenchmark = false)
    }

    fun startWarmBenchmark() {
        if (_uiState.value.initState != TtsInitState.READY) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Initialize TTS with an offline voice before benchmarking."
            )
            return
        }
        if (_uiState.value.selectedVoice == null) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "No offline voice available for benchmark."
            )
            return
        }
        if (benchmarkActive || _uiState.value.isSpeaking) {
            return
        }
        latencyTracker.clearBenchmark()
        benchmarkActive = true
        benchmarkIndex = 0
        _uiState.value = _uiState.value.copy(
            latency = snapshotLatencyMetrics(),
            errorMessage = null,
            statusMessage = "Starting ${config.benchmarkIterations}-run warm TTS benchmark..."
        )
        runNextBenchmarkUtterance()
    }

    fun stopBenchmark() {
        benchmarkActive = false
        stopSpeaking()
        _uiState.value = _uiState.value.copy(
            latency = snapshotLatencyMetrics(),
            statusMessage = "Benchmark stopped after ${latencyTracker.benchmarkSampleCount()} runs."
        )
    }

    private fun runNextBenchmarkUtterance() {
        if (!benchmarkActive) return
        if (benchmarkIndex >= config.benchmarkIterations) {
            benchmarkActive = false
            _uiState.value = _uiState.value.copy(
                latency = snapshotLatencyMetrics(),
                statusMessage = "Benchmark complete (${latencyTracker.benchmarkSampleCount()} warm runs)."
            )
            return
        }
        val text = SpeechOutputConfig.benchmarkUtterances[
            benchmarkIndex % SpeechOutputConfig.benchmarkUtterances.size
        ]
        benchmarkIndex += 1
        speakInternal(text, isBenchmark = true)
    }

    private fun speakInternal(rawText: String, isBenchmark: Boolean): Boolean {
        val text = rawText.trim()
        if (text.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Cannot speak empty text."
            )
            return false
        }
        val current = _uiState.value
        if (current.initState != TtsInitState.READY) {
            _uiState.value = current.copy(
                errorMessage = "TTS engine is not ready (state=${current.initState.label})."
            )
            return false
        }
        val voice = current.selectedVoice
        if (voice == null || !voice.isOfflineEligible) {
            _uiState.value = current.copy(
                errorMessage = "No eligible offline voice selected. Refusing network playback."
            )
            return false
        }
        if (current.isSpeaking) {
            // Prevent duplicate overlapping Speak requests.
            return false
        }

        // Strict mutual exclusion: stop mic, clear ring buffer, acquire transient focus.
        val acquired = coordinator.tryAcquireForSpeaking(
            stopMicAndClearBuffers = stopMicrophoneAndClear,
            requestAudioFocus = {
                focusController.requestTransientFocus { reason ->
                    handleAudioInterruption(reason)
                }
            }
        )
        if (!acquired) {
            benchmarkActive = false
            _uiState.value = _uiState.value.copy(
                playbackState = SpeechPlaybackState.ERROR,
                errorMessage = coordinator.lastEvent.value,
                latency = snapshotLatencyMetrics()
            )
            return false
        }

        val utteranceId = "nova-${UUID.randomUUID()}"
        activeUtteranceId = utteranceId
        latencyTracker.onSpeakRequested()
        _uiState.value = _uiState.value.copy(
            playbackState = SpeechPlaybackState.PREPARING,
            errorMessage = null,
            statusMessage = if (isBenchmark) {
                "Benchmark run $benchmarkIndex / ${config.benchmarkIterations}..."
            } else {
                "Preparing offline playback..."
            }
        )

        engine.applySpeechRate(current.speechRate)
        engine.applyPitch(current.pitch)
        val started = engine.speak(text, utteranceId)
        if (!started) {
            activeUtteranceId = null
            benchmarkActive = false
            coordinator.reportError(
                releaseAudioFocus = focusController::abandonFocus,
                detail = "TTS engine rejected speak request."
            )
            _uiState.value = _uiState.value.copy(
                playbackState = SpeechPlaybackState.ERROR,
                errorMessage = "TTS engine rejected speak request.",
                latency = snapshotLatencyMetrics()
            )
            return false
        }
        return true
    }

    fun stopSpeaking() {
        benchmarkActive = false
        val hadActive = activeUtteranceId != null || _uiState.value.isSpeaking
        if (!hadActive) return
        latencyTracker.onStopRequested()
        _uiState.value = _uiState.value.copy(
            playbackState = SpeechPlaybackState.STOPPING,
            statusMessage = "Stopping speech..."
        )
        activeUtteranceId = null
        engine.stop()
        coordinator.releaseSpeaking(
            releaseAudioFocus = focusController::abandonFocus,
            reason = "Speech stopped by user; idle"
        )
        _uiState.value = _uiState.value.copy(
            playbackState = SpeechPlaybackState.IDLE,
            statusMessage = "Stopped.",
            latency = snapshotLatencyMetrics()
        )
    }

    fun onAppBackgroundedOrLocked() {
        if (benchmarkActive || activeUtteranceId != null || _uiState.value.isSpeaking) {
            benchmarkActive = false
            activeUtteranceId = null
            engine.stop()
            coordinator.handleInterruption(
                releaseAudioFocus = focusController::abandonFocus,
                reason = "Stopped on background/lock"
            )
            _uiState.value = _uiState.value.copy(
                playbackState = SpeechPlaybackState.IDLE,
                statusMessage = "Speech stopped (background/lock).",
                latency = snapshotLatencyMetrics()
            )
        }
    }

    private fun handleAudioInterruption(reason: String) {
        benchmarkActive = false
        activeUtteranceId = null
        engine.stop()
        coordinator.handleInterruption(
            releaseAudioFocus = focusController::abandonFocus,
            reason = reason
        )
        _uiState.value = _uiState.value.copy(
            playbackState = SpeechPlaybackState.INTERRUPTED,
            statusMessage = reason,
            errorMessage = reason,
            latency = snapshotLatencyMetrics()
        )
    }

    // --- SpeechCallbackListener ---

    override fun onInitialized(
        success: Boolean,
        engineName: String,
        voices: List<VoiceDescriptor>,
        error: String?
    ) {
        if (!success) {
            _uiState.value = _uiState.value.copy(
                engineName = engineName,
                initState = TtsInitState.ERROR,
                errorMessage = error ?: "TTS initialization failed.",
                statusMessage = "TTS unavailable. Text-only mode active.",
                setupInstructions = "Check Android Settings → Accessibility/System → Text-to-speech output."
            )
            return
        }

        latencyTracker.onInitCompleted()
        allDiscoveredVoices = voices
        val resolution = OfflineVoiceResolver.resolve(voices)

        // Apply strict default offline voice and initial rate/pitch (0.95 / 1.00).
        resolution.selectedVoice?.let { engine.applyVoice(it) }
        engine.applySpeechRate(_uiState.value.speechRate)
        engine.applyPitch(_uiState.value.pitch)

        _uiState.value = _uiState.value.copy(
            engineName = engineName,
            initState = TtsInitState.READY,
            offlineVoices = resolution.offlineVoices,
            selectedVoice = resolution.selectedVoice,
            rejectedNetworkVoiceCount = resolution.rejectedNetworkVoiceCount,
            missingDataVoiceCount = resolution.missingDataVoiceCount,
            hasOfflineIndianEnglish = resolution.hasOfflineIndianEnglish,
            hasOfflineEnglish = resolution.hasOfflineEnglish,
            hasOfflineTamil = resolution.hasOfflineTamil,
            setupInstructions = resolution.fallbackNote,
            errorMessage = null,
            statusMessage = if (resolution.selectedVoice != null) {
                "Ready (${resolution.offlineVoices.size} offline voices; ${resolution.rejectedNetworkVoiceCount} network rejected)."
            } else {
                "Text-only mode: no offline English voice installed."
            },
            latency = snapshotLatencyMetrics()
        )
    }

    override fun onInitTimeout() {
        _uiState.value = _uiState.value.copy(
            initState = TtsInitState.TIMEOUT,
            errorMessage = "TTS initialization timed out.",
            statusMessage = "Text-only mode active.",
            setupInstructions = "Retry initialization or verify the installed TTS engine in Android Settings."
        )
    }

    override fun onUtteranceStarted(utteranceId: String) {
        if (utteranceId != activeUtteranceId) return // Drop stale callback!
        latencyTracker.onUtteranceStarted(recordInBenchmark = benchmarkActive)
        _uiState.value = _uiState.value.copy(
            playbackState = SpeechPlaybackState.SPEAKING,
            statusMessage = "Speaking offline...",
            latency = snapshotLatencyMetrics()
        )
    }

    override fun onUtteranceCompleted(utteranceId: String) {
        if (utteranceId != activeUtteranceId) return // Drop stale callback!
        activeUtteranceId = null
        latencyTracker.onUtteranceCompleted()
        coordinator.releaseSpeaking(
            releaseAudioFocus = focusController::abandonFocus,
            reason = "Speech completed; idle"
        )
        _uiState.value = _uiState.value.copy(
            playbackState = SpeechPlaybackState.IDLE,
            statusMessage = "Speech completed.",
            latency = snapshotLatencyMetrics()
        )
        if (benchmarkActive) {
            runNextBenchmarkUtterance()
        }
    }

    override fun onUtteranceStopped(utteranceId: String, interrupted: Boolean) {
        // Record stop-to-callback latency even if activeUtteranceId was cleared during stop().
        latencyTracker.onStopCallbackReceived()
        if (utteranceId != activeUtteranceId) {
            _uiState.value = _uiState.value.copy(latency = snapshotLatencyMetrics())
            return
        }
        activeUtteranceId = null
        coordinator.releaseSpeaking(
            releaseAudioFocus = focusController::abandonFocus,
            reason = if (interrupted) "Speech interrupted; idle" else "Speech stopped; idle"
        )
        _uiState.value = _uiState.value.copy(
            playbackState = if (interrupted) SpeechPlaybackState.INTERRUPTED else SpeechPlaybackState.IDLE,
            statusMessage = if (interrupted) "Speech interrupted." else "Stopped.",
            latency = snapshotLatencyMetrics()
        )
    }

    override fun onUtteranceError(utteranceId: String, errorDetail: String) {
        if (utteranceId != activeUtteranceId) return // Drop stale callback!
        activeUtteranceId = null
        benchmarkActive = false
        coordinator.reportError(
            releaseAudioFocus = focusController::abandonFocus,
            detail = errorDetail
        )
        _uiState.value = _uiState.value.copy(
            playbackState = SpeechPlaybackState.ERROR,
            errorMessage = errorDetail,
            statusMessage = "Playback failed.",
            latency = snapshotLatencyMetrics()
        )
    }

    private fun snapshotLatencyMetrics(): SpeechLatencyMetrics = SpeechLatencyMetrics(
        coldInitMs = latencyTracker.coldInitMs,
        lastStartLatencyMs = latencyTracker.lastStartLatencyMs,
        lastCompletionDurationMs = latencyTracker.lastCompletionDurationMs,
        lastStopToCallbackMs = latencyTracker.lastStopToCallbackMs,
        benchmarkRunning = benchmarkActive,
        benchmarkCompletedRuns = latencyTracker.benchmarkSampleCount(),
        benchmarkTotalRuns = config.benchmarkIterations,
        benchmarkMedianStartMs = latencyTracker.benchmarkMedianStartMs(),
        benchmarkP95StartMs = latencyTracker.benchmarkP95StartMs()
    )

    override fun onCleared() {
        benchmarkActive = false
        activeUtteranceId = null
        _uiState.value = _uiState.value.copy(customText = "")
        focusController.abandonFocus()
        engine.setListener(null)
        engine.shutdown()
        coordinator.releaseSpeaking(releaseAudioFocus = {}, reason = "TTS shut down")
        super.onCleared()
    }

    class Factory(
        private val engine: SpeechOutputEngine,
        private val coordinator: AudioCoordinator,
        private val focusController: AudioFocusController,
        private val stopMicrophoneAndClear: () -> Unit
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(SpeechOutputViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return SpeechOutputViewModel(
                engine = engine,
                coordinator = coordinator,
                focusController = focusController,
                stopMicrophoneAndClear = stopMicrophoneAndClear
            ) as T
        }
    }
}
