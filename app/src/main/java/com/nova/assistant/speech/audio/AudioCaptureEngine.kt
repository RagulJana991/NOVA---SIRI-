package com.nova.assistant.speech.audio

import com.nova.assistant.speech.MicrophoneInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Engine contract for foreground-only microphone capture.
 * Extends [MicrophoneInput] from SpeechContracts.kt to avoid duplicate interfaces.
 *
 * Telemetry streams are split by update frequency so UI components subscribe only
 * to the data they render, avoiding screen-wide recomposition.
 */
interface AudioCaptureEngine : MicrophoneInput {
    val config: AudioCaptureConfig
    val status: StateFlow<CaptureStatus>
    val lastError: StateFlow<AudioSourceError>
    val waveformState: StateFlow<WaveformState>
    val levelMeterState: StateFlow<LevelMeterState>
    val statsState: StateFlow<AudioStatsState>
    val durationSeconds: StateFlow<Long>
    val telemetry: StateFlow<AudioTelemetrySnapshot>

    /**
     * Starts a foreground capture session inside [scope].
     * Returns false if a session is already running or startup is rejected.
     */
    fun start(scope: CoroutineScope): Boolean

    /**
     * Stops any active capture session, releases native audio resources,
     * and clears retained audio buffers.
     */
    fun stop(reason: AudioStopReason)

    /**
     * Immediately zeroes retained in-memory audio buffers and resets UI telemetry.
     */
    fun clearBuffer()

    /**
     * Optional single-owner frame consumer for utterance recording (e.g. Phase 1D.3 Whisper STT).
     * Avoids opening a second [android.media.AudioRecord] instance.
     * Returning false signals that the utterance buffer reached its limit.
     */
    fun setUtteranceFrameConsumer(consumer: ((samples: ShortArray, count: Int) -> Boolean)?) = Unit
}

/**
 * Result of opening a PCM frame source.
 */
sealed class PcmOpenResult {
    data object Ready : PcmOpenResult()
    data class Failed(val error: AudioSourceError, val detail: String) : PcmOpenResult()
}

/**
 * Minimal hardware seam for PCM 16-bit frame reads so the real capture loop,
 * ring buffer, analysis, throttling, and cleanup run identically under JVM tests.
 */
interface PcmFrameSource {
    fun open(config: AudioCaptureConfig, onInterrupted: (String) -> Unit): PcmOpenResult
    fun readFrame(target: ShortArray): Int
    fun close()

    val isClientSilenced: Boolean
        get() = false
}
