package com.nova.assistant.speech.asr

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nova.assistant.ui.screens.SpeechRecognitionDiagnosticsScreen
import com.nova.assistant.ui.theme.NovaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechRecognitionDiagnosticsUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun asrDiagnosticsScreenRendersControlsMetadataAndModelNotInstalled() {
        var initClicks = 0
        var refreshClicks = 0
        var releaseClicks = 0

        val state = WhisperDiagnosticsUiState(
            nativeLibraryStatus = NativeLibraryStatus.NOT_LOADED,
            deviceAbi = "arm64-v8a",
            availableProcessors = 8,
            engineState = WhisperEngineState.NOT_INITIALIZED,
            modelAvailability = ModelAvailabilityStatus.NOT_INSTALLED,
            memoryCurrent = WhisperMemorySnapshot(
                availableSystemBytes = 1_700_000_000L,
                totalSystemBytes = 7_660_000_000L,
                novaPssKb = 60_000L,
                nativeHeapAllocatedBytes = 10L * 1024L * 1024L
            )
        )

        composeTestRule.setContent {
            NovaTheme {
                SpeechRecognitionDiagnosticsScreen(
                    uiState = state,
                    onBackClick = {},
                    onInitializeClick = { initClicks += 1 },
                    onRefreshClick = { refreshClicks += 1 },
                    onReleaseClick = { releaseClicks += 1 }
                )
            }
        }

        composeTestRule.onNodeWithText("Speech Recognition Diagnostics").assertIsDisplayed()
        composeTestRule.onNodeWithText("SIMULATION").assertIsDisplayed()
        composeTestRule.onNodeWithText("Initialize Native Engine").assertIsDisplayed().performClick()
        assertEquals(1, initClicks)
        composeTestRule.onNodeWithText("Refresh Diagnostics").assertIsDisplayed().performClick()
        assertEquals(1, refreshClicks)
        assertEquals(0, releaseClicks)

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("v1.9.6 (96ec4d9)"))
        composeTestRule.onNodeWithText("v1.9.6 (96ec4d9)").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("OFFLINE SPEECH-TO-TEXT"))
        composeTestRule.onNodeWithText("OFFLINE SPEECH-TO-TEXT").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Start Listening"))
        composeTestRule.onNodeWithText("Start Listening").assertIsDisplayed()
        composeTestRule.onNodeWithText("Stop & Transcribe").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Clear Transcript"))
        composeTestRule.onNodeWithText("Clear Transcript").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("CPU THREAD BENCHMARK"))
        composeTestRule.onNodeWithText("CPU THREAD BENCHMARK").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("OFFLINE MODEL MANAGEMENT"))
        composeTestRule.onNodeWithText("OFFLINE MODEL MANAGEMENT").assertIsDisplayed()
        assertTrue(
            composeTestRule.onAllNodesWithText("Not Installed").fetchSemanticsNodes().isNotEmpty()
        )

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Import Model"))
        composeTestRule.onNodeWithText("Import Model").assertIsDisplayed()
        composeTestRule.onNodeWithText("Verify Model").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Load Model"))
        composeTestRule.onNodeWithText("Load Model").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unload Model").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Remove Installed Model"))
        composeTestRule.onNodeWithText("Remove Installed Model").assertIsDisplayed()

        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("OFFLINE NATIVE BOUNDARY"))
        composeTestRule.onNodeWithText("OFFLINE NATIVE BOUNDARY").assertIsDisplayed()
    }
}
