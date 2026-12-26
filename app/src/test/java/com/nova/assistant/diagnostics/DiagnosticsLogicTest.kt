package com.nova.assistant.diagnostics

import com.nova.assistant.core.AppRuntimeMode
import com.nova.assistant.core.DiagnosticsFormatting
import com.nova.assistant.core.EngineStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsLogicTest {

    @Test
    fun memoryUnitConversion_formatsGiBMiBAndStorageAccurately() {
        val sevenPointOneFourGiB = 7_487_348L * 1024L
        assertEquals("7.14 GiB", DiagnosticsFormatting.formatGiB(sevenPointOneFourGiB))
        assertEquals("512 MiB", DiagnosticsFormatting.formatMiB(512L * 1024L * 1024L))
        assertEquals("512 MiB", DiagnosticsFormatting.formatMemoryBytesAdaptive(512L * 1024L * 1024L))
        assertEquals("2.00 GiB", DiagnosticsFormatting.formatMemoryBytesAdaptive(2L * 1024L * 1024L * 1024L))
        assertEquals("114.0 GB", DiagnosticsFormatting.formatStorageGB(114_000_000_000L))
        assertEquals("64.50 GB", DiagnosticsFormatting.formatStorageGB(64_500_000_000L))

        assertEquals(DiagnosticsFormatting.UNAVAILABLE, DiagnosticsFormatting.formatGiB(null))
        assertEquals(DiagnosticsFormatting.UNAVAILABLE, DiagnosticsFormatting.formatGiB(-1L))
        assertEquals(DiagnosticsFormatting.UNAVAILABLE, DiagnosticsFormatting.formatMiB(-100L))
        assertEquals(DiagnosticsFormatting.UNAVAILABLE, DiagnosticsFormatting.formatStorageGB(null))
    }

    @Test
    fun missingDiagnosticValues_renderAsUnavailable() {
        val emptySnapshot = HardwareDiagnosticsSnapshot(
            capturedAtMillis = 0L,
            manufacturer = null,
            model = "   ",
            androidRelease = "unknown",
            apiLevel = 28,
            cpuArchitecture = "",
            processorCount = 0,
            socManufacturer = null,
            socModel = "UNKNOWN",
            advertisedMemoryBytes = null,
            kernelTotalMemoryBytes = null,
            availableMemoryBytes = -5L,
            lowMemory = null,
            lowMemoryThresholdBytes = null,
            availableInternalStorageBytes = null,
            totalInternalStorageBytes = null,
            batteryPercent = null,
            chargingState = ChargingState.UNAVAILABLE,
            thermalState = ThermalState.UNAVAILABLE,
            microphonePermission = PermissionState.UNAVAILABLE
        )

        val state = DiagnosticsUiState.fromSnapshot(
            snapshot = emptySnapshot,
            appVersionName = "0.1.0-phase1a",
            appVersionCode = 1,
            refreshCount = 1
        )

        assertEquals("Unavailable", state.lastUpdatedLabel)
        assertEquals("Unavailable", state.manufacturerLabel)
        assertEquals("Unavailable", state.modelLabel)
        assertEquals("API 28", state.androidVersionLabel)
        assertEquals("Unavailable", state.cpuArchitectureLabel)
        assertEquals("Unavailable", state.processorCountLabel)
        assertEquals("Unavailable", state.socManufacturerLabel)
        assertEquals("Unavailable", state.socModelLabel)
        assertEquals("Unavailable", state.socSummaryLabel)
        assertEquals("Unavailable", state.advertisedMemoryLabel)
        assertEquals("Unavailable", state.kernelTotalMemoryLabel)
        assertEquals("Unavailable", state.availableMemoryLabel)
        assertNull(state.memoryUsedFraction)
        assertEquals("Unavailable", state.lowMemoryLabel)
        assertEquals("Unavailable", state.lowMemoryThresholdLabel)
        assertEquals("Unavailable", state.availableStorageLabel)
        assertEquals("Unavailable", state.totalStorageLabel)
        assertNull(state.storageUsedFraction)
        assertEquals("Unavailable", state.batteryPercentLabel)
        assertEquals("Unavailable", state.chargingState.label)
        assertEquals("Unavailable", state.thermalState.label)
        assertEquals("Unavailable", state.microphonePermission.label)
    }

    @Test
    fun batteryPercentageCalculation_handlesValidAndInvalidInputs() {
        assertEquals(84, DiagnosticsFormatting.calculateBatteryPercent(84, 100))
        assertEquals(50, DiagnosticsFormatting.calculateBatteryPercent(500, 1000))
        assertEquals(0, DiagnosticsFormatting.calculateBatteryPercent(0, 100))
        assertEquals(100, DiagnosticsFormatting.calculateBatteryPercent(120, 100))
        assertNull(DiagnosticsFormatting.calculateBatteryPercent(-1, 100))
        assertNull(DiagnosticsFormatting.calculateBatteryPercent(50, 0))
        assertNull(DiagnosticsFormatting.calculateBatteryPercent(50, -10))

        assertEquals("84%", DiagnosticsFormatting.formatBatteryPercent(84))
        assertEquals("Unavailable", DiagnosticsFormatting.formatBatteryPercent(null))
        assertEquals("Unavailable", DiagnosticsFormatting.formatBatteryPercent(101))
    }

    @Test
    fun lowMemoryStatePresentation_andUsedFractionCalculation() {
        assertEquals("Normal", DiagnosticsFormatting.formatLowMemoryStatus(false))
        assertEquals("Low Memory", DiagnosticsFormatting.formatLowMemoryStatus(true))
        assertEquals("Unavailable", DiagnosticsFormatting.formatLowMemoryStatus(null))

        val fraction = DiagnosticsFormatting.calculateUsedFraction(
            totalBytes = 8_000L,
            availableBytes = 2_000L
        )
        assertEquals(0.75f, fraction!!, 0.0001f)
        assertEquals(0.0f, DiagnosticsFormatting.calculateUsedFraction(8_000L, 10_000L)!!, 0.0001f)
        assertNull(DiagnosticsFormatting.calculateUsedFraction(0L, 100L))
        assertNull(DiagnosticsFormatting.calculateUsedFraction(8_000L, -1L))

        val lowMemSnapshot = sampleSnapshot(availableBytes = 200L * 1024L * 1024L, lowMemory = true)
        val uiState = DiagnosticsUiState.fromSnapshot(lowMemSnapshot, "0.1.0-phase1a", 1, 1)
        assertTrue(uiState.lowMemory == true)
        assertEquals("Low Memory", uiState.lowMemoryLabel)
    }

    @Test
    fun diagnosticRefresh_updatesValuesAndIncrementsCount() {
        val snapshots = ArrayDeque(
            listOf(
                sampleSnapshot(availableBytes = 2L * 1024L * 1024L * 1024L, lowMemory = false, battery = 78),
                sampleSnapshot(availableBytes = 1L * 1024L * 1024L * 1024L, lowMemory = true, battery = 77)
            )
        )
        val viewModel = DiagnosticsViewModel(
            provider = DiagnosticsProvider { snapshots.removeFirst() },
            appVersionName = "0.1.0-phase1a",
            appVersionCode = 1
        )

        val initial = viewModel.uiState.value
        assertEquals(1, initial.refreshCount)
        assertEquals("2.00 GiB", initial.availableMemoryLabel)
        assertEquals("78%", initial.batteryPercentLabel)
        assertFalse(initial.lowMemory == true)
        assertFalse(initial.isRefreshing)

        viewModel.refreshDiagnostics()

        val refreshed = viewModel.uiState.value
        assertEquals(2, refreshed.refreshCount)
        assertEquals("1.00 GiB", refreshed.availableMemoryLabel)
        assertEquals("77%", refreshed.batteryPercentLabel)
        assertTrue(refreshed.lowMemory == true)
        assertFalse(refreshed.isRefreshing)
    }

    @Test
    fun initialAssistantEngineStatus_allNotConfiguredAndSimulationMode() {
        val viewModel = DiagnosticsViewModel(
            provider = DiagnosticsProvider { sampleSnapshot() },
            appVersionName = "0.1.0-phase1a",
            appVersionCode = 1
        )

        val state = viewModel.uiState.value
        assertEquals(AppRuntimeMode.SIMULATION, state.runtimeMode)
        assertEquals("SIMULATION", state.runtimeMode.badgeLabel)
        assertEquals(EngineStatus.NOT_CONFIGURED, state.wakeWordStatus)
        assertEquals(EngineStatus.NOT_CONFIGURED, state.speechRecognitionStatus)
        assertEquals(EngineStatus.NOT_CONFIGURED, state.localLlmStatus)
        assertEquals(EngineStatus.NOT_CONFIGURED, state.offlineTtsStatus)
        assertEquals("Not configured", state.wakeWordStatus.label)
        assertEquals("Not configured", state.speechRecognitionStatus.label)
        assertEquals("Not configured", state.localLlmStatus.label)
        assertEquals("Not configured", state.offlineTtsStatus.label)
    }

    private fun sampleSnapshot(
        availableBytes: Long = 2L * 1024L * 1024L * 1024L,
        lowMemory: Boolean = false,
        battery: Int = 80
    ): HardwareDiagnosticsSnapshot = HardwareDiagnosticsSnapshot(
        capturedAtMillis = 1_766_719_800_000L,
        manufacturer = "SyntheticOEM",
        model = "Fixture-1",
        androidRelease = "16",
        apiLevel = 36,
        cpuArchitecture = "arm64-v8a",
        processorCount = 8,
        socManufacturer = "SyntheticSoC",
        socModel = "TEST-001",
        advertisedMemoryBytes = 8L * 1024L * 1024L * 1024L,
        kernelTotalMemoryBytes = 7L * 1024L * 1024L * 1024L,
        availableMemoryBytes = availableBytes,
        lowMemory = lowMemory,
        lowMemoryThresholdBytes = 256L * 1024L * 1024L,
        availableInternalStorageBytes = 100_000_000_000L,
        totalInternalStorageBytes = 200_000_000_000L,
        batteryPercent = battery,
        chargingState = ChargingState.DISCHARGING,
        thermalState = ThermalState.NONE,
        microphonePermission = PermissionState.NOT_GRANTED
    )
}
