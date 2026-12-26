package com.nova.assistant.diagnostics

import com.nova.assistant.core.AppRuntimeMode
import com.nova.assistant.core.DiagnosticsFormatting
import com.nova.assistant.core.EngineStatus

enum class PermissionState(val label: String) {
    GRANTED("Granted"),
    NOT_GRANTED("Not granted"),
    UNAVAILABLE(DiagnosticsFormatting.UNAVAILABLE)
}

enum class ThermalState(val label: String) {
    NONE("Nominal"),
    LIGHT("Light"),
    MODERATE("Moderate"),
    SEVERE("Severe"),
    CRITICAL("Critical"),
    EMERGENCY("Emergency"),
    SHUTDOWN("Shutdown"),
    UNAVAILABLE(DiagnosticsFormatting.UNAVAILABLE)
}

enum class ChargingState(val label: String) {
    CHARGING("Charging"),
    DISCHARGING("Discharging"),
    FULL("Full"),
    NOT_CHARGING("Not charging"),
    UNAVAILABLE(DiagnosticsFormatting.UNAVAILABLE)
}

/**
 * Immutable snapshot of live, non-identifying device diagnostics.
 * Contains zero serial numbers, IMEIs, Android IDs, or hardcoded baseline values.
 */
data class HardwareDiagnosticsSnapshot(
    val capturedAtMillis: Long,
    val manufacturer: String?,
    val model: String?,
    val androidRelease: String?,
    val apiLevel: Int,
    val cpuArchitecture: String?,
    val processorCount: Int?,
    val socManufacturer: String?,
    val socModel: String?,
    val advertisedMemoryBytes: Long?,
    val kernelTotalMemoryBytes: Long?,
    val availableMemoryBytes: Long?,
    val lowMemory: Boolean?,
    val lowMemoryThresholdBytes: Long?,
    val availableInternalStorageBytes: Long?,
    val totalInternalStorageBytes: Long?,
    val batteryPercent: Int?,
    val chargingState: ChargingState,
    val thermalState: ThermalState,
    val microphonePermission: PermissionState,
    val wakeWordEngineStatus: EngineStatus = EngineStatus.NOT_CONFIGURED,
    val speechRecognitionStatus: EngineStatus = EngineStatus.NOT_CONFIGURED,
    val localLlmStatus: EngineStatus = EngineStatus.NOT_CONFIGURED,
    val offlineTtsStatus: EngineStatus = EngineStatus.NOT_CONFIGURED
)

/**
 * Immutable presentation state consumed by the Compose diagnostics dashboard.
 */
data class DiagnosticsUiState(
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val runtimeMode: AppRuntimeMode = AppRuntimeMode.SIMULATION,
    val isRefreshing: Boolean = false,
    val refreshCount: Int = 0,
    val lastUpdatedLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val manufacturerLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val modelLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val androidVersionLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val cpuArchitectureLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val processorCountLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val socManufacturerLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val socModelLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val socSummaryLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val advertisedMemoryLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val kernelTotalMemoryLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val availableMemoryLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val memoryUsedFraction: Float? = null,
    val lowMemory: Boolean? = null,
    val lowMemoryLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val lowMemoryThresholdLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val availableStorageLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val totalStorageLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val storageUsedFraction: Float? = null,
    val batteryPercent: Int? = null,
    val batteryPercentLabel: String = DiagnosticsFormatting.UNAVAILABLE,
    val chargingState: ChargingState = ChargingState.UNAVAILABLE,
    val thermalState: ThermalState = ThermalState.UNAVAILABLE,
    val microphonePermission: PermissionState = PermissionState.UNAVAILABLE,
    val wakeWordStatus: EngineStatus = EngineStatus.NOT_CONFIGURED,
    val speechRecognitionStatus: EngineStatus = EngineStatus.NOT_CONFIGURED,
    val localLlmStatus: EngineStatus = EngineStatus.NOT_CONFIGURED,
    val offlineTtsStatus: EngineStatus = EngineStatus.NOT_CONFIGURED
) {
    companion object {
        fun fromSnapshot(
            snapshot: HardwareDiagnosticsSnapshot,
            appVersionName: String,
            appVersionCode: Int,
            refreshCount: Int
        ): DiagnosticsUiState {
            val androidRelease = DiagnosticsFormatting.formatTextOrUnavailable(snapshot.androidRelease)
            val androidVersionText = if (androidRelease == DiagnosticsFormatting.UNAVAILABLE) {
                "API ${snapshot.apiLevel}"
            } else {
                "Android $androidRelease (API ${snapshot.apiLevel})"
            }
            val coresText = if (snapshot.processorCount != null && snapshot.processorCount > 0) {
                "${snapshot.processorCount} logical cores"
            } else {
                DiagnosticsFormatting.UNAVAILABLE
            }
            val mfg = DiagnosticsFormatting.formatTextOrUnavailable(snapshot.manufacturer)
            val model = DiagnosticsFormatting.formatTextOrUnavailable(snapshot.model)
            val socMfg = DiagnosticsFormatting.formatTextOrUnavailable(snapshot.socManufacturer)
            val socModel = DiagnosticsFormatting.formatTextOrUnavailable(snapshot.socModel)

            return DiagnosticsUiState(
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                runtimeMode = AppRuntimeMode.SIMULATION,
                isRefreshing = false,
                refreshCount = refreshCount,
                lastUpdatedLabel = DiagnosticsFormatting.formatTimestamp(snapshot.capturedAtMillis),
                manufacturerLabel = mfg,
                modelLabel = model,
                androidVersionLabel = androidVersionText,
                cpuArchitectureLabel = DiagnosticsFormatting.formatTextOrUnavailable(snapshot.cpuArchitecture),
                processorCountLabel = coresText,
                socManufacturerLabel = socMfg,
                socModelLabel = socModel,
                socSummaryLabel = DiagnosticsFormatting.formatSocSummary(
                    snapshot.socManufacturer,
                    snapshot.socModel
                ),
                advertisedMemoryLabel = DiagnosticsFormatting.formatGiB(snapshot.advertisedMemoryBytes),
                kernelTotalMemoryLabel = DiagnosticsFormatting.formatGiB(snapshot.kernelTotalMemoryBytes),
                availableMemoryLabel = DiagnosticsFormatting.formatGiB(snapshot.availableMemoryBytes),
                memoryUsedFraction = DiagnosticsFormatting.calculateUsedFraction(
                    snapshot.kernelTotalMemoryBytes,
                    snapshot.availableMemoryBytes
                ),
                lowMemory = snapshot.lowMemory,
                lowMemoryLabel = DiagnosticsFormatting.formatLowMemoryStatus(snapshot.lowMemory),
                lowMemoryThresholdLabel = DiagnosticsFormatting.formatMemoryBytesAdaptive(
                    snapshot.lowMemoryThresholdBytes
                ),
                availableStorageLabel = DiagnosticsFormatting.formatStorageGB(
                    snapshot.availableInternalStorageBytes
                ),
                totalStorageLabel = DiagnosticsFormatting.formatStorageGB(
                    snapshot.totalInternalStorageBytes
                ),
                storageUsedFraction = DiagnosticsFormatting.calculateUsedFraction(
                    snapshot.totalInternalStorageBytes,
                    snapshot.availableInternalStorageBytes
                ),
                batteryPercent = snapshot.batteryPercent?.takeIf { it in 0..100 },
                batteryPercentLabel = DiagnosticsFormatting.formatBatteryPercent(snapshot.batteryPercent),
                chargingState = snapshot.chargingState,
                thermalState = snapshot.thermalState,
                microphonePermission = snapshot.microphonePermission,
                wakeWordStatus = snapshot.wakeWordEngineStatus,
                speechRecognitionStatus = snapshot.speechRecognitionStatus,
                localLlmStatus = snapshot.localLlmStatus,
                offlineTtsStatus = snapshot.offlineTtsStatus
            )
        }
    }
}
