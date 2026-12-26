package com.nova.assistant.speech.audio

/**
 * Energy-based silence/activity detector with short ambient calibration and hysteresis.
 *
 * IMPORTANT: This detector only measures digital signal energy (dBFS).
 * It does NOT classify or reliably identify human speech.
 */
class SilenceDetector(
    private val calibrationDurationMs: Long = 500L,
    private val defaultNoiseFloorDbFs: Double = -55.0,
    private val minActivityThresholdDbFs: Double = -48.0,
    private val activityMarginAboveFloorDb: Double = 8.0,
    private val hysteresisDb: Double = 4.0,
    private val minSilenceDurationMs: Long = 300L
) {
    private var elapsedCalibrationMs = 0L
    private var calibrationDbSum = 0.0
    private var calibrationFrameCount = 0

    var isCalibrating: Boolean = calibrationDurationMs > 0L
        private set

    var noiseFloorDbFs: Double = defaultNoiseFloorDbFs
        private set

    var activityThresholdDbFs: Double = maxOf(
        defaultNoiseFloorDbFs + activityMarginAboveFloorDb,
        minActivityThresholdDbFs
    )
        private set

    var isAudioActive: Boolean = false
        private set

    var silenceDurationMs: Long = 0L
        private set

    private var belowThresholdDurationMs: Long = 0L

    fun processFrame(dbfs: Double, frameDurationMs: Int) {
        val safeDuration = frameDurationMs.coerceAtLeast(0).toLong()

        if (isCalibrating) {
            calibrationDbSum += dbfs.coerceAtLeast(-75.0)
            calibrationFrameCount += 1
            elapsedCalibrationMs += safeDuration
            if (elapsedCalibrationMs >= calibrationDurationMs) {
                val avgFloor = if (calibrationFrameCount > 0) {
                    calibrationDbSum / calibrationFrameCount.toDouble()
                } else {
                    defaultNoiseFloorDbFs
                }
                noiseFloorDbFs = avgFloor.coerceIn(-70.0, -30.0)
                activityThresholdDbFs = maxOf(
                    noiseFloorDbFs + activityMarginAboveFloorDb,
                    minActivityThresholdDbFs
                )
                isCalibrating = false
            }
            return
        }

        val exitThresholdDbFs = activityThresholdDbFs - hysteresisDb

        if (!isAudioActive) {
            if (dbfs >= activityThresholdDbFs) {
                isAudioActive = true
                belowThresholdDurationMs = 0L
                silenceDurationMs = 0L
            } else {
                silenceDurationMs += safeDuration
            }
        } else {
            if (dbfs < exitThresholdDbFs) {
                belowThresholdDurationMs += safeDuration
                if (belowThresholdDurationMs >= minSilenceDurationMs) {
                    isAudioActive = false
                    silenceDurationMs = belowThresholdDurationMs
                }
            } else {
                belowThresholdDurationMs = 0L
                silenceDurationMs = 0L
            }
        }
    }

    fun reset() {
        elapsedCalibrationMs = 0L
        calibrationDbSum = 0.0
        calibrationFrameCount = 0
        isCalibrating = calibrationDurationMs > 0L
        noiseFloorDbFs = defaultNoiseFloorDbFs
        activityThresholdDbFs = maxOf(
            defaultNoiseFloorDbFs + activityMarginAboveFloorDb,
            minActivityThresholdDbFs
        )
        isAudioActive = false
        silenceDurationMs = 0L
        belowThresholdDurationMs = 0L
    }
}
