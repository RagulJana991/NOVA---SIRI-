package com.nova.assistant.speech.audio

import android.media.AudioRecord
import com.nova.assistant.core.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioCaptureViewModelTest {

    private class FakeClock(var nowMs: Long = 1_000L) : Clock {
        override fun currentTimeMillis(): Long = nowMs
    }

    private class FakePcmFrameSource(
        private val framesToEmit: List<ShortArray> = emptyList(),
        private val openResult: PcmOpenResult = PcmOpenResult.Ready,
        private val readReturnSequence: List<Int> = emptyList(),
        private val clock: FakeClock? = null,
        private val onFramesExhausted: ((FakePcmFrameSource) -> Unit)? = null
    ) : PcmFrameSource {
        var openCalls = 0
        var closeCalls = 0
        private var index = 0
        private var errIndex = 0
        private var interruptedCallback: ((String) -> Unit)? = null

        @Volatile
        var silenced: Boolean = false

        override val isClientSilenced: Boolean
            get() = silenced

        override fun open(
            config: AudioCaptureConfig,
            onInterrupted: (String) -> Unit
        ): PcmOpenResult {
            openCalls += 1
            interruptedCallback = onInterrupted
            return openResult
        }

        override fun readFrame(target: ShortArray): Int {
            clock?.nowMs = (clock?.nowMs ?: 0L) + 20L
            if (errIndex < readReturnSequence.size) {
                return readReturnSequence[errIndex++]
            }
            if (index < framesToEmit.size) {
                val src = framesToEmit[index++]
                val count = minOf(src.size, target.size)
                System.arraycopy(src, 0, target, 0, count)
                return count
            }
            onFramesExhausted?.invoke(this)
            return AudioRecord.ERROR_INVALID_OPERATION
        }

        override fun close() {
            closeCalls += 1
        }

        fun triggerSystemInterruption() {
            silenced = true
            interruptedCallback?.invoke("Silenced by system")
        }
    }

    @Test
    fun permissionDenial_blocksCaptureAndShowsSettingsPromptAfterRepeatedDenial() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val source = FakePcmFrameSource()
        val engine = AndroidAudioCaptureEngine(
            frameSourceFactory = { source },
            clock = FakeClock(),
            ioDispatcher = dispatcher
        )
        val viewModel = AudioCaptureViewModel(engine = engine, scopeOverride = backgroundScope)

        viewModel.markPermissionRequestLaunched()
        viewModel.onPermissionResult(granted = false, shouldShowRationale = true)
        assertEquals(MicrophonePermissionStatus.DENIED, viewModel.controlState.value.permissionStatus)
        assertFalse(viewModel.controlState.value.isPermissionSettingsPromptVisible)
        assertFalse(viewModel.startCaptureIfAllowed())
        assertEquals(0, source.openCalls)

        viewModel.markPermissionRequestLaunched()
        viewModel.onPermissionResult(granted = false, shouldShowRationale = false)
        assertEquals(
            MicrophonePermissionStatus.PERMANENTLY_DENIED,
            viewModel.controlState.value.permissionStatus
        )
        assertTrue(viewModel.controlState.value.isPermissionSettingsPromptVisible)
    }

    @Test
    fun repeatedStartAndStop_preventsDuplicatesClearsBufferAndRecordsStopLatency() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val clock = FakeClock()
        val loudFrame = ShortArray(320) { 8_000 }
        val sources = mutableListOf<FakePcmFrameSource>()
        val engine = AndroidAudioCaptureEngine(
            frameSourceFactory = {
                FakePcmFrameSource(
                    framesToEmit = listOf(loudFrame, loudFrame, loudFrame),
                    clock = clock
                ).also { sources.add(it) }
            },
            clock = clock,
            ioDispatcher = dispatcher
        )
        val viewModel = AudioCaptureViewModel(engine = engine, scopeOverride = backgroundScope)
        viewModel.syncPermissionState(isGranted = true, shouldShowRationale = false)

        assertTrue(engine.start(backgroundScope))
        assertFalse(engine.start(backgroundScope))
        assertEquals(1, sources.size)

        engine.stop(AudioStopReason.USER_STOP)
        assertEquals(CaptureStatus.STOPPED, engine.status.value)
        assertEquals(0, engine.telemetry.value.bufferSamples)
        assertEquals(1, sources[0].closeCalls)
        assertNotNull(engine.statsState.value.stopLatencyMs)

        assertTrue(engine.start(backgroundScope))
        assertEquals(2, sources.size)
        engine.stop(AudioStopReason.USER_STOP)
        assertEquals(1, sources[1].closeCalls)
    }

    @Test
    fun globalMicOffAndLifecycleCleanup_stopAndWipeWithoutAutoRestart() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val source = FakePcmFrameSource()
        val engine = AndroidAudioCaptureEngine(
            frameSourceFactory = { source },
            clock = FakeClock(),
            ioDispatcher = dispatcher
        )
        val viewModel = AudioCaptureViewModel(engine = engine, scopeOverride = backgroundScope)
        viewModel.syncPermissionState(isGranted = true, shouldShowRationale = false)

        assertTrue(viewModel.startCaptureIfAllowed())
        viewModel.onAppBackgrounded()
        advanceUntilIdle()
        assertEquals(CaptureStatus.STOPPED, engine.status.value)
        assertEquals(0, engine.telemetry.value.bufferSamples)

        viewModel.setGlobalMicDisabled(true)
        assertTrue(viewModel.controlState.value.globalMicDisabled)
        assertFalse(viewModel.startCaptureIfAllowed())
        assertEquals(AudioSourceError.MICROPHONE_DISABLED, viewModel.controlState.value.lastError)

        viewModel.setGlobalMicDisabled(false)
        assertEquals(CaptureStatus.STOPPED, engine.status.value)

        assertTrue(viewModel.startCaptureIfAllowed())
        viewModel.onDeviceLocked()
        advanceUntilIdle()
        assertEquals(CaptureStatus.STOPPED, engine.status.value)
        assertEquals(0, engine.telemetry.value.bufferSamples)
        assertEquals(AudioSourceError.DEVICE_LOCKED, engine.lastError.value)
    }

    @Test
    fun recordingInterruption_stopsReleasesAndClearsBuffer() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val source = FakePcmFrameSource(
            framesToEmit = listOf(ShortArray(320) { 1_000 }),
            clock = FakeClock(),
            onFramesExhausted = { it.triggerSystemInterruption() }
        )
        val engine = AndroidAudioCaptureEngine(
            frameSourceFactory = { source },
            clock = FakeClock(),
            ioDispatcher = dispatcher
        )
        engine.start(this)
        advanceUntilIdle()

        assertEquals(CaptureStatus.INTERRUPTED, engine.status.value)
        assertEquals(AudioSourceError.INTERRUPTED_BY_SYSTEM, engine.lastError.value)
        assertEquals(0, engine.telemetry.value.bufferSamples)
        assertTrue(source.closeCalls >= 1)
    }

    @Test
    fun errorRecovery_handlesInitFailureAndDeadObjectReadErrors() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var failOpen = true
        val engine = AndroidAudioCaptureEngine(
            frameSourceFactory = {
                if (failOpen) {
                    FakePcmFrameSource(
                        openResult = PcmOpenResult.Failed(
                            error = AudioSourceError.UNSUPPORTED_CONFIG,
                            detail = "Unsupported config"
                        )
                    )
                } else {
                    FakePcmFrameSource(
                        readReturnSequence = listOf(AudioRecord.ERROR_DEAD_OBJECT),
                        clock = FakeClock()
                    )
                }
            },
            clock = FakeClock(),
            ioDispatcher = dispatcher
        )

        assertTrue(engine.start(this))
        advanceUntilIdle()
        assertEquals(CaptureStatus.ERROR, engine.status.value)
        assertEquals(AudioSourceError.UNSUPPORTED_CONFIG, engine.lastError.value)

        failOpen = false
        assertTrue(engine.start(this))
        advanceUntilIdle()
        assertEquals(CaptureStatus.ERROR, engine.status.value)
        assertEquals(AudioSourceError.READ_ERROR, engine.lastError.value)
        assertEquals(0, engine.telemetry.value.bufferSamples)
        assertTrue(engine.telemetry.value.readErrors >= 1L)
    }

    @Test
    fun telemetryThrottling_decouplesUiRatesWhileProcessingAll50FramesPerSecond() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val clock = FakeClock(nowMs = 0L)
        // 50 frames = 1.0 second of 20 ms audio frames at 16 kHz.
        val frames = List(50) { idx -> ShortArray(320) { (1_000 + idx * 100).toShort() } }
        val config = AudioCaptureConfig()
        var lastWaveformSeq = 0L
        var lastLevelAmp = Float.NaN
        var lastStatsFrames = 0L
        var lastDurationSec = 0L
        var waveformEmissions = 0
        var levelEmissions = 0
        var statsEmissions = 0
        var durationEmissions = 0

        lateinit var engine: AndroidAudioCaptureEngine
        val source = object : PcmFrameSource {
            private var index = 0
            private var onInterrupted: ((String) -> Unit)? = null
            override fun open(config: AudioCaptureConfig, onInterrupted: (String) -> Unit): PcmOpenResult {
                this.onInterrupted = onInterrupted
                return PcmOpenResult.Ready
            }
            override fun readFrame(target: ShortArray): Int {
                // Observe any StateFlow updates produced by the previous frame synchronously.
                if (index > 0) {
                    val wf = engine.waveformState.value
                    if (wf.isActive && wf.sequence != lastWaveformSeq) {
                        lastWaveformSeq = wf.sequence
                        waveformEmissions += 1
                        assertEquals(config.waveformBarCount, wf.samples.size)
                    }
                    val lvl = engine.levelMeterState.value
                    if (lvl.isActive && lvl.normalizedAmplitude != lastLevelAmp) {
                        lastLevelAmp = lvl.normalizedAmplitude
                        levelEmissions += 1
                    }
                    val st = engine.statsState.value
                    if (st.framesProcessed > lastStatsFrames) {
                        lastStatsFrames = st.framesProcessed
                        statsEmissions += 1
                    }
                    val sec = engine.durationSeconds.value
                    if (sec > lastDurationSec) {
                        lastDurationSec = sec
                        durationEmissions += 1
                    }
                }
                if (index < frames.size) {
                    clock.nowMs += 20L
                    System.arraycopy(frames[index], 0, target, 0, frames[index].size)
                    index += 1
                    return target.size
                }
                onInterrupted?.invoke("done")
                return AudioRecord.ERROR_INVALID_OPERATION
            }
            override fun close() {}
        }

        engine = AndroidAudioCaptureEngine(
            config = config,
            frameSourceFactory = { source },
            clock = clock,
            ioDispatcher = dispatcher
        )

        engine.start(this)
        advanceUntilIdle()

        // Full 50 audio frames processed (no audio throttling).
        assertEquals(50L, engine.statsState.value.framesProcessed)
        // Shared 10 FPS visualization tick -> waveform & level meter both synchronized (~9-11 updates/s).
        assertTrue("Expected waveform emissions 8..11, got $waveformEmissions", waveformEmissions in 8..11)
        assertTrue("Expected level emissions 8..11, got $levelEmissions", levelEmissions in 8..11)
        assertEquals("Waveform and level meter must share tick count", waveformEmissions, levelEmissions)
        // Stats throttled to 2 FPS (every 5th tick -> 2 updates/s).
        assertTrue("Expected stats emissions 1..3, got $statsEmissions", statsEmissions in 1..3)
        // Duration updated once at 1 second (10th tick).
        assertEquals(1, durationEmissions)
    }

    @Test
    fun shortReads_trackDroppedSamplesAndDebugDisplayModeDoesNotStopCapture() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val clock = FakeClock(nowMs = 0L)
        val shortFrame = ShortArray(200) { 2_000 } // 120 fewer than 320
        val engine = AndroidAudioCaptureEngine(
            frameSourceFactory = {
                FakePcmFrameSource(
                    framesToEmit = listOf(shortFrame),
                    clock = clock,
                    onFramesExhausted = { it.triggerSystemInterruption() }
                )
            },
            clock = clock,
            ioDispatcher = dispatcher
        )
        val viewModel = AudioCaptureViewModel(engine = engine, scopeOverride = backgroundScope)
        viewModel.syncPermissionState(isGranted = true, shouldShowRationale = false)

        // Switching telemetry isolation mode never alters or stops capture engine.
        assertTrue(viewModel.startCaptureIfAllowed())
        viewModel.setDisplayMode(TelemetryDisplayMode.NO_WAVEFORM)
        assertEquals(TelemetryDisplayMode.NO_WAVEFORM, viewModel.displayMode.value)
        viewModel.setDisplayMode(TelemetryDisplayMode.FROZEN_ALL)
        assertEquals(TelemetryDisplayMode.FROZEN_ALL, viewModel.displayMode.value)

        advanceUntilIdle()
        assertEquals(120L, engine.statsState.value.droppedSamples)
    }
}
