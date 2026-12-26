package com.nova.assistant.speech.asr

import androidx.compose.runtime.Immutable

enum class RecognitionLanguage(val label: String, val whisperCode: String) {
    ENGLISH("English", "en"),
    TAMIL("Tamil (Experimental)", "ta"),
    AUTO("Auto Detect (Experimental)", "auto")
}

enum class RecognitionSessionState(val label: String) {
    IDLE("Idle"),
    MODEL_LOADING("Model loading"),
    READY("Ready"),
    LISTENING("Listening"),
    PROCESSING("Processing"),
    TRANSCRIBING("Transcribing"),
    COMPLETED("Completed"),
    NO_SPEECH("No speech detected"),
    CANCELLED("Cancelled"),
    ERROR("Error")
}

@Immutable
data class TranscriptionRequest(
    val language: RecognitionLanguage,
    val sampleCount: Int,
    val audioDurationMs: Long,
    val wasLimitReached: Boolean
)

@Immutable
data class TranscriptionResult(
    val text: String = "",
    val detectedLanguage: String = "",
    val segmentCount: Int = 0,
    val maxNoSpeechProb: Float = 0f,
    val wasTruncatedAtLimit: Boolean = false
)

@Immutable
data class TranscriptionMetrics(
    val audioDurationMs: Long? = null,
    val modelLoadDurationMs: Long? = null,
    val preprocessDurationMs: Long? = null,
    val inferenceDurationMs: Long? = null,
    val totalLatencyMs: Long? = null,
    val cancelLatencyMs: Long? = null,
    val realTimeFactor: Double? = null
) {
    companion object {
        fun computeRtf(inferenceDurationMs: Long?, audioDurationMs: Long?): Double? {
            if (inferenceDurationMs == null || audioDurationMs == null || audioDurationMs <= 0L) {
                return null
            }
            return inferenceDurationMs.toDouble() / audioDurationMs.toDouble()
        }
    }
}

@Immutable
data class SpeechRecognitionSessionUiState(
    val sessionState: RecognitionSessionState = RecognitionSessionState.IDLE,
    val selectedLanguage: RecognitionLanguage = RecognitionLanguage.ENGLISH,
    val transcriptText: String = "",
    val detectedLanguage: String = "",
    val maxNoSpeechProb: Float? = null,
    val segmentCount: Int = 0,
    val recordingDurationMs: Long = 0L,
    val remainingDurationMs: Long = UtteranceBuffer.MAX_DURATION_SECONDS * 1000L,
    val wasTruncatedAtLimit: Boolean = false,
    val inferenceProgressPercent: Int? = null,
    val metrics: TranscriptionMetrics = TranscriptionMetrics(),
    val statusMessage: String = "Load Whisper Base Multilingual, then tap Start Listening.",
    val errorMessage: String? = null
) {
    val isListening: Boolean
        get() = sessionState == RecognitionSessionState.LISTENING

    val isTranscribing: Boolean
        get() = sessionState == RecognitionSessionState.PROCESSING ||
            sessionState == RecognitionSessionState.TRANSCRIBING

    val canStartListening: Boolean
        get() = !isListening && !isTranscribing && sessionState != RecognitionSessionState.MODEL_LOADING

    val canStopAndTranscribe: Boolean
        get() = isListening

    val canCancel: Boolean
        get() = isListening || isTranscribing
}
