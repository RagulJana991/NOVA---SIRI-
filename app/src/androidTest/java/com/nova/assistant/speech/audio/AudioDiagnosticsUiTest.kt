package com.nova.assistant.speech.audio

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nova.assistant.ui.screens.AudioDiagnosticsScreen
import com.nova.assistant.ui.theme.NovaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioDiagnosticsUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun audioScreenSupportsIndependentTelemetryUpdatesAndDebugIsolationModes() {
        val controlFlow = MutableStateFlow(
            AudioControlState(
                permissionStatus = MicrophonePermissionStatus.GRANTED,
                captureStatus = CaptureStatus.LISTENING
            )
        )
        val waveformFlow = MutableStateFlow(WaveformState.empty(64))
        val levelFlow = MutableStateFlow(
            LevelMeterState(
                normalizedAmplitude = 0.4f,
                dbfs = -24.0,
                dbfsLabel = "-24.0 dBFS",
                isActive = true
            )
        )
        val statsFlow = MutableStateFlow(AudioStatsState(framesProcessed = 50, framesPerSecondLabel = "50.0 fps"))
        val durationFlow = MutableStateFlow(1L)
        val modeFlow = MutableStateFlow(TelemetryDisplayMode.FULL)

        var stopClicks = 0

        composeTestRule.setContent {
            NovaTheme {
                AudioDiagnosticsScreen(
                    controlStateFlow = controlFlow,
                    waveformStateFlow = waveformFlow,
                    levelMeterStateFlow = levelFlow,
                    statsStateFlow = statsFlow,
                    durationSecondsFlow = durationFlow,
                    displayModeFlow = modeFlow,
                    onDisplayModeChange = { modeFlow.value = it },
                    onBackClick = {},
                    onStartClick = {},
                    onStopClick = { stopClicks += 1 },
                    onGlobalMicDisabledChange = {},
                    onOpenSettingsClick = {}
                )
            }
        }

        // Listening banner & duration render cleanly.
        composeTestRule.onNodeWithText("LISTENING — MICROPHONE ACTIVE").assertIsDisplayed()
        composeTestRule.onNodeWithText("00:01").assertIsDisplayed()

        // Push independent waveform update without altering control/duration state.
        waveformFlow.value = WaveformState(
            samples = FloatArray(64) { 0.5f },
            sequence = 2L,
            isActive = true
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("00:01").assertIsDisplayed()

        // Switch debug isolation mode to D (All telemetry frozen); listening banner stays visible!
        composeTestRule.onNodeWithText("D").assertIsDisplayed().performClick()
        assertEquals(TelemetryDisplayMode.FROZEN_ALL, modeFlow.value)
        composeTestRule.onNodeWithText("LISTENING — MICROPHONE ACTIVE").assertIsDisplayed()
        composeTestRule.onNodeWithText("D: All telemetry frozen").assertIsDisplayed()
        assertTrue(
            "Expected multiple Frozen indicators when telemetry is frozen",
            composeTestRule.onAllNodesWithText("Frozen", substring = true).fetchSemanticsNodes().size >= 3
        )

        // Scroll to Stop button and verify control remains active even when telemetry is frozen.
        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("Stop"))
        composeTestRule.onNodeWithText("Stop").assertIsDisplayed().performClick()
        assertEquals(1, stopClicks)
    }
}
