package com.nova.assistant.speech.asr

import com.nova.assistant.core.Clock
import com.nova.assistant.core.EngineStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperSpeechRecognizerTest {

    private class FakeClock(var nowMs: Long = 1_000L) : Clock {
        override fun currentTimeMillis(): Long = nowMs
    }

    private class FakeDiagnosticsProvider(
        var abi: String = "arm64-v8a",
        var cores: Int = 8,
        var mem: WhisperMemorySnapshot = WhisperMemorySnapshot(
            availableSystemBytes = 1_700_000_000L,
            totalSystemBytes = 7_660_000_000L,
            lowMemory = false,
            novaPssKb = 60_000L,
            nativeHeapAllocatedBytes = 8L * 1024L * 1024L
        )
    ) : WhisperDiagnosticsProvider {
        override fun deviceAbi(): String = abi
        override fun availableProcessors(): Int = cores
        override fun readMemorySnapshot(): WhisperMemorySnapshot = mem
    }

    private class FakeNativeGateway(
        var loadResult: Boolean = true,
        var initResult: Boolean = true,
        var initError: String = ""
    ) : WhisperNativeGateway {
        var loaded = false
        var initCalls = 0
        var releaseCalls = 0
        var unloadCalls = 0
        var threads = 0
        var lastErrorMsg = ""

        override fun loadLibrary(): Boolean {
            if (!loadResult) {
                lastErrorMsg = "Simulated UnsatisfiedLinkError"
                return false
            }
            loaded = true
            return true
        }

        override fun isLibraryLoaded(): Boolean = loaded

        override fun initialize(defaultThreads: Int): Boolean {
            initCalls += 1
            if (!initResult) {
                lastErrorMsg = initError.ifBlank { "Simulated init failure" }
                return false
            }
            threads = defaultThreads
            lastErrorMsg = ""
            return true
        }

        override fun getStatusCode(): Int =
            if (loaded && threads > 0) WhisperNativeBridge.STATUS_NATIVE_READY else WhisperNativeBridge.STATUS_NOT_INITIALIZED

        override fun getWhisperVersion(): String = "1.9.6"
        override fun getPinnedRevision(): String = "v1.9.6 (96ec4d9)"
        override fun getBuildVariant(): String = "ARM-0 (portable)"
        override fun getCompiledOptimizations(): String = "NEON, FMA, FP16_FORMAT_IEEE"
        override fun getBackendInfo(): String = "CPU (ggml portable arm64)"
        override fun getCpuFeatures(): String = "ASIMD, FPHP, ASIMDHP, ASIMDDP, I8MM, BF16"
        override fun getFallbackStatus(): String = "Portable baseline (no extra ISA required)"
        override fun isFallbackRequired(): Boolean = false
        override fun getActiveKernelInfo(): String = "Not loaded"
        override fun getModelDataType(): String = "Not loaded"
        override fun getSystemInfo(): String = "ARM64 CPU test"

        override fun setThreadCount(threadCount: Int): Boolean {
            if (threadCount !in 1..16) {
                lastErrorMsg = "Out of bounds"
                return false
            }
            threads = threadCount
            return true
        }

        override fun getConfiguredThreads(): Int = threads

        override fun loadModel(modelPath: String): Boolean {
            lastErrorMsg = "Model loading is disabled in Phase 1D.1 native foundation."
            return false
        }

        override fun unloadModel() {
            unloadCalls += 1
        }

        override fun isModelLoaded(): Boolean = false
        override fun isMultilingual(): Boolean = false
        override fun getModelType(): String = "Not loaded"
        override fun getModelVocabSize(): Int = 0
        override fun getModelAudioCtx(): Int = 0
        override fun transcribe(pcmSamples: FloatArray, sampleCount: Int, languageCode: String): Int =
            WhisperNativeBridge.TRANSCRIBE_NOT_READY
        override fun getLastTranscriptText(): String = ""
        override fun getLastDetectedLanguage(): String = ""
        override fun getLastSegmentCount(): Int = 0
        override fun getLastMaxNoSpeechProb(): Float = 0f
        override fun getInferenceProgress(): Int = -1
        override fun getLastInferenceDurationMs(): Long = 0L
        override fun getLastMelMs(): Double = 0.0
        override fun getLastEncodeMs(): Double = 0.0
        override fun getLastDecodeMs(): Double = 0.0
        override fun getLastBatchdMs(): Double = 0.0
        override fun getLastPromptMs(): Double = 0.0
        override fun getLastSampleMs(): Double = 0.0
        override fun getLastExtractMs(): Double = 0.0
        override fun clearLastTranscript() = Unit

        override fun requestCancel() = Unit
        override fun getLastError(): String = lastErrorMsg

        override fun release() {
            releaseCalls += 1
            threads = 0
        }
    }

    @Test
    fun initialStateDoesNotAutoLoadLibraryOrModel() {
        val fake = FakeNativeGateway()
        val recognizer = WhisperSpeechRecognizer(fake, FakeDiagnosticsProvider())
        val state = recognizer.uiState.value

        assertEquals(WhisperEngineState.NOT_INITIALIZED, state.engineState)
        assertEquals(NativeLibraryStatus.NOT_LOADED, state.nativeLibraryStatus)
        assertEquals(ModelAvailabilityStatus.NOT_INSTALLED, state.modelAvailability)
        assertEquals(EngineStatus.NOT_CONFIGURED, recognizer.status)
        assertFalse(fake.loaded)
        assertEquals(0, fake.initCalls)
    }

    @Test
    fun initializeSuccessTransitionsToNativeReadyAndMeasuresDuration() {
        val fake = FakeNativeGateway()
        val clock = FakeClock(500L)
        val diag = FakeDiagnosticsProvider()
        val recognizer = WhisperSpeechRecognizer(fake, diag, clock)

        clock.nowMs = 500L
        assertTrue(recognizer.initializeNative())
        val state = recognizer.uiState.value

        assertEquals(WhisperEngineState.NATIVE_READY, state.engineState)
        assertEquals(NativeLibraryStatus.LOADED, state.nativeLibraryStatus)
        assertEquals("1.9.6", state.whisperVersion)
        assertEquals("v1.9.6 (96ec4d9)", state.pinnedRevision)
        assertEquals(4, state.configuredThreads)
        assertEquals(ModelAvailabilityStatus.NOT_INSTALLED, state.modelAvailability)
        assertNotNull(state.memoryBeforeInit)
        assertNull(state.errorMessage)
        // EngineStatus remains NOT_CONFIGURED until a real model is loaded.
        assertEquals(EngineStatus.NOT_CONFIGURED, recognizer.status)
    }

    @Test
    fun missingNativeLibraryTransitionsToUnavailable() {
        val fake = FakeNativeGateway(loadResult = false)
        val recognizer = WhisperSpeechRecognizer(fake, FakeDiagnosticsProvider())

        assertFalse(recognizer.initializeNative())
        assertEquals(WhisperEngineState.UNAVAILABLE, recognizer.uiState.value.engineState)
        assertEquals(NativeLibraryStatus.UNAVAILABLE, recognizer.uiState.value.nativeLibraryStatus)
        assertEquals(EngineStatus.UNAVAILABLE, recognizer.status)
        assertNotNull(recognizer.uiState.value.errorMessage)
    }

    @Test
    fun initializationFailureTransitionsToError() {
        val fake = FakeNativeGateway(loadResult = true, initResult = false, initError = "Boom")
        val recognizer = WhisperSpeechRecognizer(fake, FakeDiagnosticsProvider())

        assertFalse(recognizer.initializeNative())
        assertEquals(WhisperEngineState.ERROR, recognizer.uiState.value.engineState)
        assertEquals(NativeLibraryStatus.LOADED, recognizer.uiState.value.nativeLibraryStatus)
        assertEquals(EngineStatus.ERROR, recognizer.status)
        assertEquals("Boom", recognizer.uiState.value.errorMessage)
    }

    @Test
    fun repeatedInitializationIsIdempotent() {
        val fake = FakeNativeGateway()
        val recognizer = WhisperSpeechRecognizer(fake, FakeDiagnosticsProvider())

        assertTrue(recognizer.initializeNative())
        assertTrue(recognizer.initializeNative())
        assertEquals(1, fake.initCalls)
        assertEquals(WhisperEngineState.NATIVE_READY, recognizer.uiState.value.engineState)
    }

    @Test
    fun missingModelHandlingAndUnloadKeepLibraryLoaded() {
        val fake = FakeNativeGateway()
        val recognizer = WhisperSpeechRecognizer(fake, FakeDiagnosticsProvider())
        assertTrue(recognizer.initializeNative())

        assertFalse(recognizer.requestModelLoad(""))
        assertEquals(WhisperEngineState.MODEL_MISSING, recognizer.uiState.value.engineState)
        assertEquals(ModelAvailabilityStatus.NOT_INSTALLED, recognizer.uiState.value.modelAvailability)

        assertFalse(recognizer.requestModelLoad("/nonexistent/ggml-base.bin"))
        assertEquals(WhisperEngineState.MODEL_MISSING, recognizer.uiState.value.engineState)

        recognizer.unloadModel()
        assertEquals(1, fake.unloadCalls)
        assertEquals(WhisperEngineState.NATIVE_READY, recognizer.uiState.value.engineState)
        assertEquals(NativeLibraryStatus.LOADED, recognizer.uiState.value.nativeLibraryStatus)
    }

    @Test
    fun threadConfigurationValidationEnforcesBoundsAndState() {
        val fake = FakeNativeGateway()
        val recognizer = WhisperSpeechRecognizer(fake, FakeDiagnosticsProvider())

        // Rejected before initialization.
        assertFalse(recognizer.configureThreadCount(4))
        assertTrue(recognizer.initializeNative())

        assertFalse(recognizer.configureThreadCount(0))
        assertFalse(recognizer.configureThreadCount(17))
        assertTrue(recognizer.configureThreadCount(6))
        assertEquals(6, recognizer.uiState.value.configuredThreads)
        assertEquals(4, WhisperConfig.recommendThreads(8))
        assertEquals(2, WhisperConfig.recommendThreads(4))
        assertEquals(1, WhisperConfig.recommendThreads(1))
    }

    @Test
    fun releaseNativeIsIdempotentAndAllowsReinitialization() {
        val fake = FakeNativeGateway()
        val recognizer = WhisperSpeechRecognizer(fake, FakeDiagnosticsProvider())
        assertTrue(recognizer.initializeNative())

        recognizer.releaseNative()
        assertEquals(WhisperEngineState.RELEASED, recognizer.uiState.value.engineState)
        assertEquals(0, recognizer.uiState.value.configuredThreads)
        assertEquals(1, fake.releaseCalls)

        // Calling release twice must stay safe and cleanly remain RELEASED.
        recognizer.releaseNative()
        assertEquals(WhisperEngineState.RELEASED, recognizer.uiState.value.engineState)

        // Reinitializing after release must work cleanly.
        assertTrue(recognizer.initializeNative())
        assertEquals(WhisperEngineState.NATIVE_READY, recognizer.uiState.value.engineState)
        assertEquals(2, fake.initCalls)
    }
}
