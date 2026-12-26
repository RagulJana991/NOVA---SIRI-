package com.nova.assistant.models

/**
 * Supported and planned offline AI model families for Nova.
 * Only [WHISPER] is enabled in Phase 1D.2.
 */
enum class ModelType(val label: String) {
    WHISPER("Speech Recognition (Whisper)"),
    WAKE_WORD("Wake-Word Detector (planned)"),
    LOCAL_LLM("Local Chat LLM (planned)")
}
