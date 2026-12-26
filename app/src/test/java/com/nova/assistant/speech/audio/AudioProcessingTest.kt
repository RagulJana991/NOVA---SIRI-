package com.nova.assistant.speech.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioProcessingTest {

    @Test
    fun configBaseline_matchesRequiredParameters() {
        val config = AudioCaptureConfig()
        assertEquals(16_000, config.sampleRateHz)
        assertEquals(1, config.channelCount)
        assertEquals("MONO", config.channelLabel)
        assertEquals("PCM 16-bit", config.encodingLabel)
        assertEquals(20, config.frameDurationMs)
        assertEquals(320, config.samplesPerFrame)
        assertEquals(640, config.bytesPerFrame)
        assertEquals(80_000, config.ringBufferCapacitySamples)
    }

    @Test
    fun zeroAmplitudeSamples_handledSafelyWithoutNaNOrInfinity() {
        val zeros = ShortArray(320) { 0 }
        val metrics = AudioLevelCalculator.analyze(zeros)

        assertEquals(0.0, metrics.rms, 0.0)
        assertEquals(0.0, metrics.peak, 0.0)
        assertEquals(0f, metrics.normalizedAmplitude, 0f)
        assertEquals(AudioFrameMetrics.SILENCE_FLOOR_DBFS, metrics.dbfs, 0.0001)
        assertFalse(metrics.dbfs.isNaN())
        assertFalse(metrics.dbfs.isInfinite())
        assertFalse(metrics.isClipping)

        val empty = AudioLevelCalculator.analyze(ShortArray(0), 0)
        assertEquals(AudioFrameMetrics.ZERO, empty)
    }

    @Test
    fun rmsPeakAndDbFsCalculations_areAccurateForConstantSignals() {
        // Half-scale constant signal: 16384 / 32768 = 0.5 -> -6.0206 dBFS
        val halfScale = ShortArray(320) { 16_384 }
        val metrics = AudioLevelCalculator.analyze(halfScale)

        assertEquals(0.5, metrics.rms, 0.0001)
        assertEquals(0.5, metrics.peak, 0.0001)
        assertEquals(-6.0206, metrics.dbfs, 0.01)
        assertTrue(metrics.normalizedAmplitude in 0.89f..0.91f)
        assertFalse(metrics.isClipping)
    }

    @Test
    fun clippingDetection_detectsPositiveAndNegativeFullScale() {
        val positiveClip = ShortArray(320) { 100 }.also { it[10] = Short.MAX_VALUE }
        assertTrue(AudioLevelCalculator.analyze(positiveClip).isClipping)

        val negativeClip = ShortArray(320) { 100 }.also { it[50] = Short.MIN_VALUE }
        val negMetrics = AudioLevelCalculator.analyze(negativeClip)
        assertTrue(negMetrics.isClipping)
        assertEquals(1.0, negMetrics.peak, 0.0001)
        assertTrue(negMetrics.rms > 0.0 && !negMetrics.rms.isNaN())

        val safe = ShortArray(320) { 20_000 }
        assertFalse(AudioLevelCalculator.analyze(safe).isClipping)
    }

    @Test
    fun ringBuffer_enforcesCapacityHandlesWraparoundAndClearsMemory() {
        val buffer = AudioRingBuffer(capacitySamples = 10)
        assertEquals(0, buffer.sizeSamples())
        assertEquals(0f, buffer.utilizationFraction(), 0.0001f)

        buffer.write(shortArrayOf(1, 2, 3, 4, 5, 6), 6)
        assertEquals(6, buffer.sizeSamples())
        assertEquals(0.6f, buffer.utilizationFraction(), 0.0001f)

        // Wrap around capacity (write 7 more -> total 13 written, keeps 4..13).
        buffer.write(shortArrayOf(7, 8, 9, 10, 11, 12, 13), 7)
        assertEquals(10, buffer.sizeSamples())
        assertEquals(13L, buffer.totalSamplesWritten())
        assertEquals(1.0f, buffer.utilizationFraction(), 0.0001f)

        val latest = ShortArray(10)
        val copied = buffer.copyLatest(latest)
        assertEquals(10, copied)
        assertEquals(listOf(4, 5, 6, 7, 8, 9, 10, 11, 12, 13), latest.map { it.toInt() })

        // Write larger chunk than capacity -> keeps last 10.
        buffer.write(ShortArray(25) { (it + 100).toShort() }, 25)
        val afterLarge = ShortArray(10)
        buffer.copyLatest(afterLarge)
        assertEquals((115..124).toList(), afterLarge.map { it.toInt() })

        // Clear wipes retained state and samples.
        buffer.clear()
        assertEquals(0, buffer.sizeSamples())
        assertEquals(0L, buffer.totalSamplesWritten())
        assertEquals(0f, buffer.utilizationFraction(), 0.0001f)
        val afterClear = ShortArray(10) { -1 }
        assertEquals(0, buffer.copyLatest(afterClear))
    }

    @Test
    fun silenceDetector_calibratesAndAppliesHysteresis() {
        val detector = SilenceDetector(
            calibrationDurationMs = 100L,
            defaultNoiseFloorDbFs = -55.0,
            minActivityThresholdDbFs = -48.0,
            activityMarginAboveFloorDb = 8.0,
            hysteresisDb = 4.0,
            minSilenceDurationMs = 60L
        )
        assertTrue(detector.isCalibrating)

        // 5 x 20ms calibration frames at -60 dBFS.
        repeat(5) { detector.processFrame(dbfs = -60.0, frameDurationMs = 20) }
        assertFalse(detector.isCalibrating)
        assertEquals(-60.0, detector.noiseFloorDbFs, 0.01)
        assertEquals(-48.0, detector.activityThresholdDbFs, 0.01)

        // Below threshold -> remains silent and accumulates silence duration.
        detector.processFrame(dbfs = -52.0, frameDurationMs = 20)
        assertFalse(detector.isAudioActive)
        assertEquals(20L, detector.silenceDurationMs)

        // Above threshold -> switches to active.
        detector.processFrame(dbfs = -35.0, frameDurationMs = 20)
        assertTrue(detector.isAudioActive)
        assertEquals(0L, detector.silenceDurationMs)

        // Inside hysteresis band (-50 dBFS, between -52 exit and -48 enter) -> stays active.
        detector.processFrame(dbfs = -50.0, frameDurationMs = 20)
        detector.processFrame(dbfs = -50.0, frameDurationMs = 20)
        assertTrue(detector.isAudioActive)

        // Below exit threshold (-52 dBFS) for minSilenceDurationMs (3 x 20ms = 60ms) -> returns to silence.
        repeat(3) { detector.processFrame(dbfs = -55.0, frameDurationMs = 20) }
        assertFalse(detector.isAudioActive)
        assertTrue(abs(detector.silenceDurationMs - 60L) == 0L)

        detector.reset()
        assertTrue(detector.isCalibrating)
        assertFalse(detector.isAudioActive)
        assertEquals(0L, detector.silenceDurationMs)
    }
}
