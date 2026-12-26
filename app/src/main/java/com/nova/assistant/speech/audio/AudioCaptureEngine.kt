package com.nova.assistant.speech.audio

import com.nova.assistant.speech.MicrophoneInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Engine contract for foreground-only microphone capture.
 * Extends [MicrophoneInput] from SpeechContracts.kt to avoid duplicate interfaces.
 */
interface AudioCaptureEngine : MicrophoneInput {
    val config: AudioCaptureConfig
    val status: StateFlow<CaptureStatus>
    val telemetry: StateFlow<AudioTelemetrySnapshot>
    val lastError: StateFlow<AudioSourceError>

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
     * Immediately zeroes retained in-memory audio buffers.
     */
    fun clearBuffer()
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
    /**
     * Opens and starts the underlying audio source.
     * [onInterrupted] may be invoked from a system callback thread when capture is
     * silenced or interrupted by the OS (e.g., privacy toggle or incoming call).
     */
    fun open(config: AudioCaptureConfig, onInterrupted: (String) -> Unit): PcmOpenResult

    /**
     * Reads up to [target].size samples into [target].
     * Returns positive sample count, 0 for transient empty read, or negative error code.
     */
    fun readFrame(target: ShortArray): Int

    /**
     * Stops and releases underlying audio resources. Safe to call multiple times.
     */
    fun close()

    /**
     * Optional hint when a system callback marks the active capture client silenced.
     */
    val isClientSilenced: Boolean
        get() = false
}
