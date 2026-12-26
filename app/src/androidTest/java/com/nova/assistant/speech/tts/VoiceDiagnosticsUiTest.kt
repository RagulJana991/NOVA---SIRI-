package com.nova.assistant.speech.tts

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nova.assistant.speech.coordination.AudioOwnershipState
import com.nova.assistant.ui.screens.VoiceDiagnosticsScreen
import com.nova.assistant.ui.theme.NovaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceDiagnosticsUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun voiceScreenRendersControlsOfflinePolicyAndCallbacks() {
        var initClicks = 0
        var speakClicks = 0
        var stopClicks = 0
        var resetClicks = 0
        var benchmarkClicks = 0

        val offlineEnIn = VoiceDescriptor(
            name = "en-in-local-test",
            languageTag = "en-IN",
            languageCode = "en",
            countryCode = "IN",
            quality = 400,
            latency = 200,
            isNetworkConnectionRequired = false,
            isInstalled = true
        )

        val state = SpeechOutputUiState(
            engineName = "FakeOfflineEngine",
            initState = TtsInitState.READY,
            playbackState = SpeechPlaybackState.IDLE,
            audioOwnershipState = AudioOwnershipState.IDLE,
            coordinationDetail = "Audio idle",
            offlineVoices = listOf(offlineEnIn),
            selectedVoice = offlineEnIn,
            rejectedNetworkVoiceCount = 2,
            missingDataVoiceCount = 1,
            hasOfflineIndianEnglish = true,
            hasOfflineEnglish = true,
            hasOfflineTamil = false,
            latency = SpeechLatencyMetrics(
                coldInitMs = 310L,
                lastStartLatencyMs = 85L,
                lastCompletionDurationMs = 940L,
                lastStopToCallbackMs = 24L
            )
        )

        composeTestRule.setContent {
            NovaTheme {
                VoiceDiagnosticsScreen(
                    uiState = state,
                    onBackClick = {},
                    onInitializeClick = { initClicks += 1 },
                    onVoiceSelected = {},
                    onRateChange = {},
                    onPitchChange = {},
                    onResetSettingsClick = { resetClicks += 1 },
                    onSelectUtterance = {},
                    onCustomTextChange = {},
                    onClearCustomTextClick = {},
                    onSpeakClick = { speakClicks += 1 },
                    onStopClick = { stopClicks += 1 },
                    onStartBenchmarkClick = { benchmarkClicks += 1 },
                    onStopBenchmarkClick = {},
                    onSetAirplaneVerification = {}
                )
            }
        }

        // Header & primary Speak button.
        composeTestRule.onNodeWithText("Voice Diagnostics").assertIsDisplayed()
        composeTestRule.onNodeWithText("SIMULATION").assertIsDisplayed()
        composeTestRule.onNodeWithText("Speak").assertIsDisplayed().performClick()
        assertEquals(1, speakClicks)
        assertEquals(0, initClicks)
        assertEquals(0, stopClicks)

        // Engine & offline policy card.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("FakeOfflineEngine"))
        composeTestRule.onNodeWithText("FakeOfflineEngine").assertIsDisplayed()
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("en-in-local-test"))
        composeTestRule.onNodeWithText("en-in-local-test").assertIsDisplayed()
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Audio idle"))
        composeTestRule.onNodeWithText("Audio idle").assertIsDisplayed()

        // Speech rate & pitch reset button.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Reset Voice Settings"))
        composeTestRule.onNodeWithText("Reset Voice Settings").assertIsDisplayed().performClick()
        assertEquals(1, resetClicks)

        // Test sentences & Tamil/Tanglish pilot labels present.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("EN 1 — Greeting"))
        composeTestRule.onNodeWithText("EN 1 — Greeting").assertIsDisplayed()
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Tanglish 1 — Greeting"))
        composeTestRule.onNodeWithText("Tanglish 1 — Greeting").assertIsDisplayed()

        // Latency & 30-run benchmark controls.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("310 ms"))
        composeTestRule.onNodeWithText("310 ms").assertIsDisplayed()
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Run 30x Benchmark"))
        composeTestRule.onNodeWithText("Run 30x Benchmark").assertIsDisplayed().performClick()
        assertEquals(1, benchmarkClicks)

        // Privacy footer.
        composeTestRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("OFFLINE PRIVACY GUARANTEE"))
        composeTestRule.onNodeWithText("OFFLINE PRIVACY GUARANTEE").assertIsDisplayed()
    }
}
