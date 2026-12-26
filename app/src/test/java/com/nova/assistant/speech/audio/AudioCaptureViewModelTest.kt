package com.nova.assistant.speech.audio

import android.media.AudioRecord
import com.nova.assistant.core.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            // Trigger test hook when synthetic frames finish so test dispatcher never spins infinitely.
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
        assertEquals(MicrophonePermissionStatus.DENIED, viewModel.uiState.value.permissionStatus)
        assertFalse(viewModel.uiState.value.isPermissionSettingsPromptVisible)
        assertFalse(viewModel.startCaptureIfAllowed())
        assertEquals(0, source.openCalls)

        // Repeated denial with shouldShowRationale=false -> permanently denied -> show Settings prompt.
        viewModel.markPermissionRequestLaunched()
        viewModel.onPermissionResult(granted = false, shouldShowRationale = false)
        assertEquals(
            MicrophonePermissionStatus.PERMANENTLY_DENIED,
            viewModel.uiState.value.permissionStatus
        )
        assertTrue(viewModel.uiState.value.isPermissionSettingsPromptVisible)
    }

    @Test
    fun repeatedStartAndStop_preventsDuplicatesAndClearsBuffer() = runTest {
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

        // Start first session; duplicate start must return false.
        assertTrue(engine.start(backgroundScope))
        assertFalse(engine.start(backgroundScope))
        assertEquals(1, sources.size)

        // Stop clears buffer and releases source.
        engine.stop(AudioStopReason.USER_STOP)
        assertEquals(CaptureStatus.STOPPED, engine.status.value)
        assertEquals(0, engine.telemetry.value.bufferSamples)
        assertEquals(1, sources[0].closeCalls)

        // Second session starts cleanly after stop.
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

        // Global mic off blocks starting.
        viewModel.setGlobalMicDisabled(true)
        assertTrue(viewModel.uiState.value.globalMicDisabled)
        assertFalse(viewModel.startCaptureIfAllowed())
        assertEquals(AudioSourceError.MICROPHONE_DISABLED, viewModel.uiState.value.lastError)

        // Re-enabling does NOT auto-restart recording.
        viewModel.setGlobalMicDisabled(false)
        assertEquals(CaptureStatus.STOPPED, engine.status.value)

        // Device lock stops and clears active session.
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

        // First attempt: unsupported config fails safely.
        assertTrue(engine.start(this))
        advanceUntilIdle()
        assertEquals(CaptureStatus.ERROR, engine.status.value)
        assertEquals(AudioSourceError.UNSUPPORTED_CONFIG, engine.lastError.value)

        // Second attempt recovers from previous failure, then encounters ERROR_DEAD_OBJECT.
        failOpen = false
        assertTrue(engine.start(this))
        advanceUntilIdle()
        assertEquals(CaptureStatus.ERROR, engine.status.value)
        assertEquals(AudioSourceError.READ_ERROR, engine.lastError.value)
        assertEquals(0, engine.telemetry.value.bufferSamples)
        assertTrue(engine.telemetry.value.readErrors >= 1L)
    }
}
