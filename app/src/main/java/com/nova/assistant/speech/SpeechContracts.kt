package com.nova.assistant.speech

import com.nova.assistant.core.EngineStatus

/**
 * Contracts reserved for local speech components.
 * - [MicrophoneInput] is extended by [com.nova.assistant.speech.audio.AudioCaptureEngine].
 * - [SpeechRecognizer] is implemented by [com.nova.assistant.speech.asr.WhisperSpeechRecognizer]
 *   (Phase 1D.1 native foundation only; no model import or transcription yet).
 * - [SpeechOutput] is extended by [com.nova.assistant.speech.tts.SpeechOutputEngine].
 * No wake word detector exists yet.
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
