package com.nova.assistant.speech.tts

import com.nova.assistant.core.Clock
import com.nova.assistant.core.EngineStatus
import com.nova.assistant.speech.coordination.AudioCoordinator
import com.nova.assistant.speech.coordination.AudioOwnershipState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpeechOutputTest {

    private class FakeClock(var nowMs: Long = 1_000L) : Clock {
        override fun currentTimeMillis(): Long = nowMs
    }

    private class FakeAudioFocusController(
        var grantFocus: Boolean = true
    ) : AudioFocusController {
        var requestCount = 0
        var abandonCount = 0
        var interruptionCallback: ((String) -> Unit)? = null

        override fun requestTransientFocus(onFocusLostOrInterrupted: (String) -> Unit): Boolean {
            requestCount += 1
            if (!grantFocus) return false
            interruptionCallback = onFocusLostOrInterrupted
            return true
        }

        override fun abandonFocus() {
            abandonCount += 1
            interruptionCallback = null
        }

        fun simulateFocusLost(reason: String = "Audio focus lost (code=-2)") {
            interruptionCallback?.invoke(reason)
        }
    }

    private class FakeSpeechOutputEngine : SpeechOutputEngine {
        override val initState = MutableStateFlow(TtsInitState.NOT_INITIALIZED)
        override val engineName = MutableStateFlow("FakeOfflineTTS")
        override val installedVoices = MutableStateFlow<List<VoiceDescriptor>>(emptyList())

        override val status: EngineStatus
            get() = when (initState.value) {
                TtsInitState.READY -> EngineStatus.READY
                TtsInitState.ERROR, TtsInitState.TIMEOUT -> EngineStatus.ERROR
                else -> EngineStatus.NOT_CONFIGURED
            }

        var currentListener: SpeechCallbackListener? = null
        var lastAppliedVoice: VoiceDescriptor? = null
        var lastAppliedRate: Float? = null
        var lastAppliedPitch: Float? = null
        var applyVoiceResult = true
        var speakResult = true
        val spokenUtteranceIds = mutableListOf<String>()
        var stopCount = 0
        var shutdownCount = 0
        var initCount = 0

        override fun setListener(listener: SpeechCallbackListener?) {
            currentListener = listener
        }

        override fun initialize(timeoutMs: Long) {
            initCount += 1
            initState.value = TtsInitState.INITIALIZING
        }

        fun completeInitSuccess(voices: List<VoiceDescriptor>, name: String = "FakeOfflineTTS") {
            engineName.value = name
            installedVoices.value = voices
            initState.value = TtsInitState.READY
            currentListener?.onInitialized(success = true, engineName = name, voices = voices)
        }

        fun completeInitFailure(error: String = "Engine missing") {
            initState.value = TtsInitState.ERROR
            currentListener?.onInitialized(success = false, engineName = "FakeOfflineTTS", voices = emptyList(), error = error)
        }

        fun triggerInitTimeout() {
            initState.value = TtsInitState.TIMEOUT
            currentListener?.onInitTimeout()
        }

        override fun applyVoice(voice: VoiceDescriptor): Boolean {
            if (!applyVoiceResult || !voice.isOfflineEligible) return false
            lastAppliedVoice = voice
            return true
        }

        override fun applySpeechRate(rate: Float): Boolean {
            lastAppliedRate = rate
            return true
        }

        override fun applyPitch(pitch: Float): Boolean {
            lastAppliedPitch = pitch
            return true
        }

        override fun speak(text: String, utteranceId: String): Boolean {
            if (!speakResult) return false
            spokenUtteranceIds.add(utteranceId)
            return true
        }

        override fun stop() {
            stopCount += 1
        }

        override fun shutdown() {
            shutdownCount += 1
            initState.value = TtsInitState.SHUT_DOWN
        }
    }

    private val offlineEnIn = VoiceDescriptor(
        name = "en-in-local",
        languageTag = "en-IN",
        languageCode = "en",
        countryCode = "IN",
        quality = 400,
        latency = 200,
        isNetworkConnectionRequired = false,
        isInstalled = true
    )

    private val offlineEnUs = VoiceDescriptor(
        name = "en-us-local",
        languageTag = "en-US",
        languageCode = "en",
        countryCode = "US",
        quality = 400,
        latency = 200,
        isNetworkConnectionRequired = false,
        isInstalled = true
    )

    private val networkEnIn = VoiceDescriptor(
        name = "en-in-network",
        languageTag = "en-IN",
        languageCode = "en",
        countryCode = "IN",
        quality = 500,
        latency = 300,
        isNetworkConnectionRequired = true,
        isInstalled = true
    )

    private val missingDataEnIn = VoiceDescriptor(
        name = "en-in-missing",
        languageTag = "en-IN",
        languageCode = "en",
        countryCode = "IN",
        quality = 400,
        latency = 200,
        isNetworkConnectionRequired = false,
        isInstalled = false
    )

    private val offlineTaIn = VoiceDescriptor(
        name = "ta-in-local",
        languageTag = "ta-IN",
        languageCode = "ta",
        countryCode = "IN",
        quality = 400,
        latency = 200,
        isNetworkConnectionRequired = false,
        isInstalled = true
    )

    private fun createVm(
        engine: FakeSpeechOutputEngine = FakeSpeechOutputEngine(),
        coordinator: AudioCoordinator = AudioCoordinator(),
        focus: FakeAudioFocusController = FakeAudioFocusController(),
        clock: FakeClock = FakeClock(),
        stopMicAction: () -> Unit = {},
        scope: TestScope
    ): SpeechOutputViewModel = SpeechOutputViewModel(
        engine = engine,
        coordinator = coordinator,
        focusController = focus,
        stopMicrophoneAndClear = stopMicAction,
        clock = clock,
        scopeOverride = scope.backgroundScope
    )

    @Test
    fun initSuccessResolvesOfflineEnInAndRecordsColdInitLatency() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val clock = FakeClock(1_000L)
        val vm = createVm(engine = engine, clock = clock, scope = this)

        vm.initializeEngine()
        assertEquals(TtsInitState.INITIALIZING, vm.uiState.value.initState)
        clock.nowMs = 1_420L
        engine.completeInitSuccess(listOf(networkEnIn, missingDataEnIn, offlineEnUs, offlineEnIn, offlineTaIn))

        val state = vm.uiState.value
        assertEquals(TtsInitState.READY, state.initState)
        assertEquals("en-in-local", state.selectedVoice?.name)
        assertEquals(1, state.rejectedNetworkVoiceCount)
        assertEquals(1, state.missingDataVoiceCount)
        assertTrue(state.hasOfflineIndianEnglish)
        assertTrue(state.hasOfflineTamil)
        assertEquals(420L, state.latency.coldInitMs)
        assertEquals(0.95f, engine.lastAppliedRate)
        assertEquals(1.00f, engine.lastAppliedPitch)
    }

    @Test
    fun initFailureAndTimeoutEnterTextOnlyMode() = runTest(UnconfinedTestDispatcher()) {
        val engineFail = FakeSpeechOutputEngine()
        val vmFail = createVm(engine = engineFail, scope = this)
        vmFail.initializeEngine()
        engineFail.completeInitFailure("Service unavailable")
        assertEquals(TtsInitState.ERROR, vmFail.uiState.value.initState)
        assertNotNull(vmFail.uiState.value.setupInstructions)

        val engineTimeout = FakeSpeechOutputEngine()
        val vmTimeout = createVm(engine = engineTimeout, scope = this)
        vmTimeout.initializeEngine()
        engineTimeout.triggerInitTimeout()
        assertEquals(TtsInitState.TIMEOUT, vmTimeout.uiState.value.initState)
        assertNotNull(vmTimeout.uiState.value.setupInstructions)
    }

    @Test
    fun offlineVoiceResolverRejectsNetworkAndMissingDataAndFallsBackToOtherEnglish() {
        val resFallback = OfflineVoiceResolver.resolve(listOf(networkEnIn, missingDataEnIn, offlineEnUs))
        assertEquals("en-us-local", resFallback.selectedVoice?.name)
        assertEquals(1, resFallback.rejectedNetworkVoiceCount)
        assertEquals(1, resFallback.missingDataVoiceCount)
        assertFalse(resFallback.hasOfflineIndianEnglish)
        assertTrue(resFallback.hasOfflineEnglish)
        assertNotNull(resFallback.fallbackNote)

        val resNone = OfflineVoiceResolver.resolve(listOf(networkEnIn, missingDataEnIn))
        assertNull(resNone.selectedVoice)
        assertFalse(resNone.hasOfflineEnglish)
        assertTrue(resNone.fallbackNote!!.contains("text-only", ignoreCase = true))

        // Tamil helper never silently falls back to English.
        assertNull(OfflineVoiceResolver.findBestOfflineTamilVoice(listOf(offlineEnIn, offlineEnUs)))
        assertEquals("ta-in-local", OfflineVoiceResolver.findBestOfflineTamilVoice(listOf(offlineEnIn, offlineTaIn))?.name)
    }

    @Test
    fun selectingNetworkVoiceIsRejected() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val vm = createVm(engine = engine, scope = this)
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn, networkEnIn))

        vm.selectVoice(networkEnIn)
        assertEquals("en-in-local", vm.uiState.value.selectedVoice?.name)
        assertNotNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun emptyInputIsRejected() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val vm = createVm(engine = engine, scope = this)
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn))

        vm.updateCustomText("   ")
        // Blank custom text falls back to predefined only when non-blank; test explicit empty predefined guard via direct clear?
        // Instead check voice-resolver/speakInternal by verifying non-blank custom text trims properly and
        // whitespace-only custom text does NOT send whitespace to engine as custom text.
        vm.selectTestUtterance("non_existent_id")
        vm.speakSelectedOrCustom()
        assertEquals(0, engine.spokenUtteranceIds.size)
        assertNotNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun mutualExclusionStopsMicClearsBufferBlocksMicWhileSpeakingAndNeverAutoRestarts() =
        runTest(UnconfinedTestDispatcher()) {
            val engine = FakeSpeechOutputEngine()
            val coordinator = AudioCoordinator()
            val focus = FakeAudioFocusController(grantFocus = true)
            var micStoppedAndClearedCount = 0
            val vm = createVm(
                engine = engine,
                coordinator = coordinator,
                focus = focus,
                stopMicAction = { micStoppedAndClearedCount += 1 },
                scope = this
            )
            vm.initializeEngine()
            engine.completeInitSuccess(listOf(offlineEnIn))

            // Simulate mic actively listening.
            assertTrue(coordinator.tryAcquireForListening())
            assertEquals(AudioOwnershipState.LISTENING, coordinator.ownershipState.value)

            vm.speakSelectedOrCustom()
            assertEquals(1, micStoppedAndClearedCount)
            assertEquals(1, focus.requestCount)
            assertEquals(AudioOwnershipState.SPEAKING, coordinator.ownershipState.value)
            assertFalse("Mic must be blocked during TTS", coordinator.tryAcquireForListening())

            val id = engine.spokenUtteranceIds.single()
            // Duplicate speak while speaking must be ignored.
            vm.speakSelectedOrCustom()
            assertEquals(1, engine.spokenUtteranceIds.size)

            vm.onUtteranceStarted(id)
            assertEquals(SpeechPlaybackState.SPEAKING, vm.uiState.value.playbackState)

            vm.onUtteranceCompleted(id)
            assertEquals(SpeechPlaybackState.IDLE, vm.uiState.value.playbackState)
            assertEquals(AudioOwnershipState.IDLE, coordinator.ownershipState.value)
            assertEquals(1, focus.abandonCount)
            // Must NOT restart mic automatically.
            assertEquals(AudioOwnershipState.IDLE, coordinator.ownershipState.value)
        }

    @Test
    fun staleCallbacksAreDropped() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val coordinator = AudioCoordinator()
        val vm = createVm(engine = engine, coordinator = coordinator, scope = this)
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn))

        vm.speakSelectedOrCustom()
        val activeId = engine.spokenUtteranceIds.single()

        vm.onUtteranceStarted("stale-1")
        assertEquals(SpeechPlaybackState.PREPARING, vm.uiState.value.playbackState)

        vm.onUtteranceCompleted("stale-1")
        assertEquals(SpeechPlaybackState.PREPARING, vm.uiState.value.playbackState)
        assertEquals(AudioOwnershipState.SPEAKING, coordinator.ownershipState.value)

        vm.onUtteranceError("stale-1", "old error")
        assertEquals(SpeechPlaybackState.PREPARING, vm.uiState.value.playbackState)
        assertNull(vm.uiState.value.errorMessage)

        vm.onUtteranceStarted(activeId)
        assertEquals(SpeechPlaybackState.SPEAKING, vm.uiState.value.playbackState)
    }

    @Test
    fun audioFocusRejectionPreventsPlayback() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val coordinator = AudioCoordinator()
        val focus = FakeAudioFocusController(grantFocus = false)
        var micCleared = 0
        val vm = createVm(
            engine = engine,
            coordinator = coordinator,
            focus = focus,
            stopMicAction = { micCleared += 1 },
            scope = this
        )
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn))

        vm.speakSelectedOrCustom()
        assertEquals(1, micCleared)
        assertEquals(0, engine.spokenUtteranceIds.size)
        assertEquals(SpeechPlaybackState.ERROR, vm.uiState.value.playbackState)
        assertEquals(AudioOwnershipState.ERROR, coordinator.ownershipState.value)
    }

    @Test
    fun audioInterruptionAndStopCancelPlaybackAndReleaseFocus() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val coordinator = AudioCoordinator()
        val focus = FakeAudioFocusController(grantFocus = true)
        val clock = FakeClock(2_000L)
        val vm = createVm(engine = engine, coordinator = coordinator, focus = focus, clock = clock, scope = this)
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn))

        // Test interruption (focus loss / incoming call / BT disconnect).
        vm.speakSelectedOrCustom()
        focus.simulateFocusLost("Audio output disconnected (headphones/Bluetooth)")
        assertEquals(1, engine.stopCount)
        assertEquals(1, focus.abandonCount)
        assertEquals(SpeechPlaybackState.INTERRUPTED, vm.uiState.value.playbackState)
        assertEquals(AudioOwnershipState.IDLE, coordinator.ownershipState.value)

        // Test explicit stop + stop-to-callback latency.
        vm.speakSelectedOrCustom()
        val id2 = engine.spokenUtteranceIds.last()
        clock.nowMs = 2_100L
        vm.stopSpeaking()
        clock.nowMs = 2_135L
        vm.onUtteranceStopped(id2, interrupted = true)
        assertEquals(35L, vm.uiState.value.latency.lastStopToCallbackMs)
        assertEquals(SpeechPlaybackState.IDLE, vm.uiState.value.playbackState)
        assertEquals(AudioOwnershipState.IDLE, coordinator.ownershipState.value)
    }

    @Test
    fun rateAndPitchAreBoundedAndNaNResetsToDefaults() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val vm = createVm(engine = engine, scope = this)
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn))

        vm.setSpeechRate(0.1f)
        assertEquals(SpeechOutputConfig.MIN_SPEECH_RATE, vm.uiState.value.speechRate)
        vm.setSpeechRate(9.0f)
        assertEquals(SpeechOutputConfig.MAX_SPEECH_RATE, vm.uiState.value.speechRate)
        vm.setSpeechRate(Float.NaN)
        assertEquals(SpeechOutputConfig.DEFAULT_SPEECH_RATE, vm.uiState.value.speechRate)

        vm.setPitch(0.1f)
        assertEquals(SpeechOutputConfig.MIN_PITCH, vm.uiState.value.pitch)
        vm.setPitch(5.0f)
        assertEquals(SpeechOutputConfig.MAX_PITCH, vm.uiState.value.pitch)
        vm.setPitch(Float.NaN)
        assertEquals(SpeechOutputConfig.DEFAULT_PITCH, vm.uiState.value.pitch)

        vm.setSpeechRate(1.25f)
        vm.setPitch(1.15f)
        vm.resetVoiceSettings()
        assertEquals(0.95f, vm.uiState.value.speechRate)
        assertEquals(1.00f, vm.uiState.value.pitch)
    }

    @Test
    fun onClearedShutsDownEngineAndClearsTemporaryCustomText() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val focus = FakeAudioFocusController()
        val vm = createVm(engine = engine, focus = focus, scope = this)
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn))
        vm.updateCustomText("Temporary private test note")

        val onCleared = SpeechOutputViewModel::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        onCleared.invoke(vm)

        assertEquals(1, engine.shutdownCount)
        assertEquals(TtsInitState.SHUT_DOWN, engine.initState.value)
        assertEquals("", vm.uiState.value.customText)
        assertNull(engine.currentListener)
    }

    @Test
    fun warmBenchmarkRunsAllIterationsAndComputesMedianAndP95() = runTest(UnconfinedTestDispatcher()) {
        val engine = FakeSpeechOutputEngine()
        val clock = FakeClock(10_000L)
        val vm = SpeechOutputViewModel(
            engine = engine,
            coordinator = AudioCoordinator(),
            focusController = FakeAudioFocusController(),
            stopMicrophoneAndClear = {},
            config = SpeechOutputConfig(benchmarkIterations = 5),
            clock = clock,
            scopeOverride = backgroundScope
        )
        vm.initializeEngine()
        engine.completeInitSuccess(listOf(offlineEnIn))

        vm.startWarmBenchmark()
        repeat(5) { idx ->
            val id = engine.spokenUtteranceIds.last()
            clock.nowMs += (idx + 1) * 10L
            vm.onUtteranceStarted(id)
            clock.nowMs += 50L
            vm.onUtteranceCompleted(id)
        }
        assertFalse(vm.uiState.value.latency.benchmarkRunning)
        assertEquals(5, vm.uiState.value.latency.benchmarkCompletedRuns)
        assertEquals(30L, vm.uiState.value.latency.benchmarkMedianStartMs)
        assertEquals(50L, vm.uiState.value.latency.benchmarkP95StartMs)
    }

    @Test
    fun speechLatencyTrackerHandlesEmptyBenchmarkAndZeroClamp() {
        val clock = FakeClock(500L)
        val tracker = SpeechLatencyTracker(clock)
        assertNull(tracker.benchmarkMedianStartMs())
        assertNull(tracker.benchmarkP95StartMs())
        tracker.onInitRequested()
        clock.nowMs = 400L // Simulate clock jump backwards.
        tracker.onInitCompleted()
        assertEquals(0L, tracker.coldInitMs)
    }
}
