package com.nova.assistant.speech.tts

import androidx.compose.runtime.Immutable

enum class UtteranceLanguageGroup(val label: String, val languageTag: String) {
    ENGLISH("English", "en-IN"),
    TAMIL_PILOT("Tamil Pilot", "ta-IN"),
    TANGLISH_PILOT("Tanglish Pilot", "en-IN")
}

@Immutable
data class TestUtterance(
    val id: String,
    val label: String,
    val text: String,
    val group: UtteranceLanguageGroup
)

/**
 * Configuration and bounded parameter limits for offline Android TextToSpeech.
 */
data class SpeechOutputConfig(
    val defaultSpeechRate: Float = DEFAULT_SPEECH_RATE,
    val defaultPitch: Float = DEFAULT_PITCH,
    val initTimeoutMs: Long = 8_000L,
    val maxCustomTextLength: Int = 300,
    val benchmarkIterations: Int = 30
) {
    companion object {
        const val DEFAULT_SPEECH_RATE = 0.95f
        const val MIN_SPEECH_RATE = 0.50f
        const val MAX_SPEECH_RATE = 1.50f

        const val DEFAULT_PITCH = 1.00f
        const val MIN_PITCH = 0.70f
        const val MAX_PITCH = 1.30f

        fun clampRate(rate: Float): Float =
            if (rate.isNaN()) DEFAULT_SPEECH_RATE else rate.coerceIn(MIN_SPEECH_RATE, MAX_SPEECH_RATE)

        fun clampPitch(pitch: Float): Float =
            if (pitch.isNaN()) DEFAULT_PITCH else pitch.coerceIn(MIN_PITCH, MAX_PITCH)

        /**
         * Predefined playback-only test sentences from Phase 1C specification.
         * Never routed into any command parser or phone executor.
         */
        val predefinedUtterances: List<TestUtterance> = listOf(
            TestUtterance(
                id = "en_greeting",
                label = "EN 1 — Greeting",
                text = "Hello Ragul. I am Nova, your personal offline assistant.",
                group = UtteranceLanguageGroup.ENGLISH
            ),
            TestUtterance(
                id = "en_mic",
                label = "EN 2 — Mic check",
                text = "Your microphone is working correctly.",
                group = UtteranceLanguageGroup.ENGLISH
            ),
            TestUtterance(
                id = "en_confirm",
                label = "EN 3 — Confirmation",
                text = "Your message is ready for confirmation.",
                group = UtteranceLanguageGroup.ENGLISH
            ),
            TestUtterance(
                id = "en_parallel",
                label = "EN 4 — Technical",
                text = "Parallel computing performs multiple calculations simultaneously.",
                group = UtteranceLanguageGroup.ENGLISH
            ),
            TestUtterance(
                id = "en_followup",
                label = "EN 5 — Follow-up",
                text = "Would you like me to explain that again?",
                group = UtteranceLanguageGroup.ENGLISH
            ),
            TestUtterance(
                id = "ta_greeting",
                label = "TA 1 — வணக்கம்",
                text = "வணக்கம். நான் நோவா.",
                group = UtteranceLanguageGroup.TAMIL_PILOT
            ),
            TestUtterance(
                id = "ta_help",
                label = "TA 2 — உதவி",
                text = "உங்களுக்கு எப்படி உதவலாம்?",
                group = UtteranceLanguageGroup.TAMIL_PILOT
            ),
            TestUtterance(
                id = "tanglish_greeting",
                label = "Tanglish 1 — Greeting",
                text = "Vanakkam Ragul, naan Nova.",
                group = UtteranceLanguageGroup.TANGLISH_PILOT
            )
        )

        val benchmarkUtterances: List<String> = listOf(
            "Your microphone is working correctly.",
            "Your message is ready for confirmation.",
            "Would you like me to explain that again?"
        )
    }
}
