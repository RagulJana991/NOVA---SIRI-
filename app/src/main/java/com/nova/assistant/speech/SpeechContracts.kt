package com.nova.assistant.speech

import com.nova.assistant.core.EngineStatus

/**
 * Contracts reserved for local speech components.
 * - [MicrophoneInput] is extended by [com.nova.assistant.speech.audio.AudioCaptureEngine].
 * - [SpeechOutput] is extended by [com.nova.assistant.speech.tts.SpeechOutputEngine].
 * No wake word or STT implementation exists in Phase 1C.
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
