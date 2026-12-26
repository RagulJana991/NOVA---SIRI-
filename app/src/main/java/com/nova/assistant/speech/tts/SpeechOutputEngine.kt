package com.nova.assistant.speech.tts

import com.nova.assistant.speech.SpeechOutput
import kotlinx.coroutines.flow.StateFlow

interface SpeechCallbackListener {
    fun onInitialized(success: Boolean, engineName: String, voices: List<VoiceDescriptor>, error: String? = null)
    fun onInitTimeout()
    fun onUtteranceStarted(utteranceId: String)
    fun onUtteranceCompleted(utteranceId: String)
    fun onUtteranceStopped(utteranceId: String, interrupted: Boolean)
    fun onUtteranceError(utteranceId: String, errorDetail: String)
}

/**
 * Abstraction for transient audio focus & noisy-output interruption handling.
 * Avoids any dependency on READ_PHONE_STATE or Bluetooth permissions.
 */
interface AudioFocusController {
    fun requestTransientFocus(onFocusLostOrInterrupted: (String) -> Unit): Boolean
    fun abandonFocus()
}

/**
 * Contract for offline-capable local TextToSpeech engine.
 * Extends [SpeechOutput] from SpeechContracts.kt to avoid duplicate interfaces.
 */
interface SpeechOutputEngine : SpeechOutput {
    val initState: StateFlow<TtsInitState>
    val engineName: StateFlow<String>
    val installedVoices: StateFlow<List<VoiceDescriptor>>

    fun setListener(listener: SpeechCallbackListener?)
    fun initialize(timeoutMs: Long)
    fun applyVoice(voice: VoiceDescriptor): Boolean
    fun applySpeechRate(rate: Float): Boolean
    fun applyPitch(pitch: Float): Boolean
    fun speak(text: String, utteranceId: String): Boolean
    fun stop()
    fun shutdown()
}
