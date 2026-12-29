package com.nova.assistant.speech.asr

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.nova.assistant.core.Clock
import com.nova.assistant.core.EngineStatus
import com.nova.assistant.core.SystemClockProvider
import com.nova.assistant.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Plain-Kotlin testable controller implementing [SpeechRecognizer] for the
 * Phase 1D.1 whisper.cpp native foundation.
 *
 * Does NOT load any model automatically on startup and never fabricates transcripts.
 */
class WhisperSpeechRecognizer(
    private val nativeBridge: WhisperNativeGateway,
    private val diagnosticsProvider: WhisperDiagnosticsProvider,
    private val clock: Clock = SystemClockProvider
) : SpeechRecognizer {

    private val _uiState = MutableStateFlow(createInitialState())
    val uiState: StateFlow<WhisperDiagnosticsUiState> = _uiState.asStateFlow()

    override val status: EngineStatus
        get() = when (_uiState.value.engineState) {
            WhisperEngineState.MODEL_READY,
            WhisperEngineState.TRANSCRIBING -> EngineStatus.READY
            WhisperEngineState.UNAVAILABLE -> EngineStatus.UNAVAILABLE
            WhisperEngineState.ERROR -> EngineStatus.ERROR
            else -> EngineStatus.NOT_CONFIGURED
        }

    private fun createInitialState(): WhisperDiagnosticsUiState {
        val abi = diagnosticsProvider.deviceAbi()
        val cores = diagnosticsProvider.availableProcessors()
        val mem = diagnosticsProvider.readMemorySnapshot()
        return WhisperDiagnosticsUiState(
            deviceAbi = abi,
            availableProcessors = cores,
            memoryCurrent = mem
        )
    }

    /**
     * Loads libnova_whisper.so and initializes native engine diagnostics state.
     * Safe and idempotent on repeated calls. Does NOT load any Whisper model file.
     */
    fun initializeNative(): Boolean {
        val current = _uiState.value
        if (current.engineState == WhisperEngineState.NATIVE_READY && nativeBridge.isLibraryLoaded()) {
            refreshDiagnostics()
            return true
        }

        val beforeMem = current.memoryBeforeInit ?: diagnosticsProvider.readMemorySnapshot()
        val recommendedThreads = WhisperConfig.recommendThreads(diagnosticsProvider.availableProcessors())
        val startMs = clock.currentTimeMillis()

        val loaded = nativeBridge.loadLibrary()
        if (!loaded) {
            _uiState.value = current.copy(
                nativeLibraryStatus = NativeLibraryStatus.UNAVAILABLE,
                engineState = WhisperEngineState.UNAVAILABLE,
                memoryBeforeInit = beforeMem,
                memoryCurrent = diagnosticsProvider.readMemorySnapshot(),
                statusMessage = "Native whisper library could not be loaded.",
                errorMessage = nativeBridge.getLastError()
                    .ifBlank { "UnsatisfiedLinkError loading lib${WhisperConfig.NATIVE_LIB_NAME}.so" }
            )
            return false
        }

        val initialized = nativeBridge.initialize(recommendedThreads)
        val elapsedMs = (clock.currentTimeMillis() - startMs).coerceAtLeast(0L)
        val afterMem = diagnosticsProvider.readMemorySnapshot()

        if (!initialized) {
            _uiState.value = current.copy(
                nativeLibraryStatus = NativeLibraryStatus.LOADED,
                buildVariant = nativeBridge.getBuildVariant(),
                compiledOptimizations = nativeBridge.getCompiledOptimizations(),
                backendInfo = nativeBridge.getBackendInfo(),
                cpuFeatures = nativeBridge.getCpuFeatures(),
                fallbackStatus = nativeBridge.getFallbackStatus(),
                fallbackRequired = nativeBridge.isFallbackRequired(),
                engineState = WhisperEngineState.ERROR,
                nativeInitDurationMs = elapsedMs,
                memoryBeforeInit = beforeMem,
                memoryCurrent = afterMem,
                statusMessage = if (nativeBridge.isFallbackRequired()) {
                    "CPU lacks required ISA features for this build. Use ARM-0 portable fallback."
                } else {
                    "Native library loaded, but engine initialization failed."
                },
                errorMessage = nativeBridge.getLastError().ifBlank { "Native initialize() returned false." }
            )
            return false
        }

        _uiState.value = current.copy(
            nativeLibraryStatus = NativeLibraryStatus.LOADED,
            whisperVersion = nativeBridge.getWhisperVersion(),
            pinnedRevision = nativeBridge.getPinnedRevision(),
            buildVariant = nativeBridge.getBuildVariant(),
            compiledOptimizations = nativeBridge.getCompiledOptimizations(),
            backendInfo = nativeBridge.getBackendInfo(),
            deviceAbi = diagnosticsProvider.deviceAbi(),
            availableProcessors = diagnosticsProvider.availableProcessors(),
            cpuFeatures = nativeBridge.getCpuFeatures(),
            fallbackStatus = nativeBridge.getFallbackStatus(),
            fallbackRequired = nativeBridge.isFallbackRequired(),
            activeKernelInfo = nativeBridge.getActiveKernelInfo(),
            modelDataType = nativeBridge.getModelDataType(),
            whisperSystemInfo = nativeBridge.getSystemInfo(),
            configuredThreads = nativeBridge.getConfiguredThreads(),
            nativeInitDurationMs = elapsedMs,
            modelAvailability = ModelAvailabilityStatus.NOT_INSTALLED,
            modelLoadingStatus = "Not loaded (model import deferred to Phase 1D.2)",
            engineState = WhisperEngineState.NATIVE_READY,
            memoryBeforeInit = beforeMem,
            memoryCurrent = afterMem,
            statusMessage = "Native library ready (${elapsedMs} ms). Model is not installed yet.",
            errorMessage = null
        )
        return true
    }

    fun configureThreadCount(threadCount: Int): Boolean {
        if (!WhisperConfig.isValidThreadCount(threadCount)) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Invalid thread count $threadCount (allowed: ${WhisperConfig.MIN_THREADS}..${WhisperConfig.MAX_THREADS})."
            )
            return false
        }
        val current = _uiState.value
        if (current.engineState != WhisperEngineState.NATIVE_READY &&
            current.engineState != WhisperEngineState.MODEL_MISSING
        ) {
            _uiState.value = current.copy(
                errorMessage = "Initialize the native engine before configuring threads."
            )
            return false
        }
        val applied = nativeBridge.setThreadCount(threadCount)
        if (!applied) {
            _uiState.value = current.copy(
                errorMessage = nativeBridge.getLastError().ifBlank { "Failed to apply thread count." }
            )
            return false
        }
        _uiState.value = current.copy(
            configuredThreads = nativeBridge.getConfiguredThreads(),
            errorMessage = null,
            statusMessage = "Configured native worker threads: $threadCount."
        )
        return true
    }

    /**
     * Prepared entry point for Phase 1D.2 model loading.
     * In Phase 1D.1 no model exists and this explicitly transitions to [WhisperEngineState.MODEL_MISSING].
     */
    fun requestModelLoad(modelPath: String?): Boolean {
        val current = _uiState.value
        if (current.engineState != WhisperEngineState.NATIVE_READY &&
            current.engineState != WhisperEngineState.MODEL_MISSING
        ) {
            _uiState.value = current.copy(
                errorMessage = "Initialize native library before checking model."
            )
            return false
        }
        val path = modelPath?.trim().orEmpty()
        if (path.isEmpty()) {
            _uiState.value = current.copy(
                engineState = WhisperEngineState.MODEL_MISSING,
                modelAvailability = ModelAvailabilityStatus.NOT_INSTALLED,
                modelLoadingStatus = "Not loaded — no model file provided",
                errorMessage = "Whisper model is not installed (import deferred to Phase 1D.2)."
            )
            return false
        }
        val ok = nativeBridge.loadModel(path)
        if (!ok) {
            _uiState.value = current.copy(
                engineState = WhisperEngineState.MODEL_MISSING,
                modelAvailability = ModelAvailabilityStatus.NOT_INSTALLED,
                modelLoadingStatus = "Not loaded (model loading disabled in Phase 1D.1)",
                errorMessage = nativeBridge.getLastError().ifBlank { "Model unavailable." }
            )
        }
        return ok
    }

    fun unloadModel() {
        nativeBridge.unloadModel()
        if (_uiState.value.engineState == WhisperEngineState.MODEL_MISSING ||
            _uiState.value.engineState == WhisperEngineState.MODEL_READY
        ) {
            _uiState.value = _uiState.value.copy(
                engineState = WhisperEngineState.NATIVE_READY,
                modelLoadingStatus = "Unloaded (native .so remains loaded in process)",
                memoryCurrent = diagnosticsProvider.readMemorySnapshot()
            )
        }
    }

    fun refreshDiagnostics() {
        val mem = diagnosticsProvider.readMemorySnapshot()
        val libStatus = when {
            nativeBridge.isLibraryLoaded() -> NativeLibraryStatus.LOADED
            _uiState.value.nativeLibraryStatus == NativeLibraryStatus.UNAVAILABLE -> NativeLibraryStatus.UNAVAILABLE
            else -> NativeLibraryStatus.NOT_LOADED
        }
        _uiState.value = _uiState.value.copy(
            nativeLibraryStatus = libStatus,
            deviceAbi = diagnosticsProvider.deviceAbi(),
            availableProcessors = diagnosticsProvider.availableProcessors(),
            memoryCurrent = mem,
            buildVariant = if (nativeBridge.isLibraryLoaded()) nativeBridge.getBuildVariant() else _uiState.value.buildVariant,
            compiledOptimizations = if (nativeBridge.isLibraryLoaded()) nativeBridge.getCompiledOptimizations() else _uiState.value.compiledOptimizations,
            backendInfo = if (nativeBridge.isLibraryLoaded()) nativeBridge.getBackendInfo() else _uiState.value.backendInfo,
            cpuFeatures = if (nativeBridge.isLibraryLoaded()) nativeBridge.getCpuFeatures() else _uiState.value.cpuFeatures,
            fallbackStatus = if (nativeBridge.isLibraryLoaded()) nativeBridge.getFallbackStatus() else _uiState.value.fallbackStatus,
            fallbackRequired = if (nativeBridge.isLibraryLoaded()) nativeBridge.isFallbackRequired() else _uiState.value.fallbackRequired,
            activeKernelInfo = if (nativeBridge.isLibraryLoaded()) nativeBridge.getActiveKernelInfo() else _uiState.value.activeKernelInfo,
            modelDataType = if (nativeBridge.isLibraryLoaded()) nativeBridge.getModelDataType() else _uiState.value.modelDataType
        )
    }

    /**
     * Idempotent cleanup releasing native engine instance and any model context.
     * Note: Android does not unload libnova_whisper.so itself from the process.
     */
    fun releaseNative() {
        if (nativeBridge.isLibraryLoaded()) {
            nativeBridge.release()
        }
        val mem = diagnosticsProvider.readMemorySnapshot()
        _uiState.value = _uiState.value.copy(
            engineState = WhisperEngineState.RELEASED,
            configuredThreads = 0,
            modelLoadingStatus = "Not loaded (native engine released; .so stays mapped in process)",
            memoryCurrent = mem,
            statusMessage = "Native engine resources released. Shared library remains mapped until process exit.",
            errorMessage = null
        )
    }
}

class WhisperDiagnosticsViewModel(
    val recognizer: WhisperSpeechRecognizer
) : ViewModel() {

    val uiState: StateFlow<WhisperDiagnosticsUiState> = recognizer.uiState

    fun initializeNative() {
        recognizer.initializeNative()
    }

    fun refreshDiagnostics() {
        recognizer.refreshDiagnostics()
    }

    fun releaseNative() {
        recognizer.releaseNative()
    }

    override fun onCleared() {
        recognizer.releaseNative()
        super.onCleared()
    }

    class Factory(
        private val nativeBridge: WhisperNativeGateway,
        private val diagnosticsProvider: WhisperDiagnosticsProvider
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(WhisperDiagnosticsViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return WhisperDiagnosticsViewModel(
                recognizer = WhisperSpeechRecognizer(
                    nativeBridge = nativeBridge,
                    diagnosticsProvider = diagnosticsProvider
                )
            ) as T
        }
    }
}
