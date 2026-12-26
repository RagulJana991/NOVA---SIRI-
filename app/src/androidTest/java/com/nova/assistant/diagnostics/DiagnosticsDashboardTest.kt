package com.nova.assistant.diagnostics

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nova.assistant.ui.screens.DiagnosticsScreen
import com.nova.assistant.ui.theme.NovaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiagnosticsDashboardTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun dashboardRendersHeaderRefreshesAndScrollsToAllLowerSections() {
        var refreshCalls = 0
        var audioScreenOpened = 0
        var voiceScreenOpened = 0
        var asrScreenOpened = 0

        val state = DiagnosticsUiState(
            appVersionName = "0.2.0-phase1b",
            appVersionCode = 2,
            refreshCount = 1,
            lastUpdatedLabel = "09:30:00",
            manufacturerLabel = "SyntheticOEM",
            modelLabel = "Fixture-1",
            androidVersionLabel = "Android 16 (API 36)",
            cpuArchitectureLabel = "arm64-v8a",
            processorCountLabel = "8 logical cores",
            socManufacturerLabel = "SyntheticSoC",
            socModelLabel = "TEST-001",
            advertisedMemoryLabel = "7.45 GiB",
            kernelTotalMemoryLabel = "7.14 GiB",
            availableMemoryLabel = "1.50 GiB",
            memoryUsedFraction = 0.79f,
            lowMemory = false,
            lowMemoryLabel = "Normal",
            lowMemoryThresholdLabel = "216 MiB",
            availableStorageLabel = "120.0 GB",
            totalStorageLabel = "218.0 GB",
            storageUsedFraction = 0.45f,
            batteryPercent = 82,
            batteryPercentLabel = "82%",
            chargingState = ChargingState.DISCHARGING,
            thermalState = ThermalState.NONE,
            microphonePermission = PermissionState.NOT_GRANTED
        )

        composeTestRule.setContent {
            NovaTheme {
                DiagnosticsScreen(
                    uiState = state,
                    onRefreshClick = { refreshCalls += 1 },
                    onOpenAudioDiagnosticsClick = { audioScreenOpened += 1 },
                    onOpenVoiceDiagnosticsClick = { voiceScreenOpened += 1 },
                    onOpenAsrDiagnosticsClick = { asrScreenOpened += 1 }
                )
            }
        }

        // Top header & simulation badge.
        composeTestRule.onNodeWithText("NOVA").assertIsDisplayed()
        composeTestRule.onNodeWithText("SIMULATION").assertIsDisplayed()

        // Refresh Diagnostics button works.
        composeTestRule.onNodeWithText("Refresh Diagnostics").assertIsDisplayed().performClick()
        assertEquals(1, refreshCalls)

        // Open Audio Diagnostics navigation control works.
        composeTestRule.onNodeWithText("Audio Diagnostics").assertIsDisplayed().performClick()
        assertEquals(1, audioScreenOpened)

        // Open Voice Diagnostics navigation control works.
        composeTestRule.onNodeWithText("Voice Diagnostics").assertIsDisplayed().performClick()
        assertEquals(1, voiceScreenOpened)

        // Open Speech Recognition Diagnostics navigation control works.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Speech Recognition Diagnostics"))
        composeTestRule.onNodeWithText("Speech Recognition Diagnostics").assertIsDisplayed().performClick()
        assertEquals(1, asrScreenOpened)

        // Scroll to Power & Thermal section.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("POWER & THERMAL"))
        composeTestRule.onNodeWithText("POWER & THERMAL").assertIsDisplayed()
        composeTestRule.onNodeWithText("Charging State").assertIsDisplayed()
        composeTestRule.onNodeWithText("Thermal Status").assertIsDisplayed()

        // Scroll to Permissions & Assistant Engines section.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("PERMISSIONS & ASSISTANT ENGINES"))
        composeTestRule.onNodeWithText("PERMISSIONS & ASSISTANT ENGINES").assertIsDisplayed()
        composeTestRule.onNodeWithText("Microphone Permission").assertIsDisplayed()
        composeTestRule.onNodeWithText("Wake-Word Engine").assertIsDisplayed()
        composeTestRule.onNodeWithText("Speech Recognition Engine").assertIsDisplayed()
        composeTestRule.onNodeWithText("Local LLM Engine").assertIsDisplayed()
        composeTestRule.onNodeWithText("Offline TTS").assertIsDisplayed()

        // Scroll to Privacy footer.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("PRIVACY & SAFETY BOUNDARY"))
        composeTestRule.onNodeWithText("PRIVACY & SAFETY BOUNDARY").assertIsDisplayed()
    }
}
