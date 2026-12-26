package com.nova.assistant.speech.audio

/**
 * Bounded circular in-memory buffer for PCM 16-bit samples.
 *
 * Privacy guarantees:
 * - Never persists samples to disk or logs.
 * - Overwrites oldest samples when full (bounded to [capacitySamples]).
 * - [clear] actively zeroes all stored samples in memory.
 */
class AudioRingBuffer(val capacitySamples: Int) {

    init {
        require(capacitySamples > 0) { "capacitySamples must be positive" }
    }

    private val buffer = ShortArray(capacitySamples)
    private var writeIndex = 0
    private var currentSize = 0
    private var totalWritten = 0L

    @Synchronized
    fun write(samples: ShortArray, count: Int) {
        if (count <= 0) return
        val safeCount = count.coerceAtMost(samples.size)
        var offset = 0
        if (safeCount >= capacitySamples) {
            // Only keep the most recent capacitySamples values.
            offset = safeCount - capacitySamples
            System.arraycopy(samples, offset, buffer, 0, capacitySamples)
            writeIndex = 0
            currentSize = capacitySamples
            totalWritten += safeCount.toLong()
            return
        }

        val firstPart = minOf(safeCount, capacitySamples - writeIndex)
        System.arraycopy(samples, 0, buffer, writeIndex, firstPart)
        val remaining = safeCount - firstPart
        if (remaining > 0) {
            System.arraycopy(samples, firstPart, buffer, 0, remaining)
        }
        writeIndex = (writeIndex + safeCount) % capacitySamples
        currentSize = minOf(capacitySamples, currentSize + safeCount)
        totalWritten += safeCount.toLong()
    }

    @Synchronized
    fun sizeSamples(): Int = currentSize

    @Synchronized
    fun totalSamplesWritten(): Long = totalWritten

    @Synchronized
    fun utilizationFraction(): Float =
        (currentSize.toFloat() / capacitySamples.toFloat()).coerceIn(0f, 1f)

    /**
     * Copies up to [destination].size most recent samples in chronological order
     * (oldest first, newest last) and returns how many samples were copied.
     */
    @Synchronized
    fun copyLatest(destination: ShortArray): Int {
        val count = minOf(currentSize, destination.size)
        if (count == 0) return 0
        val startIndex = (writeIndex - count + capacitySamples) % capacitySamples
        val firstPart = minOf(count, capacitySamples - startIndex)
        System.arraycopy(buffer, startIndex, destination, 0, firstPart)
        val remaining = count - firstPart
        if (remaining > 0) {
            System.arraycopy(buffer, 0, destination, firstPart, remaining)
        }
        return count
    }

    /**
     * Actively wipes all retained audio samples from memory.
     */
    @Synchronized
    fun clear() {
        buffer.fill(0)
        writeIndex = 0
        currentSize = 0
        totalWritten = 0L
    }
}
