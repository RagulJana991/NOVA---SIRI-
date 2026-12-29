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
class OfflineTranscriptionTest {

    private class FakeClock(var nowMs: Long = 10_000L) : Clock {
        override fun currentTimeMillis(): Long = nowMs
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

        var consumer: ((ShortArray, Int) -> Boolean)? = null
        var startCount = 0
        var stopCount = 0

        override fun start(scope: CoroutineScope): Boolean {
            startCount += 1
            status.value = CaptureStatus.LISTENING
            return true
        }

        override fun stop(reason: AudioStopReason) {
            stopCount += 1
            status.value = CaptureStatus.STOPPED
        }

        override fun clearBuffer() = Unit

        override fun setUtteranceFrameConsumer(consumer: ((ShortArray, Int) -> Boolean)?) {
            this.consumer = consumer
        }

        fun pushFrames(samples: ShortArray) {
            consumer?.invoke(samples, samples.size)
        }
    }

    private class FakeWhisperNative(
        var modelLoaded: Boolean = true,
        var transcribeCode: Int = WhisperNativeBridge.TRANSCRIBE_SUCCESS,
        var transcript: String = "Hello Nova",
        var detectedLang: String = "en",
        var inferenceMs: Long = 450L,
        var noSpeechProb: Float = 0.05f,
        var errMsg: String = ""
    ) : WhisperNativeGateway {
        var transcribeCalls = 0
        var cancelCalls = 0
        var clearCalls = 0
        var lastSampleCount = 0
        var lastLangArg = ""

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
        override fun setThreadCount(threadCount: Int): Boolean = true
        override fun getConfiguredThreads(): Int = 4
        override fun loadModel(modelPath: String): Boolean = true
        override fun unloadModel() { modelLoaded = false }
        override fun isModelLoaded(): Boolean = modelLoaded
        override fun isMultilingual(): Boolean = true
        override fun getModelType(): String = "base"
        override fun getModelVocabSize(): Int = 51865
        override fun getModelAudioCtx(): Int = 1500

        override fun transcribe(pcmSamples: FloatArray, sampleCount: Int, languageCode: String): Int {
            transcribeCalls += 1
            lastSampleCount = sampleCount
            lastLangArg = languageCode
            return transcribeCode
        }

        override fun getLastTranscriptText(): String = transcript
        override fun getLastDetectedLanguage(): String = detectedLang
        override fun getLastSegmentCount(): Int = if (transcript.isNotEmpty()) 1 else 0
        override fun getLastMaxNoSpeechProb(): Float = noSpeechProb
        override fun getInferenceProgress(): Int = -1
        override fun getLastInferenceDurationMs(): Long = inferenceMs
        override fun getLastMelMs(): Double = 0.0
        override fun getLastEncodeMs(): Double = 0.0
        override fun getLastDecodeMs(): Double = 0.0
        override fun getLastBatchdMs(): Double = 0.0
        override fun getLastPromptMs(): Double = 0.0
        override fun getLastSampleMs(): Double = 0.0
        override fun getLastExtractMs(): Double = 0.0
        override fun clearLastTranscript() { clearCalls += 1 }
        override fun requestCancel() { cancelCalls += 1 }
        override fun getLastError(): String = errMsg
        override fun release() { modelLoaded = false }
    }

    @Test
    fun pcmConverterHandlesPositiveNegativeBoundariesAndEmptyInput() {
        val pcm = shortArrayOf(Short.MIN_VALUE, -16384, 0, 16384, Short.MAX_VALUE)
        val out = FloatArray(pcm.size)
        val summary = PcmConverter.convertInto(pcm, pcm.size, out)

        assertEquals(5, summary.samplesConverted)
        assertEquals(-1.0f, out[0], 1e-6f)
        assertEquals(-0.5f, out[1], 1e-6f)
        assertEquals(0.0f, out[2], 1e-6f)
        assertEquals(0.5f, out[3], 1e-6f)
        assertEquals(32767.0f / 32768.0f, out[4], 1e-6f)
        assertFalse(summary.isLikelySilence)

        val emptySummary = PcmConverter.convertInto(ShortArray(0), 0, FloatArray(0))
        assertEquals(0, emptySummary.samplesConverted)
        assertTrue(emptySummary.isLikelySilence)
    }

    @Test
    fun utteranceBufferPreservesInitialSamplesEnforcesLimitAndZeroesOnClear() {
        val buffer = UtteranceBuffer(capacitySamples = 10)
        assertTrue(buffer.append(shortArrayOf(1, 2, 3, 4), 4))
        assertTrue(buffer.append(shortArrayOf(5, 6, 7, 8), 4))
        // Appending 5 more only accepts 2 and marks limit reached; start (1..4) is preserved!
        assertFalse(buffer.append(shortArrayOf(9, 10, 11, 12, 13), 5))
        assertTrue(buffer.isLimitReached())
        assertEquals(10, buffer.sizeSamples())

        val snap = buffer.snapshotAndClear(clearAfter = true)
        assertEquals(10, snap.size)
        assertEquals(1.toShort(), snap[0])
        assertEquals(10.toShort(), snap[9])
        assertEquals(0, buffer.sizeSamples())
        assertFalse(buffer.isLimitReached())
    }

    @Test
    fun rtfCalculationGuardsZeroAndNull() {
        assertEquals(0.5, TranscriptionMetrics.computeRtf(1000L, 2000L)!!, 1e-6)
        assertNull(TranscriptionMetrics.computeRtf(1000L, 0L))
        assertNull(TranscriptionMetrics.computeRtf(null, 2000L))
        assertNull(TranscriptionMetrics.computeRtf(1000L, null))
    }

    @Test
    fun fullOfflineRecognitionPipelineProducesTranscriptAndMetrics() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeAudioEngine()
        val native = FakeWhisperNative(transcript = "Hello Nova, my name is Ragul.", inferenceMs = 600L)
        val coordinator = AudioCoordinator()
        val vm = SpeechRecognitionViewModel(
            audioEngine = engine,
            audioCoordinator = coordinator,
            nativeBridge = native,
            clock = FakeClock(),
            ioDispatcher = dispatcher,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        assertTrue(vm.startListening(hasMicPermission = true, isModelReady = true, modelLoadDurationMs = 185L))
        assertEquals(RecognitionSessionState.LISTENING, vm.uiState.value.sessionState)
        // Duplicate start must be rejected.
        assertFalse(vm.startListening(hasMicPermission = true, isModelReady = true))

        // Push 1 second (16000 samples) of non-silent synthetic audio.
        engine.pushFrames(ShortArray(16_000) { if (it % 2 == 0) 4000 else -4000 })
        assertTrue(vm.stopAndTranscribe())
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(RecognitionSessionState.COMPLETED, state.sessionState)
        assertEquals("Hello Nova, my name is Ragul.", state.transcriptText)
        assertEquals("en", state.detectedLanguage)
        assertEquals(16_000, native.lastSampleCount)
        assertEquals("en", native.lastLangArg)
        assertEquals(185L, state.metrics.modelLoadDurationMs)
        assertEquals(600L, state.metrics.inferenceDurationMs)
        assertEquals(1000L, state.metrics.audioDurationMs)
        assertEquals(0.6, state.metrics.realTimeFactor!!, 1e-6)

        // Clear transcript wipes temporary UI text & calls native clear.
        vm.clearTranscript()
        assertEquals("", vm.uiState.value.transcriptText)
        assertTrue(native.clearCalls >= 1)
    }

    @Test
    fun silenceEmptyMissingModelAndPermissionDenialAreHandledSafely() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeAudioEngine()
        val native = FakeWhisperNative()
        val coordinator = AudioCoordinator()
        val vm = SpeechRecognitionViewModel(
            audioEngine = engine,
            audioCoordinator = coordinator,
            nativeBridge = native,
            ioDispatcher = dispatcher,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        // Permission denied.
        assertFalse(vm.startListening(hasMicPermission = false, isModelReady = true))
        assertEquals(RecognitionSessionState.ERROR, vm.uiState.value.sessionState)

        // Missing model.
        assertFalse(vm.startListening(hasMicPermission = true, isModelReady = false))
        assertEquals(RecognitionSessionState.ERROR, vm.uiState.value.sessionState)

        // Empty audio -> NO_SPEECH, zero native inference calls.
        assertTrue(vm.startListening(hasMicPermission = true, isModelReady = true))
        assertFalse(vm.stopAndTranscribe())
        assertEquals(RecognitionSessionState.NO_SPEECH, vm.uiState.value.sessionState)
        assertEquals(0, native.transcribeCalls)

        // Silence -> NO_SPEECH, zero native inference calls.
        assertTrue(vm.startListening(hasMicPermission = true, isModelReady = true))
        engine.pushFrames(ShortArray(16_000) { 0 })
        assertTrue(vm.stopAndTranscribe())
        advanceUntilIdle()
        assertEquals(RecognitionSessionState.NO_SPEECH, vm.uiState.value.sessionState)
        assertEquals(0, native.transcribeCalls)
    }

    @Test
    fun audioCoordinatorBlocksListeningDuringTtsAndLockClearsTranscript() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeAudioEngine()
        val native = FakeWhisperNative(transcript = "Temporary text")
        val coordinator = AudioCoordinator()
        val vm = SpeechRecognitionViewModel(
            audioEngine = engine,
            audioCoordinator = coordinator,
            nativeBridge = native,
            ioDispatcher = dispatcher,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        // Simulate TTS owning audio.
        assertTrue(coordinator.tryAcquireForSpeaking({}, { true }))
        assertFalse(vm.startListening(hasMicPermission = true, isModelReady = true))
        assertEquals(RecognitionSessionState.ERROR, vm.uiState.value.sessionState)
        coordinator.releaseSpeaking({})

        // Complete a session then lock -> transcript must clear.
        assertTrue(vm.startListening(hasMicPermission = true, isModelReady = true))
        engine.pushFrames(ShortArray(16_000) { 3000 })
        assertTrue(vm.stopAndTranscribe())
        advanceUntilIdle()
        assertEquals("Temporary text", vm.uiState.value.transcriptText)

        vm.onLockOrBackground()
        assertEquals("", vm.uiState.value.transcriptText)

        // Cancel while listening stops mic & clears buffer without transcribing.
        assertTrue(vm.startListening(hasMicPermission = true, isModelReady = true))
        engine.pushFrames(ShortArray(8_000) { 3000 })
        vm.cancel()
        assertEquals(RecognitionSessionState.CANCELLED, vm.uiState.value.sessionState)
        assertEquals(1, native.transcribeCalls)
    }

    @Test
    fun nativeErrorIsReportedWithoutFabricatingTranscript() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = FakeAudioEngine()
        val native = FakeWhisperNative(
            transcribeCode = WhisperNativeBridge.TRANSCRIBE_ERROR,
            errMsg = "Native whisper_full failed (code=-1)."
        )
        val vm = SpeechRecognitionViewModel(
            audioEngine = engine,
            audioCoordinator = AudioCoordinator(),
            nativeBridge = native,
            ioDispatcher = dispatcher,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        assertTrue(vm.startListening(hasMicPermission = true, isModelReady = true))
        engine.pushFrames(ShortArray(16_000) { 3000 })
        assertTrue(vm.stopAndTranscribe())
        advanceUntilIdle()

        assertEquals(RecognitionSessionState.ERROR, vm.uiState.value.sessionState)
        assertEquals("", vm.uiState.value.transcriptText)
        assertNotNull(vm.uiState.value.errorMessage)
    }
}
