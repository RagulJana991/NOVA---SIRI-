package com.nova.assistant.speech.asr

import androidx.compose.runtime.Immutable

/**
 * Lifecycle states prepared for the offline whisper.cpp recognition engine.
 * Phase 1D.1 only enters states that are actually achieved (never fakes MODEL_READY or TRANSCRIBING).
 */
enum class WhisperEngineState(val label: String) {
    UNAVAILABLE("Unavailable"),
    NOT_INITIALIZED("Not initialized"),
    NATIVE_READY("Native ready"),
    MODEL_MISSING("Model missing"),
    MODEL_LOADING("Model loading"),
    MODEL_READY("Model ready"),
    TRANSCRIBING("Transcribing"),
    CANCELLED("Cancelled"),
    ERROR("Error"),
    RELEASED("Released")
}

enum class NativeLibraryStatus(val label: String) {
    NOT_LOADED("Not loaded"),
    LOADED("Loaded"),
    UNAVAILABLE("Unavailable")
}

enum class ModelAvailabilityStatus(val label: String) {
    NOT_INSTALLED("Not Installed")
}

@Immutable
data class WhisperMemorySnapshot(
    val availableSystemBytes: Long? = null,
    val totalSystemBytes: Long? = null,
    val lowMemory: Boolean? = null,
    val novaPssKb: Long? = null,
    val nativeHeapAllocatedBytes: Long? = null
)

@Immutable
data class WhisperDiagnosticsUiState(
    val recognitionEngineName: String = "whisper.cpp (offline CPU)",
    val nativeLibraryStatus: NativeLibraryStatus = NativeLibraryStatus.NOT_LOADED,
    val whisperVersion: String = "Not initialized",
    val pinnedRevision: String = "${WhisperConfig.PINNED_TAG} (${WhisperConfig.PINNED_COMMIT_SHORT})",
    val buildVariant: String = ArmBuildVariant.ARM0_PORTABLE.label,
    val compiledOptimizations: String = "Not initialized",
    val backendInfo: String = WhisperConfig.CPU_BACKEND_LABEL,
    val deviceAbi: String = "Unavailable",
    val availableProcessors: Int = 0,
    val cpuFeatures: String = "Not initialized",
    val fallbackStatus: String = "Not initialized",
    val fallbackRequired: Boolean = false,
    val activeKernelInfo: String = "Not loaded",
    val modelDataType: String = "Not loaded",
    val whisperSystemInfo: String = "Not initialized",
    val configuredThreads: Int = 0,
    val nativeInitDurationMs: Long? = null,
    val modelAvailability: ModelAvailabilityStatus = ModelAvailabilityStatus.NOT_INSTALLED,
    val modelLoadingStatus: String = "Not loaded (model import deferred to Phase 1D.2)",
    val engineState: WhisperEngineState = WhisperEngineState.NOT_INITIALIZED,
    val memoryBeforeInit: WhisperMemorySnapshot? = null,
    val memoryCurrent: WhisperMemorySnapshot = WhisperMemorySnapshot(),
    val statusMessage: String = "Tap Initialize Native Engine to load libnova_whisper.so (no model is loaded).",
    val errorMessage: String? = null
) {
    val canInitialize: Boolean
        get() = engineState != WhisperEngineState.NATIVE_READY &&
            engineState != WhisperEngineState.MODEL_LOADING &&
            engineState != WhisperEngineState.TRANSCRIBING

    val canRelease: Boolean
        get() = engineState == WhisperEngineState.NATIVE_READY ||
            engineState == WhisperEngineState.MODEL_MISSING ||
            engineState == WhisperEngineState.ERROR
}
