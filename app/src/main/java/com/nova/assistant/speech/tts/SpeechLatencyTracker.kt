package com.nova.assistant.speech.tts

import com.nova.assistant.core.Clock
import com.nova.assistant.core.SystemClockProvider

/**
 * Tracks TTS initialization, callback startup, completion, and stop latencies.
 *
 * NOTE: request-to-onStart measures Android UtteranceProgressListener callback timing,
 * which is distinct from independently measured acoustic/audible speaker onset.
 */
class SpeechLatencyTracker(
    private val clock: Clock = SystemClockProvider
) {
    private val lock = Any()
    private val warmStartLatenciesMs = ArrayList<Long>()

    private var initRequestedMs: Long? = null
    private var speakRequestedMs: Long? = null
    private var speakStartedMs: Long? = null
    private var stopRequestedMs: Long? = null

    var coldInitMs: Long? = null
        private set

    var lastStartLatencyMs: Long? = null
        private set

    var lastCompletionDurationMs: Long? = null
        private set

    var lastStopToCallbackMs: Long? = null
        private set

    fun onInitRequested() {
        synchronized(lock) {
            initRequestedMs = clock.currentTimeMillis()
        }
    }

    fun onInitCompleted() {
        synchronized(lock) {
            val start = initRequestedMs ?: return
            coldInitMs = (clock.currentTimeMillis() - start).coerceAtLeast(0L)
            initRequestedMs = null
        }
    }

    fun onSpeakRequested() {
        synchronized(lock) {
            val now = clock.currentTimeMillis()
            speakRequestedMs = now
            speakStartedMs = null
            stopRequestedMs = null
        }
    }

    fun onUtteranceStarted(recordInBenchmark: Boolean = false) {
        synchronized(lock) {
            val now = clock.currentTimeMillis()
            speakStartedMs = now
            val requested = speakRequestedMs
            if (requested != null) {
                val latency = (now - requested).coerceAtLeast(0L)
                lastStartLatencyMs = latency
                if (recordInBenchmark) {
                    warmStartLatenciesMs.add(latency)
                }
            }
        }
    }

    fun onUtteranceCompleted() {
        synchronized(lock) {
            val now = clock.currentTimeMillis()
            val start = speakStartedMs ?: speakRequestedMs
            if (start != null) {
                lastCompletionDurationMs = (now - start).coerceAtLeast(0L)
            }
            speakRequestedMs = null
            speakStartedMs = null
        }
    }

    fun onStopRequested() {
        synchronized(lock) {
            stopRequestedMs = clock.currentTimeMillis()
        }
    }

    fun onStopCallbackReceived() {
        synchronized(lock) {
            val start = stopRequestedMs ?: return
            lastStopToCallbackMs = (clock.currentTimeMillis() - start).coerceAtLeast(0L)
            stopRequestedMs = null
        }
    }

    fun clearBenchmark() {
        synchronized(lock) {
            warmStartLatenciesMs.clear()
        }
    }

    fun benchmarkSampleCount(): Int = synchronized(lock) { warmStartLatenciesMs.size }

    fun benchmarkMedianStartMs(): Long? = synchronized(lock) {
        if (warmStartLatenciesMs.isEmpty()) return null
        val sorted = warmStartLatenciesMs.sorted()
        sorted[sorted.size / 2]
    }

    fun benchmarkP95StartMs(): Long? = synchronized(lock) {
        if (warmStartLatenciesMs.isEmpty()) return null
        val sorted = warmStartLatenciesMs.sorted()
        val idx = ((sorted.size * 0.95).toInt()).coerceIn(0, sorted.lastIndex)
        sorted[idx]
    }
}
