package com.nova.assistant.speech.tts

import androidx.compose.runtime.Immutable
import com.nova.assistant.speech.coordination.AudioOwnershipState

enum class TtsInitState(val label: String) {
    NOT_INITIALIZED("Not initialized"),
    INITIALIZING("Initializing..."),
    READY("Ready"),
    TIMEOUT("Timed out"),
    ERROR("Error"),
    UNAVAILABLE("Unavailable"),
    SHUT_DOWN("Shut down")
}

enum class SpeechPlaybackState(val label: String) {
    IDLE("Idle"),
    PREPARING("Preparing"),
    SPEAKING("Speaking"),
    STOPPING("Stopping"),
    INTERRUPTED("Interrupted"),
    ERROR("Error")
}

enum class AirplaneModeVerification(val label: String) {
    NOT_VERIFIED("Not verified"),
    VERIFIED_OFFLINE("Verified offline (manual)"),
    FAILED("Failed offline")
}

@Immutable
data class SpeechLatencyMetrics(
    val coldInitMs: Long? = null,
    val lastStartLatencyMs: Long? = null,
    val lastCompletionDurationMs: Long? = null,
    val lastStopToCallbackMs: Long? = null,
    val benchmarkRunning: Boolean = false,
    val benchmarkCompletedRuns: Int = 0,
    val benchmarkTotalRuns: Int = 30,
    val benchmarkMedianStartMs: Long? = null,
    val benchmarkP95StartMs: Long? = null
)

@Immutable
data class SpeechOutputUiState(
    val engineName: String = "Unavailable",
    val initState: TtsInitState = TtsInitState.NOT_INITIALIZED,
    val playbackState: SpeechPlaybackState = SpeechPlaybackState.IDLE,
    val audioOwnershipState: AudioOwnershipState = AudioOwnershipState.IDLE,
    val coordinationDetail: String = "Audio idle",
    val offlineVoices: List<VoiceDescriptor> = emptyList(),
    val selectedVoice: VoiceDescriptor? = null,
    val rejectedNetworkVoiceCount: Int = 0,
    val missingDataVoiceCount: Int = 0,
    val hasOfflineIndianEnglish: Boolean = false,
    val hasOfflineEnglish: Boolean = false,
    val hasOfflineTamil: Boolean = false,
    val airplaneModeVerification: AirplaneModeVerification = AirplaneModeVerification.NOT_VERIFIED,
    val speechRate: Float = SpeechOutputConfig.DEFAULT_SPEECH_RATE,
    val pitch: Float = SpeechOutputConfig.DEFAULT_PITCH,
    val selectedUtteranceId: String = SpeechOutputConfig.predefinedUtterances.first().id,
    val customText: String = "",
    val latency: SpeechLatencyMetrics = SpeechLatencyMetrics(),
    val setupInstructions: String? = null,
    val statusMessage: String = "Tap Initialize or Speak to start offline TTS.",
    val errorMessage: String? = null
) {
    val isSpeaking: Boolean
        get() = playbackState == SpeechPlaybackState.SPEAKING ||
            playbackState == SpeechPlaybackState.PREPARING

    val selectedLanguageLabel: String
        get() = selectedVoice?.languageTag ?: "Unavailable"

    val offlineEligibilityLabel: String
        get() = selectedVoice?.eligibilityLabel ?: "Text-only (no offline voice)"
}
