package com.nova.assistant.speech.asr

import com.nova.assistant.core.Clock
import com.nova.assistant.speech.audio.AudioCaptureConfig
import com.nova.assistant.speech.audio.AudioCaptureEngine
import com.nova.assistant.speech.audio.AudioSourceError
import com.nova.assistant.speech.audio.AudioStatsState
import com.nova.assistant.speech.audio.AudioStopReason
import com.nova.assistant.speech.audio.AudioTelemetrySnapshot
import com.nova.assistant.speech.audio.CaptureStatus
import com.nova.assistant.speech.audio.LevelMeterState
import com.nova.assistant.speech.audio.WaveformState
import com.nova.assistant.speech.coordination.AudioCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadBenchmarkTest {

    private class FakeClock(var nowMs: Long = 1_000L) : Clock {
        override fun currentTimeMillis(): Long = nowMs
    }

    private class FakeTelemetry : BenchmarkTelemetryProvider {
        var ticks = 100L
        var wall = 10_000L
        override fun readProcessCpuTicks(): Long {
            val out = ticks
            ticks += 40L
            return out
        }
        override fun readWallClockMs(): Long {
            val out = wall
            wall += 100L
            return out
        }
        override fun readThermalStatusLabel(): String = "0 (None)"
        override fun readMemory(): MemoryProbe = MemoryProbe(
            pssKb = 350_000L,
            rssKb = 470_000L,
            swapKb = 8_000L,
            nativeHeapAllocBytes = 300_000_000L
        )
    }

    private class FakeAudioEngine : AudioCaptureEngine {
        override val config = AudioCaptureConfig()
        override val isAvailable = true
        override val status = MutableStateFlow(CaptureStatus.IDLE)
        override val lastError = MutableStateFlow(AudioSourceError.NONE)
        override val waveformState = MutableStateFlow(WaveformState.empty(config.waveformBarCount))
        override val levelMeterState = MutableStateFlow(LevelMeterState())
        override val statsState = MutableStateFlow(AudioStatsState())
        override val durationSeconds = MutableStateFlow(0L)
        override val telemetry = MutableStateFlow(AudioTelemetrySnapshot())
        override fun start(scope: CoroutineScope): Boolean = true
        override fun stop(reason: AudioStopReason) = Unit
        override fun clearBuffer() = Unit
    }

    private class FakeWhisperNative(
        private val durationByThreads: Map<Int, Long> = mapOf(1 to 8000L, 2 to 4500L, 4 to 3000L, 6 to 2800L, 8 to 2900L),
        var textOutput: String = "Explain the working of a GPU."
    ) : WhisperNativeGateway {
        var threads = 4
        var cancelCalled = false
        var clearCalls = 0
        var transcribeCalls = 0
        var lastMel = 80.0
        var lastEncode = 2500.0
        var lastInf = 3000L

        override fun loadLibrary(): Boolean = true
        override fun isLibraryLoaded(): Boolean = true
        override fun initialize(defaultThreads: Int): Boolean = true
        override fun getStatusCode(): Int = WhisperNativeBridge.STATUS_MODEL_READY
        override fun getWhisperVersion(): String = "1.9.6"
        override fun getPinnedRevision(): String = "v1.9.6 (96ec4d9)"
        override fun getBuildVariant(): String = "ARM-0 (portable)"
        override fun getCompiledOptimizations(): String = "NEON, FMA, FP16_FORMAT_IEEE"
        override fun getBackendInfo(): String = "CPU"
        override fun getCpuFeatures(): String = "ASIMD"
        override fun getFallbackStatus(): String = "Portable baseline"
        override fun isFallbackRequired(): Boolean = false
        override fun getActiveKernelInfo(): String = "ggml_vec_dot_f16_f32"
        override fun getModelDataType(): String = "MOSTLY_F16 (ftype=1)"
        override fun getSystemInfo(): String = "CPU"
        override fun setThreadCount(threadCount: Int): Boolean {
            if (threadCount !in 1..16) return false
            threads = threadCount
            return true
        }
        override fun getConfiguredThreads(): Int = threads
        override fun loadModel(modelPath: String): Boolean = true
        override fun unloadModel() = Unit
        override fun isModelLoaded(): Boolean = true
        override fun isMultilingual(): Boolean = true
        override fun getModelType(): String = "base"
        override fun getModelVocabSize(): Int = 51865
        override fun getModelAudioCtx(): Int = 1500
        override fun transcribe(pcmSamples: FloatArray, sampleCount: Int, languageCode: String): Int {
            transcribeCalls += 1
            lastInf = durationByThreads[threads] ?: 3000L
            lastMel = 80.0
            lastEncode = lastInf * 0.85
            if (cancelCalled) {
                return WhisperNativeBridge.TRANSCRIBE_CANCELLED
            }
            return WhisperNativeBridge.TRANSCRIBE_SUCCESS
        }
        override fun getLastTranscriptText(): String = textOutput
        override fun getLastDetectedLanguage(): String = "en"
        override fun getLastSegmentCount(): Int = 1
        override fun getLastMaxNoSpeechProb(): Float = 0.0f
        override fun getInferenceProgress(): Int = -1
        override fun getLastInferenceDurationMs(): Long = lastInf
        override fun getLastMelMs(): Double = lastMel
        override fun getLastEncodeMs(): Double = lastEncode
        override fun getLastDecodeMs(): Double = lastInf * 0.10
        override fun getLastBatchdMs(): Double = 10.0
        override fun getLastPromptMs(): Double = 5.0
        override fun getLastSampleMs(): Double = 5.0
        override fun getLastExtractMs(): Double = 0.5
        override fun clearLastTranscript() {
            clearCalls += 1
            lastInf = 0L
            lastMel = 0.0
            lastEncode = 0.0
        }
        override fun requestCancel() { cancelCalled = true }
        override fun getLastError(): String = ""
        override fun release() = Unit
    }

    @Test
    fun threadConfigValidationAndRotationOrderWork() {
        assertTrue(BenchmarkStats.isAllowedThreadConfig(1))
        assertTrue(BenchmarkStats.isAllowedThreadConfig(4))
        assertTrue(BenchmarkStats.isAllowedThreadConfig(8))
        assertFalse(BenchmarkStats.isAllowedThreadConfig(0))
        assertFalse(BenchmarkStats.isAllowedThreadConfig(3))
        assertFalse(BenchmarkStats.isAllowedThreadConfig(16))

        val base = listOf(1, 2, 4, 6, 8)
        assertEquals(listOf(1, 2, 4, 6, 8), BenchmarkStats.rotateOrder(base, 0))
        assertEquals(listOf(2, 4, 6, 8, 1), BenchmarkStats.rotateOrder(base, 1))
        assertEquals(listOf(8, 1, 2, 4, 6), BenchmarkStats.rotateOrder(base, 4))
        assertEquals(listOf(1, 2, 4, 6, 8), BenchmarkStats.rotateOrder(base, 5))
    }

    @Test
    fun warmupExclusionSpeedupEfficiencyAndReductionCalculateAccurately() {
        val samples = listOf(
            BenchmarkTrialSample(1, 0, true, 4000L, 5L, 99999L, 99999L, StageTimingsMs(), 100.0, 1L, 2L, 0L, 0L, "a"),
            BenchmarkTrialSample(1, 1, false, 4000L, 5L, 8000L, 8010L, StageTimingsMs(melMs = 100.0, encodeMs = 7000.0), 100.0, 1L, 2L, 0L, 0L, "a"),
            BenchmarkTrialSample(4, 1, false, 4000L, 5L, 2000L, 2010L, StageTimingsMs(melMs = 50.0, encodeMs = 1700.0), 320.0, 1L, 2L, 0L, 0L, "a")
        )
        val filtered = BenchmarkStats.excludeWarmups(samples)
        assertEquals(2, filtered.size)

        val summaries = BenchmarkStats.summarizeByThreadCount(samples)
        assertEquals(2, summaries.size)
        val s1 = summaries.first { it.threadCount == 1 }
        val s4 = summaries.first { it.threadCount == 4 }
        assertEquals(8000.0, s1.medianInferenceMs, 1e-6)
        assertEquals(1.0, s1.speedupVs1T!!, 1e-6)
        assertEquals(100.0, s1.efficiencyPercent!!, 1e-6)
        assertEquals(4.0, s4.speedupVs1T!!, 1e-6)
        assertEquals(100.0, s4.efficiencyPercent!!, 1e-6)
        assertEquals(0.0, s4.latencyReductionVs4TPct!!, 1e-6)
        assertEquals(75.0, BenchmarkStats.computeLatencyReductionPct(8000.0, 2000.0)!!, 1e-6)
        assertNull(s1.p95InferenceMs) // n=1 < 5
    }

    @Test
    fun werCalculatorNormalizesPunctuationAndCountsExactEdits() {
        val exact = WerCalculator.compute("Explain the working of a GPU.", "explain the working of a gpu")
        assertEquals(6, exact.referenceWords)
        assertEquals(0, exact.substitutions)
        assertEquals(0, exact.deletions)
        assertEquals(0, exact.insertions)
        assertEquals(0.0, exact.werPercent, 1e-6)

        val ragul = WerCalculator.compute("Hello Nova, my name is Ragul.", "Hello Nova, My name is Raakul.")
        assertEquals(6, ragul.referenceWords)
        assertEquals(1, ragul.substitutions)
        assertEquals(0, ragul.deletions)
        assertEquals(0, ragul.insertions)
        assertEquals(100.0 / 6.0, ragul.werPercent, 1e-4)

        val delIns = WerCalculator.compute("a b c", "a x c d")
        assertEquals(1, delIns.substitutions)
        assertEquals(1, delIns.insertions)
        assertEquals(0, delIns.deletions)
    }

    @Test
    fun benchmarkRunsScreeningClearsSampleRestoresThreadsAndBlocksConcurrentRuns() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val native = FakeWhisperNative()
        val vm = ThreadBenchmarkViewModel(
            audioEngine = FakeAudioEngine(),
            audioCoordinator = AudioCoordinator(),
            nativeBridge = native,
            telemetryProvider = FakeTelemetry(),
            clock = FakeClock(),
            ioDispatcher = dispatcher,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        vm.setSyntheticSampleForTest(ShortArray(16_000) { 3000 })
        assertTrue(vm.startBenchmark("en"))
        // Concurrent benchmark start rejected.
        assertFalse(vm.startBenchmark("en"))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isRunning)
        // Temporary sample cleared immediately after completion.
        assertFalse(state.hasVolatileSample)
        assertEquals(0L, state.sampleDurationMs)
        // 5 configs * (1 warm-up + 5 measured) = 30 calls.
        assertEquals(30, native.transcribeCalls)
        // Default thread count restored (4).
        assertEquals(4, native.threads)
        // Transcript cleared after every run (no persistence).
        assertTrue(native.clearCalls >= 30)
        assertEquals(5, state.summaries.size)
        assertNotNull(state.werResult)
        assertEquals(0.0, state.werResult!!.werPercent, 1e-6)
        assertTrue(state.summaries.all { it.uniqueOutputCount == 1 })
        assertTrue(state.summaries.all { it.medianInferenceMs > 0.0 && it.meanEncodeMs > 0.0 && it.meanMelMs > 0.0 })
    }

    @Test
    fun fixedFixtureRequiresNoRecordingAndNeverScoresWordErrors() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val native = FakeWhisperNative()
        val vm = ThreadBenchmarkViewModel(
            FakeAudioEngine(), AudioCoordinator(), native, FakeTelemetry(), FakeClock(),
            dispatcher, kotlinx.coroutines.CoroutineScope(dispatcher)
        )
        vm.selectMode(BenchmarkMode.FIXED_FIXTURE_4T_5)
        assertTrue(vm.startBenchmark("ta"))
        advanceUntilIdle()
        val result = vm.uiState.value
        assertEquals(6, native.transcribeCalls)
        assertEquals(4, result.summaries.single().threadCount)
        assertEquals(5, result.summaries.single().measuredRuns)
        assertTrue(result.werResult == null)
        assertFalse(result.hasVolatileSample)
    }

    @Test
    fun cancelledWarmupDoesNotPublishTimings() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val native = FakeWhisperNative()
        native.requestCancel()
        val vm = ThreadBenchmarkViewModel(
            FakeAudioEngine(), AudioCoordinator(), native, FakeTelemetry(), FakeClock(),
            dispatcher, kotlinx.coroutines.CoroutineScope(dispatcher)
        )
        vm.selectMode(BenchmarkMode.FIXED_FIXTURE_4T_5)
        assertTrue(vm.startBenchmark())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.summaries.isEmpty())
        assertNotNull(vm.uiState.value.errorMessage)
        assertEquals(1, native.transcribeCalls)
    }

    @Test
    fun cancelAndLeaveClearBenchmarkSampleSafely() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val native = FakeWhisperNative()
        val vm = ThreadBenchmarkViewModel(
            audioEngine = FakeAudioEngine(),
            audioCoordinator = AudioCoordinator(),
            nativeBridge = native,
            telemetryProvider = FakeTelemetry(),
            clock = FakeClock(),
            ioDispatcher = dispatcher,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        vm.setSyntheticSampleForTest(ShortArray(16_000) { 3000 })
        vm.clearOnLeaveLockOrBackground()
        assertFalse(vm.uiState.value.hasVolatileSample)
        assertFalse(vm.startBenchmark("en"))
    }
}
