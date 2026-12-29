package com.nova.assistant.speech.asr

/**
 * Testable gateway abstracting the native whisper.cpp JNI bridge.
 */
interface WhisperNativeGateway {
    fun loadLibrary(): Boolean
    fun isLibraryLoaded(): Boolean
    fun initialize(defaultThreads: Int): Boolean
    fun getStatusCode(): Int
    fun getWhisperVersion(): String
    fun getPinnedRevision(): String
    fun getBuildVariant(): String
    fun getCompiledOptimizations(): String
    fun getBackendInfo(): String
    fun getCpuFeatures(): String
    fun getFallbackStatus(): String
    fun isFallbackRequired(): Boolean
    fun getActiveKernelInfo(): String
    fun getModelDataType(): String
    fun getSystemInfo(): String
    fun setThreadCount(threadCount: Int): Boolean
    fun getConfiguredThreads(): Int
    fun loadModel(modelPath: String): Boolean
    fun unloadModel()
    fun isModelLoaded(): Boolean
    fun isMultilingual(): Boolean
    fun getModelType(): String
    fun getModelVocabSize(): Int
    fun getModelAudioCtx(): Int
    fun transcribe(pcmSamples: FloatArray, sampleCount: Int, languageCode: String): Int
    fun getLastTranscriptText(): String
    fun getLastDetectedLanguage(): String
    fun getLastSegmentCount(): Int
    fun getLastMaxNoSpeechProb(): Float
    fun getInferenceProgress(): Int
    fun getLastInferenceDurationMs(): Long
    fun getLastMelMs(): Double
    fun getLastEncodeMs(): Double
    fun getLastDecodeMs(): Double
    fun getLastBatchdMs(): Double
    fun getLastPromptMs(): Double
    fun getLastSampleMs(): Double
    fun getLastExtractMs(): Double
    fun clearLastTranscript()
    fun requestCancel()
    fun getLastError(): String
    fun release()
}

/**
 * Real JNI bridge backed by libnova_whisper.so.
 *
 * R8 note: keep rules in app/src/main/keepRules/rules.keep preserve this class
 * and all native method signatures.
 *
 * Important: [release] frees any native WhisperEngine instance and model context,
 * but Android's dynamic linker does not unload the shared library (.so) from process memory.
 */
object WhisperNativeBridge : WhisperNativeGateway {

    @Volatile
    private var libraryLoaded: Boolean = false

    @Volatile
    private var loadAttemptFailed: Boolean = false

    override fun loadLibrary(): Boolean {
        if (libraryLoaded) return true
        return synchronized(this) {
            if (libraryLoaded) return@synchronized true
            try {
                System.loadLibrary(WhisperConfig.NATIVE_LIB_NAME)
                libraryLoaded = true
                loadAttemptFailed = false
                true
            } catch (_: UnsatisfiedLinkError) {
                libraryLoaded = false
                loadAttemptFailed = true
                false
            } catch (_: SecurityException) {
                libraryLoaded = false
                loadAttemptFailed = true
                false
            }
        }
    }

    override fun isLibraryLoaded(): Boolean = libraryLoaded

    override fun initialize(defaultThreads: Int): Boolean {
        if (!loadLibrary()) return false
        return nativeInitialize(defaultThreads)
    }

    override fun getStatusCode(): Int {
        if (!libraryLoaded) return STATUS_NOT_INITIALIZED
        return nativeGetStatusCode()
    }

    override fun getWhisperVersion(): String =
        if (libraryLoaded) nativeGetWhisperVersion() else "Unavailable"

    override fun getPinnedRevision(): String =
        if (libraryLoaded) nativeGetPinnedRevision()
        else "${WhisperConfig.PINNED_TAG} (${WhisperConfig.PINNED_COMMIT_SHORT})"

    override fun getBuildVariant(): String =
        if (libraryLoaded) nativeGetBuildVariant() else ArmBuildVariant.ARM0_PORTABLE.label

    override fun getCompiledOptimizations(): String =
        if (libraryLoaded) nativeGetCompiledOptimizations() else "Unavailable"

    override fun getBackendInfo(): String =
        if (libraryLoaded) nativeGetBackendInfo() else WhisperConfig.CPU_BACKEND_LABEL

    override fun getCpuFeatures(): String =
        if (libraryLoaded) nativeGetCpuFeatures() else "Unavailable"

    override fun getFallbackStatus(): String =
        if (libraryLoaded) nativeGetFallbackStatus() else "Not initialized"

    override fun isFallbackRequired(): Boolean =
        libraryLoaded && nativeIsFallbackRequired()

    override fun getActiveKernelInfo(): String =
        if (libraryLoaded) nativeGetActiveKernelInfo() else "Not loaded"

    override fun getModelDataType(): String =
        if (libraryLoaded) nativeGetModelDataType() else "Not loaded"

    override fun getSystemInfo(): String =
        if (libraryLoaded) nativeGetSystemInfo() else "Unavailable"

    override fun setThreadCount(threadCount: Int): Boolean =
        libraryLoaded && nativeSetThreadCount(threadCount)

    override fun getConfiguredThreads(): Int =
        if (libraryLoaded) nativeGetConfiguredThreads() else 0

    override fun loadModel(modelPath: String): Boolean =
        libraryLoaded && nativeLoadModel(modelPath)

    override fun unloadModel() {
        if (libraryLoaded) nativeUnloadModel()
    }

    override fun isModelLoaded(): Boolean =
        libraryLoaded && nativeIsModelLoaded()

    override fun isMultilingual(): Boolean =
        libraryLoaded && nativeIsMultilingual()

    override fun getModelType(): String =
        if (libraryLoaded) nativeGetModelType() else "Not loaded"

    override fun getModelVocabSize(): Int =
        if (libraryLoaded) nativeGetModelVocabSize() else 0

    override fun getModelAudioCtx(): Int =
        if (libraryLoaded) nativeGetModelAudioCtx() else 0

    override fun transcribe(pcmSamples: FloatArray, sampleCount: Int, languageCode: String): Int {
        if (!libraryLoaded) return TRANSCRIBE_NOT_READY
        return nativeTranscribe(pcmSamples, sampleCount, languageCode)
    }

    override fun getLastTranscriptText(): String =
        if (libraryLoaded) nativeGetLastTranscriptText() else ""

    override fun getLastDetectedLanguage(): String =
        if (libraryLoaded) nativeGetLastDetectedLanguage() else ""

    override fun getLastSegmentCount(): Int =
        if (libraryLoaded) nativeGetLastSegmentCount() else 0

    override fun getLastMaxNoSpeechProb(): Float =
        if (libraryLoaded) nativeGetLastMaxNoSpeechProb() else 0f

    override fun getInferenceProgress(): Int =
        if (libraryLoaded) nativeGetInferenceProgress() else -1

    override fun getLastInferenceDurationMs(): Long =
        if (libraryLoaded) nativeGetLastInferenceDurationMs() else 0L

    override fun getLastMelMs(): Double = if (libraryLoaded) nativeGetLastMelMs() else 0.0
    override fun getLastEncodeMs(): Double = if (libraryLoaded) nativeGetLastEncodeMs() else 0.0
    override fun getLastDecodeMs(): Double = if (libraryLoaded) nativeGetLastDecodeMs() else 0.0
    override fun getLastBatchdMs(): Double = if (libraryLoaded) nativeGetLastBatchdMs() else 0.0
    override fun getLastPromptMs(): Double = if (libraryLoaded) nativeGetLastPromptMs() else 0.0
    override fun getLastSampleMs(): Double = if (libraryLoaded) nativeGetLastSampleMs() else 0.0
    override fun getLastExtractMs(): Double = if (libraryLoaded) nativeGetLastExtractMs() else 0.0

    override fun clearLastTranscript() {
        if (libraryLoaded) nativeClearLastTranscript()
    }

    override fun requestCancel() {
        if (libraryLoaded) nativeRequestCancel()
    }

    override fun getLastError(): String = when {
        libraryLoaded -> nativeGetLastError()
        loadAttemptFailed -> "Failed to load lib${WhisperConfig.NATIVE_LIB_NAME}.so"
        else -> ""
    }

    override fun release() {
        if (libraryLoaded) {
            nativeRelease()
        }
    }

    // Native entry points — names must stay aligned with nova_whisper_jni.cpp.
    private external fun nativeInitialize(defaultThreads: Int): Boolean
    private external fun nativeGetStatusCode(): Int
    private external fun nativeGetWhisperVersion(): String
    private external fun nativeGetPinnedRevision(): String
    private external fun nativeGetBuildVariant(): String
    private external fun nativeGetCompiledOptimizations(): String
    private external fun nativeGetBackendInfo(): String
    private external fun nativeGetCpuFeatures(): String
    private external fun nativeGetFallbackStatus(): String
    private external fun nativeIsFallbackRequired(): Boolean
    private external fun nativeGetActiveKernelInfo(): String
    private external fun nativeGetModelDataType(): String
    private external fun nativeGetSystemInfo(): String
    private external fun nativeSetThreadCount(threadCount: Int): Boolean
    private external fun nativeGetConfiguredThreads(): Int
    private external fun nativeLoadModel(modelPath: String): Boolean
    private external fun nativeUnloadModel()
    private external fun nativeIsModelLoaded(): Boolean
    private external fun nativeIsMultilingual(): Boolean
    private external fun nativeGetModelType(): String
    private external fun nativeGetModelVocabSize(): Int
    private external fun nativeGetModelAudioCtx(): Int
    private external fun nativeTranscribe(pcmSamples: FloatArray, sampleCount: Int, languageCode: String): Int
    private external fun nativeGetLastTranscriptText(): String
    private external fun nativeGetLastDetectedLanguage(): String
    private external fun nativeGetLastSegmentCount(): Int
    private external fun nativeGetLastMaxNoSpeechProb(): Float
    private external fun nativeGetInferenceProgress(): Int
    private external fun nativeGetLastInferenceDurationMs(): Long
    private external fun nativeGetLastMelMs(): Double
    private external fun nativeGetLastEncodeMs(): Double
    private external fun nativeGetLastDecodeMs(): Double
    private external fun nativeGetLastBatchdMs(): Double
    private external fun nativeGetLastPromptMs(): Double
    private external fun nativeGetLastSampleMs(): Double
    private external fun nativeGetLastExtractMs(): Double
    private external fun nativeClearLastTranscript()
    private external fun nativeRequestCancel()
    private external fun nativeGetLastError(): String
    private external fun nativeRelease()

    const val STATUS_NOT_INITIALIZED = 0
    const val STATUS_NATIVE_READY = 1
    const val STATUS_MODEL_MISSING = 2
    const val STATUS_MODEL_LOADING = 3
    const val STATUS_MODEL_READY = 4
    const val STATUS_TRANSCRIBING = 5
    const val STATUS_CANCELLED = 6
    const val STATUS_ERROR = 7
    const val STATUS_RELEASED = 8

    const val TRANSCRIBE_SUCCESS = 0
    const val TRANSCRIBE_NO_SPEECH = 1
    const val TRANSCRIBE_CANCELLED = 2
    const val TRANSCRIBE_ERROR = 3
    const val TRANSCRIBE_NOT_READY = 4
    const val TRANSCRIBE_BUSY = 5
    const val TRANSCRIBE_INVALID_INPUT = 6
}
