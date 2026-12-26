package com.nova.assistant.speech.coordination

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Explicit ownership state preventing simultaneous microphone capture and TTS playback.
 */
enum class AudioOwnershipState(val label: String) {
    IDLE("Idle"),
    LISTENING("Listening (Mic Active)"),
    SPEAKING("Speaking (TTS Active)"),
    STOPPING("Stopping"),
    INTERRUPTED("Interrupted"),
    ERROR("Error")
}

/**
 * Thread-safe, plain-Kotlin mutual exclusion coordinator for microphone capture
 * and offline speech playback.
 *
 * Guarantees:
 * - Never allows simultaneous [AudioOwnershipState.LISTENING] and [AudioOwnershipState.SPEAKING].
 * - Before speaking, stops active microphone capture and clears retained audio buffers.
 * - Requests transient audio focus before playback and releases it on stop/done/error.
 * - Never automatically restarts microphone capture after playback ends.
 */
class AudioCoordinator {

    private val lock = Any()

    private val _ownershipState = MutableStateFlow(AudioOwnershipState.IDLE)
    val ownershipState: StateFlow<AudioOwnershipState> = _ownershipState.asStateFlow()

    private val _lastEvent = MutableStateFlow("Audio idle")
    val lastEvent: StateFlow<String> = _lastEvent.asStateFlow()

    /**
     * Attempts to claim microphone ownership. Rejected if TTS is active or stopping.
     */
    fun tryAcquireForListening(): Boolean {
        synchronized(lock) {
            val current = _ownershipState.value
            if (current == AudioOwnershipState.SPEAKING || current == AudioOwnershipState.STOPPING) {
                _lastEvent.value = "Mic blocked while $current"
                return false
            }
            _ownershipState.value = AudioOwnershipState.LISTENING
            _lastEvent.value = "Mic owns audio"
            return true
        }
    }

    /**
     * Releases microphone ownership back to IDLE.
     */
    fun releaseListening(reason: String = "Mic released") {
        synchronized(lock) {
            if (_ownershipState.value == AudioOwnershipState.LISTENING ||
                _ownershipState.value == AudioOwnershipState.STOPPING
            ) {
                _ownershipState.value = AudioOwnershipState.IDLE
                _lastEvent.value = reason
            }
        }
    }

    /**
     * Prepares audio pipeline for offline TTS playback:
     * 1. Stops any active mic capture and wipes its ring buffer.
     * 2. Requests transient audio focus.
     * 3. Moves ownership to [AudioOwnershipState.SPEAKING] only if focus is granted.
     */
    fun tryAcquireForSpeaking(
        stopMicAndClearBuffers: () -> Unit,
        requestAudioFocus: () -> Boolean
    ): Boolean {
        val wasListening: Boolean
        synchronized(lock) {
            val current = _ownershipState.value
            if (current == AudioOwnershipState.SPEAKING) {
                _lastEvent.value = "Duplicate speak rejected while already speaking"
                return false
            }
            wasListening = current == AudioOwnershipState.LISTENING
            _ownershipState.value = AudioOwnershipState.STOPPING
        }

        // Always stop mic & wipe retained audio buffers before speaking (defensive even if IDLE).
        try {
            stopMicAndClearBuffers()
        } catch (_: Throwable) {
            synchronized(lock) {
                _ownershipState.value = AudioOwnershipState.ERROR
                _lastEvent.value = "Failed to stop microphone before speaking"
            }
            return false
        }

        val focusGranted = try {
            requestAudioFocus()
        } catch (_: Throwable) {
            false
        }

        synchronized(lock) {
            if (!focusGranted) {
                _ownershipState.value = AudioOwnershipState.ERROR
                _lastEvent.value = "Audio focus rejected; playback cancelled"
                return false
            }
            _ownershipState.value = AudioOwnershipState.SPEAKING
            _lastEvent.value = if (wasListening) {
                "Mic stopped & buffer cleared; TTS owns audio"
            } else {
                "TTS owns audio (focus granted)"
            }
            return true
        }
    }

    /**
     * Completes TTS playback, releases audio focus, and returns to IDLE.
     * Never restarts microphone capture.
     */
    fun releaseSpeaking(releaseAudioFocus: () -> Unit, reason: String = "Speech complete; idle") {
        try {
            releaseAudioFocus()
        } catch (_: Throwable) {
            // Safe cleanup.
        }
        synchronized(lock) {
            if (_ownershipState.value == AudioOwnershipState.SPEAKING ||
                _ownershipState.value == AudioOwnershipState.STOPPING ||
                _ownershipState.value == AudioOwnershipState.INTERRUPTED
            ) {
                _ownershipState.value = AudioOwnershipState.IDLE
                _lastEvent.value = reason
            }
        }
    }

    /**
     * Marks audio interrupted (incoming call, focus loss, headset disconnect),
     * releases focus, and returns cleanly to IDLE without auto-restarting mic.
     */
    fun handleInterruption(
        releaseAudioFocus: () -> Unit,
        reason: String = "Audio interrupted"
    ) {
        synchronized(lock) {
            _ownershipState.value = AudioOwnershipState.INTERRUPTED
            _lastEvent.value = reason
        }
        try {
            releaseAudioFocus()
        } catch (_: Throwable) {
            // Safe cleanup.
        }
        synchronized(lock) {
            _ownershipState.value = AudioOwnershipState.IDLE
            _lastEvent.value = "$reason; returned to idle"
        }
    }

    /**
     * Reports a TTS error and releases audio focus safely.
     */
    fun reportError(releaseAudioFocus: () -> Unit, detail: String) {
        try {
            releaseAudioFocus()
        } catch (_: Throwable) {
            // Safe cleanup.
        }
        synchronized(lock) {
            _ownershipState.value = AudioOwnershipState.ERROR
            _lastEvent.value = detail
        }
    }

    fun resetToIdle() {
        synchronized(lock) {
            _ownershipState.value = AudioOwnershipState.IDLE
            _lastEvent.value = "Audio idle"
        }
    }
}
