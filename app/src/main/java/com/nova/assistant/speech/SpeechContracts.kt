package com.nova.assistant.speech

import com.nova.assistant.core.EngineStatus

/**
 * Contracts reserved for Phase 1+ local speech components.
 * No microphone capture, wake word, STT, or TTS implementation exists in Phase 1A.
 */
interface WakeDetector {
    val status: EngineStatus
}

interface MicrophoneInput {
    val isAvailable: Boolean
}

interface SpeechRecognizer {
    val status: EngineStatus
}

interface SpeechOutput {
    val status: EngineStatus
}
