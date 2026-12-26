package com.nova.assistant.models

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nova.assistant.core.Clock
import com.nova.assistant.core.SystemClockProvider
import com.nova.assistant.speech.asr.WhisperNativeGateway
import com.nova.assistant.speech.asr.WhisperSpeechRecognizer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Provides runtime system, PSS/RSS, native heap, and Java heap memory snapshots.
 */
interface ModelMemoryProvider {
    fun readSnapshot(): ModelMemorySnapshot
}

class AndroidModelMemoryProvider(
    context: Context
) : ModelMemoryProvider {

    private val activityManager =
        context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    override fun readSnapshot(): ModelMemorySnapshot {
        val memInfo = ActivityManager.MemoryInfo()
        val hasSys = try {
            if (activityManager != null) {
                activityManager.getMemoryInfo(memInfo)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }

        val info = Debug.MemoryInfo()
        val hasDebugMem = try {
            Debug.getMemoryInfo(info)
            true
        } catch (_: Throwable) {
            false
        }

        val pssKb = if (hasDebugMem) info.totalPss.toLong().takeIf { it >= 0L } else null
        val realRssKb = readProcStatusVmRssKb()
        val nativeHeap = try {
            Debug.getNativeHeapAllocatedSize().takeIf { it >= 0L }
        } catch (_: Throwable) {
            null
        }
        val runtime = Runtime.getRuntime()
        val javaUsed = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)

        return ModelMemorySnapshot(
            availableSystemBytes = if (hasSys) memInfo.availMem else null,
            totalSystemBytes = if (hasSys) memInfo.totalMem else null,
            novaPssKb = pssKb,
            novaRssKb = realRssKb,
            nativeHeapAllocatedBytes = nativeHeap,
            javaHeapUsedBytes = javaUsed
        )
    }

    private fun readProcStatusVmRssKb(): Long? = try {
        java.io.File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmRSS:") }
                ?.substringAfter("VmRSS:")
                ?.trim()
                ?.substringBefore(' ')
                ?.toLongOrNull()
        }
    } catch (_: Throwable) {
        null
    }
}

/**
 * Coordinates offline model import, streaming verification, native Whisper loading/unloading,
 * removal confirmation, and 5-cycle memory benchmarking.
 *
 * Guarantees:
 * - Never auto-loads a model on startup.
 * - Rejects concurrent/duplicate import, verify, load, unload, and remove operations.
 * - Uses a monotonic generation counter so stale async callbacks never overwrite newer state.
 * - Cleans abandoned temporary files on startup.
 * - Preserves existing verified model files when replacement imports fail or are cancelled.
 */
class ModelManagementViewModel(
    private val storage: ModelStorage,
    private val importer: ModelImporter,
    private val nativeBridge: WhisperNativeGateway,
    private val recognizer: WhisperSpeechRecognizer,
    private val memoryProvider: ModelMemoryProvider,
    private val descriptor: ModelDescriptor = ModelRegistry.WHISPER_BASE_MULTILINGUAL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = SystemClockProvider,
    private val scopeOverride: CoroutineScope? = null
) : ViewModel() {

    private val workScope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    private val busyGuard = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    private var activeJob: Job? = null

    private val _uiState = MutableStateFlow(ModelManagementUiState(descriptor = descriptor))
    val uiState: StateFlow<ModelManagementUiState> = _uiState.asStateFlow()

    init {
        restoreInstalledStateOnStartup()
    }

    /**
     * Inspects app-private storage on startup/recreation and cleans abandoned temp files.
     * NEVER loads the model into RAM automatically.
     */
    fun restoreInstalledStateOnStartup() {
        storage.cleanupTempFiles(descriptor)
        val modelFile = storage.modelFile(descriptor)
        val metadata = storage.readMetadata(descriptor)
        val isLoaded = nativeBridge.isLibraryLoaded() && nativeBridge.isModelLoaded()
        val mem = memoryProvider.readSnapshot()
        val usage = storage.storageUsageBytes(descriptor)
        val availStorage = storage.availableBytes()

        if (modelFile.exists() && metadata != null &&
            metadata.modelId == descriptor.id &&
            metadata.sizeBytes == modelFile.length() &&
            ModelIntegrityVerifier.constantTimeEqualsHex(metadata.verifiedSha256, descriptor.expectedSha256)
        ) {
            _uiState.value = _uiState.value.copy(
                lifecycleState = if (isLoaded) ModelLifecycleState.READY else ModelLifecycleState.INSTALLED,
                installState = ModelInstallState.INSTALLED,
                isLoadedInMemory = isLoaded,
                importStatusLabel = "Imported (${descriptor.canonicalFileName})",
                verificationStatusLabel = "Verified (metadata matched)",
                sha256StatusLabel = "${metadata.verifiedSha256.take(16)}… (PASS)",
                installedSizeBytes = modelFile.length(),
                storageUsageBytes = usage,
                availableStorageBytes = availStorage,
                nativeEngineStatusLabel = recognizer.uiState.value.engineState.label,
                configuredThreads = nativeBridge.getConfiguredThreads(),
                loadedModelInfo = if (isLoaded) readLoadedModelInfo() else LoadedModelInfo(),
                memorySnapshot = mem,
                statusMessage = if (isLoaded) {
                    "Verified model already loaded in native memory."
                } else {
                    "Verified model installed on disk (unloaded). Tap Load Model to initialize context."
                },
                errorMessage = null
            )
        } else {
            _uiState.value = _uiState.value.copy(
                lifecycleState = ModelLifecycleState.NOT_INSTALLED,
                installState = ModelInstallState.NOT_INSTALLED,
                isLoadedInMemory = false,
                importStatusLabel = "Not imported",
                verificationStatusLabel = "Not verified",
                sha256StatusLabel = "Pending import",
                installedSizeBytes = 0L,
                storageUsageBytes = usage,
                availableStorageBytes = availStorage,
                nativeEngineStatusLabel = recognizer.uiState.value.engineState.label,
                configuredThreads = nativeBridge.getConfiguredThreads(),
                loadedModelInfo = LoadedModelInfo(),
                memorySnapshot = mem,
                statusMessage = "No verified model installed. Use Import Model to select ggml-base.bin.",
                errorMessage = null
            )
        }
    }

    fun refreshDiagnostics() {
        val modelFile = storage.modelFile(descriptor)
        val isLoaded = nativeBridge.isLibraryLoaded() && nativeBridge.isModelLoaded()
        val prev = _uiState.value
        val nextLifecycle = when {
            prev.isBusy -> prev.lifecycleState
            isLoaded -> ModelLifecycleState.READY
            prev.isInstalledOnDisk -> ModelLifecycleState.INSTALLED
            prev.lifecycleState == ModelLifecycleState.ERROR -> ModelLifecycleState.ERROR
            else -> ModelLifecycleState.NOT_INSTALLED
        }
        _uiState.value = prev.copy(
            lifecycleState = nextLifecycle,
            nativeEngineStatusLabel = recognizer.uiState.value.engineState.label,
            configuredThreads = nativeBridge.getConfiguredThreads(),
            isLoadedInMemory = isLoaded,
            loadedModelInfo = if (isLoaded) readLoadedModelInfo() else LoadedModelInfo(),
            installedSizeBytes = if (modelFile.exists()) modelFile.length() else 0L,
            storageUsageBytes = storage.storageUsageBytes(descriptor),
            availableStorageBytes = storage.availableBytes(),
            memorySnapshot = memoryProvider.readSnapshot()
        )
    }

    fun startImport(
        openStream: () -> InputStream?,
        reportedSizeBytes: Long? = null
    ): Boolean {
        if (!busyGuard.compareAndSet(false, true)) return false
        if (_uiState.value.isLoadedInMemory) {
            busyGuard.set(false)
            _uiState.value = _uiState.value.copy(
                errorMessage = "Unload the active model before replacing it."
            )
            return false
        }

        val myGen = generation.incrementAndGet()
        cancelRequested.set(false)
        val prevInstallState = _uiState.value.installState
        val prevLifecycle = _uiState.value.lifecycleState

        _uiState.value = _uiState.value.copy(
            lifecycleState = ModelLifecycleState.IMPORTING,
            installState = ModelInstallState.IMPORTING,
            importStatusLabel = "Copying from storage...",
            verificationStatusLabel = "Pending",
            sha256StatusLabel = "Computing while streaming...",
            bytesCopied = 0L,
            totalImportBytes = reportedSizeBytes?.takeIf { it > 0L } ?: descriptor.expectedSizeBytes,
            isBusy = true,
            errorMessage = null,
            statusMessage = "Streaming ${descriptor.canonicalFileName} into private storage..."
        )

        activeJob = workScope.launch {
            val result = withContext(ioDispatcher) {
                importer.importFromStream(
                    descriptor = descriptor,
                    openStream = openStream,
                    reportedSizeBytes = reportedSizeBytes,
                    isCancelled = { cancelRequested.get() },
                    onProgress = { progress ->
                        if (generation.get() == myGen) {
                            _uiState.value = _uiState.value.copy(
                                lifecycleState = progress.stage,
                                installState = if (progress.stage == ModelLifecycleState.VERIFYING) {
                                    ModelInstallState.VERIFYING
                                } else {
                                    ModelInstallState.IMPORTING
                                },
                                bytesCopied = progress.bytesCopied,
                                totalImportBytes = progress.totalBytes,
                                verificationStatusLabel = if (progress.stage == ModelLifecycleState.VERIFYING) {
                                    "Checking size & SHA-256..."
                                } else {
                                    "Pending"
                                }
                            )
                        }
                    }
                )
            }

            if (generation.get() != myGen) return@launch
            busyGuard.set(false)

            when (result) {
                is ImportResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        lifecycleState = ModelLifecycleState.INSTALLED,
                        installState = ModelInstallState.INSTALLED,
                        importStatusLabel = "Imported (${descriptor.canonicalFileName})",
                        verificationStatusLabel = "Verified OK",
                        sha256StatusLabel = "${result.record.verifiedSha256.take(16)}… (PASS)",
                        bytesCopied = result.record.sizeBytes,
                        totalImportBytes = result.record.sizeBytes,
                        installedSizeBytes = result.record.sizeBytes,
                        storageUsageBytes = storage.storageUsageBytes(descriptor),
                        availableStorageBytes = storage.availableBytes(),
                        memorySnapshot = memoryProvider.readSnapshot(),
                        isBusy = false,
                        errorMessage = null,
                        statusMessage = "Model imported & SHA-256 verified. Tap Load Model to load into RAM."
                    )
                }

                is ImportResult.Cancelled -> {
                    val kept = prevInstallState == ModelInstallState.INSTALLED
                    _uiState.value = _uiState.value.copy(
                        lifecycleState = if (kept) prevLifecycle else ModelLifecycleState.NOT_INSTALLED,
                        installState = if (kept) ModelInstallState.INSTALLED else ModelInstallState.NOT_INSTALLED,
                        importStatusLabel = if (kept) "Import cancelled (existing preserved)" else "Import cancelled",
                        verificationStatusLabel = if (kept) "Verified (existing preserved)" else "Not verified",
                        sha256StatusLabel = if (kept) "${descriptor.expectedSha256.take(16)}… (PASS)" else "Cancelled",
                        bytesCopied = 0L,
                        isBusy = false,
                        storageUsageBytes = storage.storageUsageBytes(descriptor),
                        availableStorageBytes = storage.availableBytes(),
                        statusMessage = "Import cancelled. Temporary file cleaned.",
                        errorMessage = null
                    )
                }

                is ImportResult.Failure -> {
                    val kept = result.preservedExistingModel
                    _uiState.value = _uiState.value.copy(
                        lifecycleState = if (kept) ModelLifecycleState.INSTALLED else ModelLifecycleState.ERROR,
                        installState = if (kept) ModelInstallState.INSTALLED else ModelInstallState.ERROR,
                        importStatusLabel = if (kept) "Replacement rejected (existing preserved)" else "Import failed",
                        verificationStatusLabel = "FAILED",
                        sha256StatusLabel = if (kept) "Existing model preserved" else "Rejected",
                        bytesCopied = 0L,
                        isBusy = false,
                        storageUsageBytes = storage.storageUsageBytes(descriptor),
                        availableStorageBytes = storage.availableBytes(),
                        statusMessage = if (kept) "Replacement failed; existing verified model kept intact." else "Import rejected.",
                        errorMessage = result.reason
                    )
                }
            }
        }
        return true
    }

    fun cancelActiveImport() {
        if (_uiState.value.lifecycleState == ModelLifecycleState.IMPORTING ||
            _uiState.value.lifecycleState == ModelLifecycleState.VERIFYING
        ) {
            cancelRequested.set(true)
        }
    }

    fun verifyInstalledModel(): Boolean {
        if (!busyGuard.compareAndSet(false, true)) return false
        val modelFile = storage.modelFile(descriptor)
        if (!modelFile.exists()) {
            busyGuard.set(false)
            _uiState.value = _uiState.value.copy(
                lifecycleState = ModelLifecycleState.NOT_INSTALLED,
                installState = ModelInstallState.NOT_INSTALLED,
                errorMessage = "No installed model file found to verify."
            )
            return false
        }

        val myGen = generation.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            lifecycleState = ModelLifecycleState.VERIFYING,
            verificationStatusLabel = "Verifying SHA-256 on disk...",
            isBusy = true,
            errorMessage = null
        )

        activeJob = workScope.launch {
            val result = withContext(ioDispatcher) {
                ModelIntegrityVerifier.verifyFile(modelFile, descriptor)
            }
            if (generation.get() != myGen) return@launch
            busyGuard.set(false)
            val loadedNow = nativeBridge.isLibraryLoaded() && nativeBridge.isModelLoaded()
            when (result) {
                is IntegrityResult.Valid -> {
                    storage.writeMetadata(
                        descriptor,
                        ModelMetadataRecord(
                            modelId = descriptor.id,
                            revision = descriptor.revision,
                            sizeBytes = result.sizeBytes,
                            verifiedSha256 = result.sha256Hex,
                            verifiedAtEpochMs = clock.currentTimeMillis()
                        )
                    )
                    _uiState.value = _uiState.value.copy(
                        lifecycleState = if (loadedNow) ModelLifecycleState.READY else ModelLifecycleState.INSTALLED,
                        installState = ModelInstallState.INSTALLED,
                        verificationStatusLabel = "Verified OK",
                        sha256StatusLabel = "${result.sha256Hex.take(16)}… (PASS)",
                        isBusy = false,
                        errorMessage = null,
                        statusMessage = "SHA-256 verification passed (${result.sizeBytes} bytes)."
                    )
                }

                is IntegrityResult.Invalid -> {
                    _uiState.value = _uiState.value.copy(
                        lifecycleState = ModelLifecycleState.ERROR,
                        installState = ModelInstallState.ERROR,
                        verificationStatusLabel = "FAILED",
                        sha256StatusLabel = "Mismatch / Corrupt",
                        isBusy = false,
                        errorMessage = result.reason,
                        statusMessage = "Model integrity check failed. Remove and re-import."
                    )
                }
            }
        }
        return true
    }

    fun loadModel(): Boolean {
        if (!busyGuard.compareAndSet(false, true)) return false
        if (!_uiState.value.isInstalledOnDisk) {
            busyGuard.set(false)
            _uiState.value = _uiState.value.copy(
                errorMessage = "Import and verify ${descriptor.canonicalFileName} before loading."
            )
            return false
        }
        if (_uiState.value.isLoadedInMemory) {
            busyGuard.set(false)
            return false
        }

        val myGen = generation.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            lifecycleState = ModelLifecycleState.LOADING,
            isBusy = true,
            errorMessage = null,
            statusMessage = "Initializing native engine & loading ${descriptor.canonicalFileName}..."
        )

        activeJob = workScope.launch {
            val outcome = withContext(ioDispatcher) {
                loadModelInternal()
            }
            if (generation.get() != myGen) return@launch
            busyGuard.set(false)
            applyLoadOutcome(outcome)
        }
        return true
    }

    fun unloadModel(): Boolean {
        if (!busyGuard.compareAndSet(false, true)) return false
        if (!_uiState.value.isLoadedInMemory) {
            busyGuard.set(false)
            return false
        }

        val myGen = generation.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            lifecycleState = ModelLifecycleState.UNLOADING,
            isBusy = true,
            errorMessage = null,
            statusMessage = "Unloading Whisper model context (keeping file on disk)..."
        )

        activeJob = workScope.launch {
            val unloadMs = withContext(ioDispatcher) {
                val t0 = clock.currentTimeMillis()
                nativeBridge.unloadModel()
                (clock.currentTimeMillis() - t0).coerceAtLeast(0L)
            }
            if (generation.get() != myGen) return@launch
            busyGuard.set(false)
            val mem = memoryProvider.readSnapshot()
            _uiState.value = _uiState.value.copy(
                lifecycleState = if (_uiState.value.isInstalledOnDisk) {
                    ModelLifecycleState.INSTALLED
                } else {
                    ModelLifecycleState.NOT_INSTALLED
                },
                isLoadedInMemory = false,
                loadedModelInfo = LoadedModelInfo(),
                modelUnloadDurationMs = unloadMs,
                nativeEngineStatusLabel = recognizer.uiState.value.engineState.label,
                memorySnapshot = mem,
                isBusy = false,
                errorMessage = null,
                statusMessage = "Model unloaded in ${unloadMs} ms. Verified file retained on disk; .so remains mapped."
            )
        }
        return true
    }

    fun runLoadUnloadCycles(cycleCount: Int = 5): Boolean {
        if (!busyGuard.compareAndSet(false, true)) return false
        if (!_uiState.value.isInstalledOnDisk) {
            busyGuard.set(false)
            _uiState.value = _uiState.value.copy(errorMessage = "Install & verify model before running cycle test.")
            return false
        }
        val myGen = generation.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            lifecycleState = ModelLifecycleState.LOADING,
            isBusy = true,
            cycleMetrics = emptyList(),
            errorMessage = null,
            statusMessage = "Running $cycleCount load/unload cycles..."
        )

        activeJob = workScope.launch {
            val collected = mutableListOf<ModelCycleMetric>()
            var failureMessage: String? = null
            withContext(ioDispatcher) {
                if (nativeBridge.isLibraryLoaded() && nativeBridge.isModelLoaded()) {
                    nativeBridge.unloadModel()
                }
                for (i in 1..cycleCount) {
                    if (generation.get() != myGen) return@withContext
                    val loadOutcome = loadModelInternal()
                    if (!loadOutcome.success) {
                        failureMessage = loadOutcome.error
                        return@withContext
                    }
                    val pssLoaded = memoryProvider.readSnapshot().novaPssKb
                    val u0 = clock.currentTimeMillis()
                    nativeBridge.unloadModel()
                    val unloadMs = (clock.currentTimeMillis() - u0).coerceAtLeast(0L)
                    val pssUnloaded = memoryProvider.readSnapshot().novaPssKb
                    collected.add(
                        ModelCycleMetric(
                            cycleIndex = i,
                            loadDurationMs = loadOutcome.durationMs,
                            unloadDurationMs = unloadMs,
                            pssAfterLoadKb = pssLoaded,
                            pssAfterUnloadKb = pssUnloaded
                        )
                    )
                }
            }
            if (generation.get() != myGen) return@launch
            busyGuard.set(false)
            _uiState.value = _uiState.value.copy(
                lifecycleState = if (failureMessage == null) ModelLifecycleState.INSTALLED else ModelLifecycleState.ERROR,
                isLoadedInMemory = false,
                loadedModelInfo = LoadedModelInfo(),
                cycleMetrics = collected,
                modelLoadDurationMs = collected.lastOrNull()?.loadDurationMs,
                modelUnloadDurationMs = collected.lastOrNull()?.unloadDurationMs,
                memorySnapshot = memoryProvider.readSnapshot(),
                isBusy = false,
                errorMessage = failureMessage,
                statusMessage = if (failureMessage == null) {
                    "Completed $cycleCount load/unload cycles (left unloaded)."
                } else {
                    "Cycle test stopped due to error."
                }
            )
        }
        return true
    }

    fun requestRemoveConfirmation() {
        if (!_uiState.value.canRemove) return
        _uiState.value = _uiState.value.copy(isConfirmRemoveVisible = true)
    }

    fun dismissRemoveConfirmation() {
        _uiState.value = _uiState.value.copy(isConfirmRemoveVisible = false)
    }

    fun confirmRemoveInstalledModel(): Boolean {
        _uiState.value = _uiState.value.copy(isConfirmRemoveVisible = false)
        if (!busyGuard.compareAndSet(false, true)) return false
        val myGen = generation.incrementAndGet()
        activeJob = workScope.launch {
            val removed = withContext(ioDispatcher) {
                if (nativeBridge.isLibraryLoaded() && nativeBridge.isModelLoaded()) {
                    nativeBridge.unloadModel()
                }
                storage.removeInstalledModel(descriptor)
            }
            if (generation.get() != myGen) return@launch
            busyGuard.set(false)
            if (removed) {
                _uiState.value = _uiState.value.copy(
                    lifecycleState = ModelLifecycleState.NOT_INSTALLED,
                    installState = ModelInstallState.NOT_INSTALLED,
                    isLoadedInMemory = false,
                    importStatusLabel = "Not imported",
                    verificationStatusLabel = "Not verified",
                    sha256StatusLabel = "Pending import",
                    bytesCopied = 0L,
                    installedSizeBytes = 0L,
                    storageUsageBytes = storage.storageUsageBytes(descriptor),
                    availableStorageBytes = storage.availableBytes(),
                    loadedModelInfo = LoadedModelInfo(),
                    cycleMetrics = emptyList(),
                    memorySnapshot = memoryProvider.readSnapshot(),
                    isBusy = false,
                    errorMessage = null,
                    statusMessage = "Removed Nova's private copy. Your original source file was untouched."
                )
            } else {
                _uiState.value = _uiState.value.copy(
                    isBusy = false,
                    errorMessage = "Failed to remove installed model files."
                )
            }
        }
        return true
    }

    private data class LoadOutcome(
        val success: Boolean,
        val durationMs: Long,
        val info: LoadedModelInfo = LoadedModelInfo(),
        val error: String? = null
    )

    private fun loadModelInternal(): LoadOutcome {
        val modelFile = storage.modelFile(descriptor)
        val metadata = storage.readMetadata(descriptor)
        if (!modelFile.exists() || metadata == null ||
            !ModelIntegrityVerifier.constantTimeEqualsHex(metadata.verifiedSha256, descriptor.expectedSha256) ||
            modelFile.length() != descriptor.expectedSizeBytes
        ) {
            return LoadOutcome(
                success = false,
                durationMs = 0L,
                error = "Model file missing or metadata unverified. Refusing native load."
            )
        }

        if (!recognizer.initializeNative()) {
            return LoadOutcome(
                success = false,
                durationMs = 0L,
                error = recognizer.uiState.value.errorMessage ?: "Native engine initialization failed."
            )
        }

        val startMs = clock.currentTimeMillis()
        val ok = nativeBridge.loadModel(modelFile.absolutePath)
        val elapsedMs = (clock.currentTimeMillis() - startMs).coerceAtLeast(0L)
        return if (ok) {
            LoadOutcome(success = true, durationMs = elapsedMs, info = readLoadedModelInfo())
        } else {
            LoadOutcome(
                success = false,
                durationMs = elapsedMs,
                error = nativeBridge.getLastError().ifBlank { "Native whisper_init_from_file_with_params failed." }
            )
        }
    }

    private fun applyLoadOutcome(outcome: LoadOutcome) {
        val mem = memoryProvider.readSnapshot()
        if (outcome.success) {
            _uiState.value = _uiState.value.copy(
                lifecycleState = ModelLifecycleState.READY,
                isLoadedInMemory = true,
                loadedModelInfo = outcome.info,
                modelLoadDurationMs = outcome.durationMs,
                nativeEngineStatusLabel = "Model ready",
                configuredThreads = nativeBridge.getConfiguredThreads(),
                memorySnapshot = mem,
                isBusy = false,
                errorMessage = null,
                statusMessage = "Whisper model loaded in ${outcome.durationMs} ms (multilingual=${outcome.info.isMultilingual})."
            )
        } else {
            _uiState.value = _uiState.value.copy(
                lifecycleState = ModelLifecycleState.ERROR,
                isLoadedInMemory = false,
                loadedModelInfo = LoadedModelInfo(),
                modelLoadDurationMs = outcome.durationMs,
                nativeEngineStatusLabel = recognizer.uiState.value.engineState.label,
                memorySnapshot = mem,
                isBusy = false,
                errorMessage = outcome.error,
                statusMessage = "Model load failed. Verified file kept on disk."
            )
        }
    }

    private fun readLoadedModelInfo(): LoadedModelInfo = LoadedModelInfo(
        modelType = nativeBridge.getModelType(),
        isMultilingual = nativeBridge.isMultilingual(),
        vocabSize = nativeBridge.getModelVocabSize(),
        audioCtx = nativeBridge.getModelAudioCtx()
    )

    override fun onCleared() {
        cancelRequested.set(true)
        generation.incrementAndGet()
        activeJob?.cancel()
        if (nativeBridge.isLibraryLoaded() && nativeBridge.isModelLoaded()) {
            nativeBridge.unloadModel()
        }
        super.onCleared()
    }

    class Factory(
        private val storage: ModelStorage,
        private val importer: ModelImporter,
        private val nativeBridge: WhisperNativeGateway,
        private val recognizer: WhisperSpeechRecognizer,
        private val memoryProvider: ModelMemoryProvider
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ModelManagementViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return ModelManagementViewModel(
                storage = storage,
                importer = importer,
                nativeBridge = nativeBridge,
                recognizer = recognizer,
                memoryProvider = memoryProvider
            ) as T
        }
    }
}
