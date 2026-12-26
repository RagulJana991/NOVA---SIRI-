package com.nova.assistant.speech

import com.nova.assistant.core.EngineStatus

/**
 * Contracts reserved for Phase 1+ local speech components.
 * [MicrophoneInput] is extended by [com.nova.assistant.speech.audio.AudioCaptureEngine].
 * No wake word, STT, or TTS implementation exists in Phase 1B.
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
