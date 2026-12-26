package com.nova.assistant.speech.asr

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nova.assistant.core.Clock
import com.nova.assistant.core.SystemClockProvider
import com.nova.assistant.speech.audio.AudioCaptureEngine
import com.nova.assistant.speech.audio.AudioStopReason
import com.nova.assistant.speech.audio.CaptureStatus
import com.nova.assistant.speech.audio.WaveformState
import com.nova.assistant.speech.coordination.AudioCoordinator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates single-owner foreground microphone utterance capture (max 15 s)
 * and offline whisper.cpp transcription.
 *
 * Guarantees:
 * - Reuses the single [AudioCaptureEngine] (never opens a second AudioRecord).
 * - Coordinates with TTS via [AudioCoordinator] (no simultaneous mic + TTS).
 * - Zeroes [UtteranceBuffer] and converted PCM float arrays after use, cancel, error, or lock.
 * - Keeps transcripts only in temporary UI memory; clears on lock/background/Clear button.
 * - Never logs transcripts or audio, never auto-restarts recording, never executes commands.
 */
class SpeechRecognitionViewModel(
    private val audioEngine: AudioCaptureEngine,
    private val audioCoordinator: AudioCoordinator,
    private val nativeBridge: WhisperNativeGateway,
    private val utteranceBuffer: UtteranceBuffer = UtteranceBuffer(),
    private val clock: Clock = SystemClockProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scopeOverride: CoroutineScope? = null
) : ViewModel() {

    private val workScope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    private val sessionGuard = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    private var timerJob: Job? = null
    private var transcriptionJob: Job? = null
    private var progressJob: Job? = null

    @Volatile
    private var cancelRequestedAtMs: Long? = null

    private val _uiState = MutableStateFlow(SpeechRecognitionSessionUiState())
    val uiState: StateFlow<SpeechRecognitionSessionUiState> = _uiState.asStateFlow()

    val waveformState: StateFlow<WaveformState> = audioEngine.waveformState

    fun selectLanguage(language: RecognitionLanguage) {
        if (_uiState.value.isListening || _uiState.value.isTranscribing) return
        _uiState.value = _uiState.value.copy(selectedLanguage = language)
    }

    fun startListening(
        hasMicPermission: Boolean,
        isModelReady: Boolean,
        modelLoadDurationMs: Long? = null
    ): Boolean {
        if (!hasMicPermission) {
            _uiState.value = _uiState.value.copy(
                sessionState = RecognitionSessionState.ERROR,
                errorMessage = "Microphone permission is required. Grant permission to record.",
                statusMessage = "Recording blocked: microphone permission denied."
            )
            return false
        }
        if (!isModelReady || !nativeBridge.isLibraryLoaded() || !nativeBridge.isModelLoaded()) {
            _uiState.value = _uiState.value.copy(
                sessionState = RecognitionSessionState.ERROR,
                errorMessage = "Whisper Base model is not loaded. Import and load ggml-base.bin first.",
                statusMessage = "Model missing or unloaded."
            )
            return false
        }
        if (_uiState.value.isListening || _uiState.value.isTranscribing) {
            return false // Reject duplicate recording/inference requests.
        }
        if (!audioCoordinator.tryAcquireForListening()) {
            _uiState.value = _uiState.value.copy(
                sessionState = RecognitionSessionState.ERROR,
                errorMessage = audioCoordinator.lastEvent.value,
                statusMessage = "Microphone unavailable while TTS is active."
            )
            return false
        }
        if (!sessionGuard.compareAndSet(false, true)) {
            audioCoordinator.releaseListening("Duplicate STT session rejected")
            return false
        }

        val myGen = generation.incrementAndGet()
        utteranceBuffer.clear()
        nativeBridge.clearLastTranscript()
        cancelRequestedAtMs = null

        audioEngine.setUtteranceFrameConsumer { samples, count ->
            val accepted = utteranceBuffer.append(samples, count)
            if (!accepted && generation.get() == myGen) {
                workScope.launch {
                    if (generation.get() == myGen && _uiState.value.isListening) {
                        stopAndTranscribe(autoStoppedAtLimit = true)
                    }
                }
            }
            accepted
        }

        val started = audioEngine.start(workScope)
        if (!started) {
            audioEngine.setUtteranceFrameConsumer(null)
            utteranceBuffer.clear()
            audioCoordinator.releaseListening("Mic start rejected")
            sessionGuard.set(false)
            _uiState.value = _uiState.value.copy(
                sessionState = RecognitionSessionState.ERROR,
                errorMessage = "Microphone engine is already busy or unavailable.",
                statusMessage = "Failed to start microphone."
            )
            return false
        }

        _uiState.value = _uiState.value.copy(
            sessionState = RecognitionSessionState.LISTENING,
            transcriptText = "",
            detectedLanguage = "",
            maxNoSpeechProb = null,
            segmentCount = 0,
            recordingDurationMs = 0L,
            remainingDurationMs = UtteranceBuffer.MAX_DURATION_SECONDS * 1000L,
            wasTruncatedAtLimit = false,
            inferenceProgressPercent = null,
            metrics = TranscriptionMetrics(modelLoadDurationMs = modelLoadDurationMs),
            statusMessage = "Listening (max ${UtteranceBuffer.MAX_DURATION_SECONDS}s). Tap Stop and Transcribe when done.",
            errorMessage = null
        )

        startRecordingTimer(myGen)
        return true
    }

    private fun startRecordingTimer(myGen: Long) {
        timerJob?.cancel()
        timerJob = workScope.launch {
            while (generation.get() == myGen && _uiState.value.isListening) {
                delay(100L)
                val status = audioEngine.status.value
                if (status == CaptureStatus.INTERRUPTED || status == CaptureStatus.ERROR) {
                    handleCaptureInterrupted(myGen, "Recording interrupted by system.")
                    return@launch
                }
                _uiState.value = _uiState.value.copy(
                    recordingDurationMs = utteranceBuffer.durationMs(),
                    remainingDurationMs = utteranceBuffer.remainingDurationMs()
                )
                if (utteranceBuffer.isLimitReached()) {
                    stopAndTranscribe(autoStoppedAtLimit = true)
                    return@launch
                }
            }
        }
    }

    fun stopAndTranscribe(autoStoppedAtLimit: Boolean = false): Boolean {
        if (!_uiState.value.isListening) return false
        val myGen = generation.get()
        timerJob?.cancel()
        timerJob = null

        val wasLimitReached = autoStoppedAtLimit || utteranceBuffer.isLimitReached()
        audioEngine.setUtteranceFrameConsumer(null)
        audioEngine.stop(AudioStopReason.USER_STOP)
        audioCoordinator.releaseListening("Mic stopped for offline transcription")

        val endOfRecordingMs = clock.currentTimeMillis()
        val pcm16 = utteranceBuffer.snapshotAndClear(clearAfter = true)
        val audioDurationMs = (pcm16.size.toLong() * 1000L) / UtteranceBuffer.SAMPLE_RATE_HZ.toLong()

        if (pcm16.isEmpty()) {
            finishSession(
                myGen = myGen,
                state = RecognitionSessionState.NO_SPEECH,
                message = "No audio captured. Tap Start Listening to retry.",
                metrics = _uiState.value.metrics.copy(audioDurationMs = 0L)
            )
            return false
        }

        if (pcm16.size < PcmConverter.MIN_UTTERANCE_SAMPLES) {
            pcm16.fill(0)
            finishSession(
                myGen = myGen,
                state = RecognitionSessionState.NO_SPEECH,
                message = "Recording too short (< 0.3s). Speak clearly and retry.",
                metrics = _uiState.value.metrics.copy(audioDurationMs = audioDurationMs)
            )
            return false
        }

        if (!nativeBridge.isLibraryLoaded() || !nativeBridge.isModelLoaded()) {
            pcm16.fill(0)
            finishSession(
                myGen = myGen,
                state = RecognitionSessionState.ERROR,
                message = "Whisper model was unloaded before transcription.",
                error = "Whisper model is not loaded."
            )
            return false
        }

        val lang = _uiState.value.selectedLanguage
        _uiState.value = _uiState.value.copy(
            sessionState = RecognitionSessionState.PROCESSING,
            recordingDurationMs = audioDurationMs,
            remainingDurationMs = (UtteranceBuffer.MAX_DURATION_SECONDS * 1000L - audioDurationMs).coerceAtLeast(0L),
            wasTruncatedAtLimit = wasLimitReached,
            inferenceProgressPercent = null,
            statusMessage = if (wasLimitReached) {
                "15s limit reached (truncated). Converting audio..."
            } else {
                "Converting audio to float PCM..."
            },
            errorMessage = null
        )

        transcriptionJob = workScope.launch {
            val outcome = withContext(ioDispatcher) {
                val prepStart = clock.currentTimeMillis()
                val floatPcm = FloatArray(pcm16.size)
                val summary = PcmConverter.convertInto(pcm16, pcm16.size, floatPcm)
                pcm16.fill(0) // Zero raw PCM16 copy immediately.
                val prepMs = (clock.currentTimeMillis() - prepStart).coerceAtLeast(0L)

                if (summary.isLikelySilence) {
                    floatPcm.fill(0f)
                    return@withContext TranscribeOutcome(
                        code = WhisperNativeBridge.TRANSCRIBE_NO_SPEECH,
                        preprocessMs = prepMs,
                        audioDurationMs = audioDurationMs,
                        wasLimitReached = wasLimitReached,
                        reason = "Silence or very low audio energy detected."
                    )
                }

                if (generation.get() != myGen) {
                    floatPcm.fill(0f)
                    return@withContext TranscribeOutcome(
                        code = WhisperNativeBridge.TRANSCRIBE_CANCELLED,
                        preprocessMs = prepMs,
                        audioDurationMs = audioDurationMs,
                        wasLimitReached = wasLimitReached
                    )
                }

                // Transition to TRANSCRIBING right before native whisper_full().
                _uiState.value = _uiState.value.copy(
                    sessionState = RecognitionSessionState.TRANSCRIBING,
                    statusMessage = if (wasLimitReached) {
                        "15s limit reached (partial utterance). Transcribing locally..."
                    } else {
                        "Transcribing locally with Whisper Base (${lang.label})..."
                    }
                )
                startProgressPolling(myGen)

                val code = nativeBridge.transcribe(floatPcm, floatPcm.size, lang.whisperCode)
                floatPcm.fill(0f) // Zero float PCM immediately after inference.
                stopProgressPolling()

                val infMs = nativeBridge.getLastInferenceDurationMs()
                val text = if (code == WhisperNativeBridge.TRANSCRIBE_SUCCESS) {
                    nativeBridge.getLastTranscriptText()
                } else {
                    ""
                }
                val detected = nativeBridge.getLastDetectedLanguage()
                val segCount = nativeBridge.getLastSegmentCount()
                val noSpeech = nativeBridge.getLastMaxNoSpeechProb()
                val err = if (code == WhisperNativeBridge.TRANSCRIBE_ERROR) {
                    nativeBridge.getLastError()
                } else {
                    null
                }

                TranscribeOutcome(
                    code = code,
                    text = text,
                    detectedLanguage = detected,
                    segmentCount = segCount,
                    maxNoSpeechProb = noSpeech,
                    preprocessMs = prepMs,
                    inferenceMs = infMs,
                    audioDurationMs = audioDurationMs,
                    wasLimitReached = wasLimitReached,
                    reason = err
                )
            }

            if (generation.get() != myGen) return@launch
            stopProgressPolling()
            val totalLatencyMs = (clock.currentTimeMillis() - endOfRecordingMs).coerceAtLeast(0L)
            val cancelMs = cancelRequestedAtMs?.let { (clock.currentTimeMillis() - it).coerceAtLeast(0L) }
            cancelRequestedAtMs = null
            sessionGuard.set(false)

            val prevLoadMs = _uiState.value.metrics.modelLoadDurationMs
            val rtf = TranscriptionMetrics.computeRtf(outcome.inferenceMs, outcome.audioDurationMs)
            val metrics = TranscriptionMetrics(
                audioDurationMs = outcome.audioDurationMs,
                modelLoadDurationMs = prevLoadMs,
                preprocessDurationMs = outcome.preprocessMs,
                inferenceDurationMs = outcome.inferenceMs,
                totalLatencyMs = totalLatencyMs,
                cancelLatencyMs = if (outcome.code == WhisperNativeBridge.TRANSCRIBE_CANCELLED) cancelMs else null,
                realTimeFactor = rtf
            )

            when (outcome.code) {
                WhisperNativeBridge.TRANSCRIBE_SUCCESS -> {
                    _uiState.value = _uiState.value.copy(
                        sessionState = RecognitionSessionState.COMPLETED,
                        transcriptText = outcome.text,
                        detectedLanguage = outcome.detectedLanguage,
                        segmentCount = outcome.segmentCount,
                        maxNoSpeechProb = outcome.maxNoSpeechProb,
                        inferenceProgressPercent = null,
                        wasTruncatedAtLimit = outcome.wasLimitReached,
                        metrics = metrics,
                        errorMessage = null,
                        statusMessage = if (outcome.wasLimitReached) {
                            "Partial transcript (stopped at 15s limit; do not treat as complete command)."
                        } else {
                            "Offline transcription complete (display only — no commands executed)."
                        }
                    )
                }

                WhisperNativeBridge.TRANSCRIBE_NO_SPEECH -> {
                    _uiState.value = _uiState.value.copy(
                        sessionState = RecognitionSessionState.NO_SPEECH,
                        transcriptText = "",
                        detectedLanguage = outcome.detectedLanguage,
                        segmentCount = outcome.segmentCount,
                        maxNoSpeechProb = outcome.maxNoSpeechProb,
                        inferenceProgressPercent = null,
                        metrics = metrics,
                        errorMessage = null,
                        statusMessage = outcome.reason ?: "No speech detected. Please speak clearly and retry."
                    )
                }

                WhisperNativeBridge.TRANSCRIBE_CANCELLED -> {
                    nativeBridge.clearLastTranscript()
                    _uiState.value = _uiState.value.copy(
                        sessionState = RecognitionSessionState.CANCELLED,
                        transcriptText = "",
                        inferenceProgressPercent = null,
                        metrics = metrics,
                        errorMessage = null,
                        statusMessage = "Transcription cancelled."
                    )
                }

                else -> {
                    nativeBridge.clearLastTranscript()
                    _uiState.value = _uiState.value.copy(
                        sessionState = RecognitionSessionState.ERROR,
                        transcriptText = "",
                        inferenceProgressPercent = null,
                        metrics = metrics,
                        errorMessage = outcome.reason ?: "Native inference failed.",
                        statusMessage = "Transcription error."
                    )
                }
            }
        }
        return true
    }

    private fun startProgressPolling(myGen: Long) {
        stopProgressPolling()
        progressJob = workScope.launch {
            while (generation.get() == myGen && _uiState.value.isTranscribing) {
                delay(200L)
                val p = nativeBridge.getInferenceProgress()
                if (p in 0..100 && generation.get() == myGen) {
                    _uiState.value = _uiState.value.copy(inferenceProgressPercent = p)
                }
            }
        }
    }

    private fun stopProgressPolling() {
        progressJob?.cancel()
        progressJob = null
    }

    fun cancel(reason: String = "Cancelled by user.") {
        val current = _uiState.value
        if (!current.isListening && !current.isTranscribing) return

        val myGen = generation.incrementAndGet()
        timerJob?.cancel()
        timerJob = null
        stopProgressPolling()

        if (current.isListening) {
            audioEngine.setUtteranceFrameConsumer(null)
            audioEngine.stop(AudioStopReason.USER_CANCEL)
            audioCoordinator.releaseListening("STT cancelled by user")
            utteranceBuffer.clear()
            sessionGuard.set(false)
            _uiState.value = current.copy(
                sessionState = RecognitionSessionState.CANCELLED,
                transcriptText = "",
                recordingDurationMs = 0L,
                remainingDurationMs = UtteranceBuffer.MAX_DURATION_SECONDS * 1000L,
                inferenceProgressPercent = null,
                statusMessage = reason,
                errorMessage = null
            )
        } else {
            cancelRequestedAtMs = clock.currentTimeMillis()
            nativeBridge.requestCancel()
            transcriptionJob?.cancel()
            transcriptionJob = null
            utteranceBuffer.clear()
            nativeBridge.clearLastTranscript()
            sessionGuard.set(false)
            val cancelMs = cancelRequestedAtMs?.let { (clock.currentTimeMillis() - it).coerceAtLeast(0L) }
            cancelRequestedAtMs = null
            _uiState.value = current.copy(
                sessionState = RecognitionSessionState.CANCELLED,
                transcriptText = "",
                inferenceProgressPercent = null,
                metrics = current.metrics.copy(cancelLatencyMs = cancelMs),
                statusMessage = reason,
                errorMessage = null
            )
        }
        // Check unused variable guard; myGen used to invalidate any in-flight coroutine.
        if (myGen < 0L) Unit
    }

    fun clearTranscript() {
        nativeBridge.clearLastTranscript()
        _uiState.value = _uiState.value.copy(
            transcriptText = "",
            detectedLanguage = "",
            segmentCount = 0,
            maxNoSpeechProb = null,
            wasTruncatedAtLimit = false,
            errorMessage = null,
            statusMessage = "Transcript cleared."
        )
    }

    /**
     * Stops active recording/inference, zeroes audio buffers, and clears private transcript UI
     * whenever the device locks or the app leaves the foreground.
     */
    fun onLockOrBackground() {
        val current = _uiState.value
        if (current.isListening || current.isTranscribing) {
            cancel("Stopped and cleared (app backgrounded or screen locked).")
        } else {
            utteranceBuffer.clear()
            if (current.transcriptText.isNotEmpty()) {
                clearTranscript()
            }
        }
    }

    private fun handleCaptureInterrupted(myGen: Long, message: String) {
        if (generation.get() != myGen) return
        generation.incrementAndGet()
        timerJob?.cancel()
        timerJob = null
        audioEngine.setUtteranceFrameConsumer(null)
        audioEngine.stop(AudioStopReason.SYSTEM_INTERRUPTED)
        audioCoordinator.releaseListening("STT interrupted")
        utteranceBuffer.clear()
        sessionGuard.set(false)
        _uiState.value = _uiState.value.copy(
            sessionState = RecognitionSessionState.ERROR,
            transcriptText = "",
            errorMessage = message,
            statusMessage = message
        )
    }

    private fun finishSession(
        myGen: Long,
        state: RecognitionSessionState,
        message: String,
        error: String? = null,
        metrics: TranscriptionMetrics = _uiState.value.metrics
    ) {
        if (generation.get() != myGen) return
        sessionGuard.set(false)
        _uiState.value = _uiState.value.copy(
            sessionState = state,
            transcriptText = "",
            inferenceProgressPercent = null,
            metrics = metrics,
            statusMessage = message,
            errorMessage = error
        )
    }

    override fun onCleared() {
        onLockOrBackground()
        super.onCleared()
    }

    private data class TranscribeOutcome(
        val code: Int,
        val text: String = "",
        val detectedLanguage: String = "",
        val segmentCount: Int = 0,
        val maxNoSpeechProb: Float = 0f,
        val preprocessMs: Long? = null,
        val inferenceMs: Long? = null,
        val audioDurationMs: Long = 0L,
        val wasLimitReached: Boolean = false,
        val reason: String? = null
    )

    class Factory(
        private val audioEngine: AudioCaptureEngine,
        private val audioCoordinator: AudioCoordinator,
        private val nativeBridge: WhisperNativeGateway
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(SpeechRecognitionViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return SpeechRecognitionViewModel(
                audioEngine = audioEngine,
                audioCoordinator = audioCoordinator,
                nativeBridge = nativeBridge
            ) as T
        }
    }
}
