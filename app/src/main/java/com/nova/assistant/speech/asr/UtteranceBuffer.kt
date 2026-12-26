package com.nova.assistant.speech.asr

/**
 * Bounded linear in-memory utterance buffer for offline Whisper STT.
 *
 * Distinct from the 5-second diagnostic [com.nova.assistant.speech.audio.AudioRingBuffer]:
 * - Capacity: 240,000 signed 16-bit samples (15 seconds @ 16 kHz mono).
 * - Preserves the BEGINNING of every utterance — never silently overwrites early samples.
 * - Stops accepting samples once full and sets [isLimitReached] so the UI discloses truncation.
 * - Zeroes retained audio memory on [clear].
 */
class UtteranceBuffer(
    val capacitySamples: Int = MAX_SAMPLES_15_SEC
) {
    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val MAX_DURATION_SECONDS = 15
        const val MAX_SAMPLES_15_SEC = SAMPLE_RATE_HZ * MAX_DURATION_SECONDS // 240,000 samples
    }

    private val lock = Any()
    private val samples = ShortArray(capacitySamples)
    private var writeCount: Int = 0
    private var limitReached: Boolean = false

    /**
     * Appends up to [count] samples starting at offset 0.
     * Returns `true` if all samples fit, or `false` once capacity is reached
     * (partial tail that still fits IS preserved; no earlier samples are overwritten).
     */
    fun append(source: ShortArray, count: Int): Boolean {
        if (count <= 0) return true
        val safeCount = count.coerceAtMost(source.size)
        synchronized(lock) {
            if (writeCount >= capacitySamples) {
                limitReached = true
                return false
            }
            val remaining = capacitySamples - writeCount
            val toCopy = safeCount.coerceAtMost(remaining)
            System.arraycopy(source, 0, samples, writeCount, toCopy)
            writeCount += toCopy
            if (writeCount >= capacitySamples) {
                limitReached = true
            }
            return toCopy == safeCount && !limitReached
        }
    }

    fun sizeSamples(): Int = synchronized(lock) { writeCount }

    fun durationMs(): Long = synchronized(lock) {
        (writeCount.toLong() * 1000L) / SAMPLE_RATE_HZ.toLong()
    }

    fun remainingDurationMs(): Long = synchronized(lock) {
        val remSamples = (capacitySamples - writeCount).coerceAtLeast(0)
        (remSamples.toLong() * 1000L) / SAMPLE_RATE_HZ.toLong()
    }

    fun isLimitReached(): Boolean = synchronized(lock) { limitReached }

    /**
     * Snapshots only the valid [0..sizeSamples) region and optionally clears the internal buffer.
     * Never exposes uninitialized tail elements.
     */
    fun snapshotAndClear(clearAfter: Boolean = true): ShortArray {
        synchronized(lock) {
            val out = ShortArray(writeCount)
            if (writeCount > 0) {
                System.arraycopy(samples, 0, out, 0, writeCount)
            }
            if (clearAfter) {
                clearLocked()
            }
            return out
        }
    }

    fun clear() {
        synchronized(lock) {
            clearLocked()
        }
    }

    private fun clearLocked() {
        samples.fill(0)
        writeCount = 0
        limitReached = false
    }
}
