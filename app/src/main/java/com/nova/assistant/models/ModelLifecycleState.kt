package com.nova.assistant.models

import androidx.compose.runtime.Immutable

/**
 * Disk installation & verification state (independent of RAM residency).
 */
enum class ModelInstallState(val label: String) {
    NOT_INSTALLED("Not Installed"),
    IMPORTING("Importing"),
    VERIFYING("Verifying"),
    INSTALLED("Installed"),
    ERROR("Error")
}

/**
 * Unified lifecycle states required by Phase 1D.2.
 */
enum class ModelLifecycleState(val label: String) {
    NOT_INSTALLED("Not Installed"),
    IMPORTING("Importing"),
    VERIFYING("Verifying"),
    INSTALLED("Installed (Unloaded)"),
    LOADING("Loading"),
    READY("Ready (Loaded)"),
    UNLOADING("Unloading"),
    ERROR("Error")
}

@Immutable
data class ModelMetadataRecord(
    val modelId: String,
    val revision: String,
    val sizeBytes: Long,
    val verifiedSha256: String,
    val verifiedAtEpochMs: Long
)

@Immutable
data class LoadedModelInfo(
    val modelType: String = "Not loaded",
    val isMultilingual: Boolean = false,
    val vocabSize: Int = 0,
    val audioCtx: Int = 0
)

@Immutable
data class ModelMemorySnapshot(
    val availableSystemBytes: Long? = null,
    val totalSystemBytes: Long? = null,
    val novaPssKb: Long? = null,
    val novaRssKb: Long? = null,
    val nativeHeapAllocatedBytes: Long? = null,
    val javaHeapUsedBytes: Long? = null
)

@Immutable
data class ModelCycleMetric(
    val cycleIndex: Int,
    val loadDurationMs: Long,
    val unloadDurationMs: Long,
    val pssAfterLoadKb: Long?,
    val pssAfterUnloadKb: Long?
)

@Immutable
data class ModelManagementUiState(
    val descriptor: ModelDescriptor = ModelRegistry.WHISPER_BASE_MULTILINGUAL,
    val lifecycleState: ModelLifecycleState = ModelLifecycleState.NOT_INSTALLED,
    val installState: ModelInstallState = ModelInstallState.NOT_INSTALLED,
    val isLoadedInMemory: Boolean = false,
    val importStatusLabel: String = "Not imported",
    val verificationStatusLabel: String = "Not verified",
    val sha256StatusLabel: String = "Pending import",
    val bytesCopied: Long = 0L,
    val totalImportBytes: Long = 0L,
    val installedSizeBytes: Long = 0L,
    val storageUsageBytes: Long = 0L,
    val availableStorageBytes: Long? = null,
    val nativeEngineStatusLabel: String = "Not initialized",
    val modelLoadDurationMs: Long? = null,
    val modelUnloadDurationMs: Long? = null,
    val loadedModelInfo: LoadedModelInfo = LoadedModelInfo(),
    val configuredThreads: Int = 0,
    val memorySnapshot: ModelMemorySnapshot = ModelMemorySnapshot(),
    val cycleMetrics: List<ModelCycleMetric> = emptyList(),
    val isBusy: Boolean = false,
    val isConfirmRemoveVisible: Boolean = false,
    val statusMessage: String = "Select ggml-base.bin via Android file picker to import offline.",
    val errorMessage: String? = null
) {
    val importProgressFraction: Float?
        get() = if (totalImportBytes > 0L && bytesCopied >= 0L) {
            (bytesCopied.toDouble() / totalImportBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }

    val isInstalledOnDisk: Boolean
        get() = installState == ModelInstallState.INSTALLED

    val canImport: Boolean
        get() = !isBusy && !isLoadedInMemory

    val canVerify: Boolean
        get() = !isBusy && isInstalledOnDisk

    val canLoad: Boolean
        get() = !isBusy && isInstalledOnDisk && !isLoadedInMemory

    val canUnload: Boolean
        get() = !isBusy && isLoadedInMemory

    val canRemove: Boolean
        get() = !isBusy && isInstalledOnDisk
}
