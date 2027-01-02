package com.nova.assistant.speech.asr

import android.content.Context
import android.os.Build
import android.os.Debug
import android.util.Log
import com.nova.assistant.BuildConfig
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nova.assistant.core.Clock
import com.nova.assistant.core.SystemClockProvider
import com.nova.assistant.models.ModelIntegrityVerifier.toHexLower
import com.nova.assistant.speech.audio.AudioCaptureEngine
import com.nova.assistant.speech.audio.AudioStopReason
import com.nova.assistant.speech.coordination.AudioCoordinator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Provides runtime process CPU ticks, PSS/RSS/Swap/native heap, and thermal status.
 */
interface BenchmarkTelemetryProvider {
    fun readProcessCpuTicks(): Long?
    fun readWallClockMs(): Long
    fun readThermalStatusLabel(): String
    fun readMemory(): MemoryProbe
}

data class MemoryProbe(
    val pssKb: Long? = null,
    val rssKb: Long? = null,
    val swapKb: Long? = null,
    val nativeHeapAllocBytes: Long? = null
)

class AndroidBenchmarkTelemetryProvider(
    context: Context
) : BenchmarkTelemetryProvider {

    private val powerManager =
        context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    override fun readProcessCpuTicks(): Long? = try {
        val text = File("/proc/self/stat").readText()
        val afterComm = text.substringAfterLast(") ")
        val fields = afterComm.trim().split(Regex("\\s+"))
        // utime is field 14 (index 11 after ') '), stime is field 15 (index 12 after ') ').
        val utime = fields.getOrNull(11)?.toLongOrNull() ?: return null
        val stime = fields.getOrNull(12)?.toLongOrNull() ?: return null
        utime + stime
    } catch (_: Throwable) {
        null
    }

    override fun readWallClockMs(): Long = System.currentTimeMillis()

    override fun readThermalStatusLabel(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "0 (None)"
                PowerManager.THERMAL_STATUS_LIGHT -> "1 (Light)"
                PowerManager.THERMAL_STATUS_MODERATE -> "2 (Moderate)"
                PowerManager.THERMAL_STATUS_SEVERE -> "3 (Severe)"
                PowerManager.THERMAL_STATUS_CRITICAL -> "4 (Critical)"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "5 (Emergency)"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "6 (Shutdown)"
                else -> "Unknown"
            }
        } else {
            "Unavailable"
        }

    override fun readMemory(): MemoryProbe {
        val pssKb = try {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            info.totalPss.toLong().takeIf { it >= 0L }
        } catch (_: Throwable) {
            null
        }
        var rssKb: Long? = null
        var swapKb: Long? = null
        try {
            File("/proc/self/status").useLines { lines ->
                lines.forEach { line ->
                    when {
                        line.startsWith("VmRSS:") ->
                            rssKb = line.substringAfter("VmRSS:").trim().substringBefore(' ').toLongOrNull()
                        line.startsWith("VmSwap:") ->
                            swapKb = line.substringAfter("VmSwap:").trim().substringBefore(' ').toLongOrNull()
                    }
                }
            }
        } catch (_: Throwable) {
            // Optional diagnostic read.
        }
        val nativeAlloc = try {
            Debug.getNativeHeapAllocatedSize().takeIf { it >= 0L }
        } catch (_: Throwable) {
            null
        }
        return MemoryProbe(pssKb = pssKb, rssKb = rssKb, swapKb = swapKb, nativeHeapAllocBytes = nativeAlloc)
    }
}

enum class BenchmarkMode(val label: String, val isFixedFixture: Boolean = false) {
    FIXED_FIXTURE_4T_5("Fixture 4T (1w+5m)", isFixedFixture = true),
    FIXED_FIXTURE_4T_30("Fixture 4T (1w+30m)", isFixedFixture = true),
    SCREENING_1_TO_8("Screen 1/2/4/6/8 (1w+5m)"),
    HEAD_TO_HEAD_4_VS_6("Compare 4T vs 6T (1w+30m)"),
    HEAD_TO_HEAD_4_VS_8("Compare 4T vs 8T (1w+30m)"),
    HEAD_TO_HEAD_2_VS_4("Compare 2T vs 4T (1w+30m)")
}

@Immutable
data class ThreadBenchmarkUiState(
    val isCapturingSample: Boolean = false,
    val hasVolatileSample: Boolean = false,
    val sampleDurationMs: Long = 0L,
    val selectedMode: BenchmarkMode = BenchmarkMode.SCREENING_1_TO_8,
    val selectedRefIndex: Int = 0,
    val isRunning: Boolean = false,
    val currentThreadConfig: Int = 0,
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val currentIterationLabel: String = "Idle",
    val thermalBefore: String = "Unavailable",
    val thermalAfter: String = "Unavailable",
    val summaries: List<ThreadConfigSummary> = emptyList(),
    val werResult: WerResult? = null,
    val cancelLatencyMs: Long? = null,
    val statusMessage: String = "Capture one non-private utterance in RAM to run reproducible thread benchmarks.",
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalSteps > 0) (currentStep.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Volatile, reproducible CPU thread benchmark controller.
 *
 * Privacy & safety guarantees:
 * - Audio samples stay strictly in RAM and are zeroed immediately on finish,
 *   cancellation, navigation away, screen lock, or backgrounding.
 * - Never writes audio or transcript text to disk or logs.
 * - Computes output consistency via SHA-256 digest of normalized output.
 * - Restores the default thread count (4) on completion/cancel.
 */
class ThreadBenchmarkViewModel(
    private val audioEngine: AudioCaptureEngine,
    private val audioCoordinator: AudioCoordinator,
    private val nativeBridge: WhisperNativeGateway,
    private val telemetryProvider: BenchmarkTelemetryProvider,
    private val clock: Clock = SystemClockProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scopeOverride: CoroutineScope? = null
) : ViewModel() {

    private val workScope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    private val sampleLock = Any()
    private val captureBuffer = UtteranceBuffer()
    private var cachedPcm16: ShortArray? = null

    private val busyGuard = AtomicBoolean(false)
    private val cancelFlag = AtomicBoolean(false)
    private val cancelRequestedAtMs = AtomicLong(0L)
    private val generation = AtomicLong(0L)
    private var benchmarkJob: Job? = null

    private val _uiState = MutableStateFlow(ThreadBenchmarkUiState())
    val uiState: StateFlow<ThreadBenchmarkUiState> = _uiState.asStateFlow()

    fun selectMode(mode: BenchmarkMode) {
        if (_uiState.value.isRunning || _uiState.value.isCapturingSample) return
        if (mode.isFixedFixture) clearVolatileSampleLocked()
        _uiState.value = _uiState.value.copy(
            selectedMode = mode, summaries = emptyList(), werResult = null,
            hasVolatileSample = !mode.isFixedFixture && _uiState.value.hasVolatileSample,
            sampleDurationMs = if (mode.isFixedFixture) 0L else _uiState.value.sampleDurationMs,
            currentIterationLabel = "Idle", errorMessage = null,
            statusMessage = if (mode.isFixedFixture) "Synthetic 4.5 s signal · 4 threads · no microphone or WER"
                else "Select or capture a sample to benchmark."
        )
    }

    fun selectReferenceSentence(index: Int) {
        if (_uiState.value.isRunning) return
        val safe = index.coerceIn(0, BenchmarkStats.REFERENCE_SENTENCES.lastIndex)
        _uiState.value = _uiState.value.copy(selectedRefIndex = safe)
    }

    fun startSampleCapture(hasMicPermission: Boolean, isModelLoaded: Boolean): Boolean {
        if (!hasMicPermission || !isModelLoaded) {
            _uiState.value = _uiState.value.copy(
                errorMessage = if (!hasMicPermission) "Microphone permission required." else "Load Whisper Base model first."
            )
            return false
        }
        if (_uiState.value.isRunning || _uiState.value.isCapturingSample) return false
        if (!audioCoordinator.tryAcquireForListening()) {
            _uiState.value = _uiState.value.copy(errorMessage = "Audio busy (TTS active).")
            return false
        }
        clearVolatileSampleLocked()
        captureBuffer.clear()
        audioEngine.setUtteranceFrameConsumer { samples, count ->
            captureBuffer.append(samples, count)
        }
        val started = audioEngine.start(workScope)
        if (!started) {
            audioEngine.setUtteranceFrameConsumer(null)
            audioCoordinator.releaseListening("Benchmark capture rejected")
            _uiState.value = _uiState.value.copy(errorMessage = "Microphone engine busy.")
            return false
        }
        _uiState.value = _uiState.value.copy(
            isCapturingSample = true,
            hasVolatileSample = false,
            sampleDurationMs = 0L,
            errorMessage = null,
            statusMessage = "Recording benchmark utterance (RAM only, max 15s)..."
        )
        return true
    }

    fun stopSampleCapture(): Boolean {
        if (!_uiState.value.isCapturingSample) return false
        audioEngine.setUtteranceFrameConsumer(null)
        audioEngine.stop(AudioStopReason.USER_STOP)
        audioCoordinator.releaseListening("Benchmark capture stopped")
        val pcm = captureBuffer.snapshotAndClear(clearAfter = true)
        if (pcm.size < PcmConverter.MIN_UTTERANCE_SAMPLES) {
            pcm.fill(0)
            _uiState.value = _uiState.value.copy(
                isCapturingSample = false,
                hasVolatileSample = false,
                sampleDurationMs = 0L,
                errorMessage = "Captured sample too short (< 0.3s)."
            )
            return false
        }
        synchronized(sampleLock) {
            cachedPcm16?.fill(0)
            cachedPcm16 = pcm
        }
        val durMs = (pcm.size.toLong() * 1000L) / UtteranceBuffer.SAMPLE_RATE_HZ.toLong()
        _uiState.value = _uiState.value.copy(
            isCapturingSample = false,
            hasVolatileSample = true,
            sampleDurationMs = durMs,
            errorMessage = null,
            statusMessage = "Sample captured (${durMs} ms, RAM only). Ready to run benchmark."
        )
        return true
    }

    /**
     * Allows deterministic unit testing with a synthetic PCM16 fixture.
     */
    internal fun setSyntheticSampleForTest(pcm16: ShortArray) {
        synchronized(sampleLock) {
            cachedPcm16?.fill(0)
            cachedPcm16 = pcm16.copyOf()
        }
        val durMs = (pcm16.size.toLong() * 1000L) / UtteranceBuffer.SAMPLE_RATE_HZ.toLong()
        _uiState.value = _uiState.value.copy(
            hasVolatileSample = true,
            sampleDurationMs = durMs
        )
    }

    fun startBenchmark(languageCode: String = "en"): Boolean {
        if (_uiState.value.isCapturingSample) return false
        if (!nativeBridge.isLibraryLoaded() || !nativeBridge.isModelLoaded()) {
            _uiState.value = _uiState.value.copy(errorMessage = "Whisper model must be loaded before benchmarking.")
            return false
        }
        val mode = _uiState.value.selectedMode
        val benchmarkLanguage = if (mode.isFixedFixture) "en" else languageCode
        val pcmSnapshot = if (mode.isFixedFixture) {
            SyntheticBenchmarkFixture.generateSpeechBandPcm16()
        } else {
            synchronized(sampleLock) { cachedPcm16?.copyOf() }
        }
        if (pcmSnapshot == null || pcmSnapshot.size < PcmConverter.MIN_UTTERANCE_SAMPLES) {
            _uiState.value = _uiState.value.copy(errorMessage = "Capture a benchmark utterance first.")
            return false
        }
        if (!busyGuard.compareAndSet(false, true)) {
            pcmSnapshot.fill(0)
            return false
        }

        val configs = when (mode) {
            BenchmarkMode.FIXED_FIXTURE_4T_5,
            BenchmarkMode.FIXED_FIXTURE_4T_30 -> listOf(WhisperConfig.DEFAULT_THREAD_COUNT)
            BenchmarkMode.SCREENING_1_TO_8 -> BenchmarkStats.SCREENING_THREAD_CONFIGS
            BenchmarkMode.HEAD_TO_HEAD_4_VS_6 -> listOf(4, 6)
            BenchmarkMode.HEAD_TO_HEAD_4_VS_8 -> listOf(4, 8)
            BenchmarkMode.HEAD_TO_HEAD_2_VS_4 -> listOf(2, 4)
        }
        val measuredPerConfig = when (mode) {
            BenchmarkMode.FIXED_FIXTURE_4T_5,
            BenchmarkMode.SCREENING_1_TO_8 -> 5
            BenchmarkMode.FIXED_FIXTURE_4T_30,
            BenchmarkMode.HEAD_TO_HEAD_4_VS_6,
            BenchmarkMode.HEAD_TO_HEAD_4_VS_8,
            BenchmarkMode.HEAD_TO_HEAD_2_VS_4 -> 30
        }
        val totalSteps = configs.size * (1 + measuredPerConfig)

        val myGen = generation.incrementAndGet()
        cancelFlag.set(false)
        val thermalStart = telemetryProvider.readThermalStatusLabel()
        val refText = BenchmarkStats.REFERENCE_SENTENCES.getOrNull(_uiState.value.selectedRefIndex)?.second.orEmpty()

        _uiState.value = _uiState.value.copy(
            isRunning = true,
            currentStep = 0,
            totalSteps = totalSteps,
            currentIterationLabel = "Starting...",
            thermalBefore = thermalStart,
            thermalAfter = "Measuring...",
            summaries = emptyList(),
            werResult = null,
            cancelLatencyMs = null,
            errorMessage = null,
            statusMessage = "Running $totalSteps inferences across ${configs.joinToString("/")} threads..."
        )

        benchmarkJob = workScope.launch {
            val allTrials = mutableListOf<BenchmarkTrialSample>()
            var lastWer: WerResult? = null
            var errorMsg: String? = null
            var cancelMs: Long? = null
            cancelRequestedAtMs.set(0L)

            try {
                withContext(ioDispatcher) {
                    val prepStart = clock.currentTimeMillis()
                    val floatPcm = FloatArray(pcmSnapshot.size)
                    val restore = nativeBridge.getConfiguredThreads().takeIf { it in 1..16 } ?: 4
                    try {
                        PcmConverter.convertInto(pcmSnapshot, pcmSnapshot.size, floatPcm)
                        pcmSnapshot.fill(0)
                        val prepMs = (clock.currentTimeMillis() - prepStart).coerceAtLeast(0L)
                        val audioDurMs = (floatPcm.size.toLong() * 1000L) / UtteranceBuffer.SAMPLE_RATE_HZ.toLong()

                        var step = 0

                        // Warm-up: 1 per config in initial order.
                        for (t in configs) {
                            if (cancelFlag.get() || generation.get() != myGen) break
                            step += 1
                            updateProgress(myGen, t, step, totalSteps, "Warm-up (${t}T)")
                            if (!nativeBridge.setThreadCount(t) || nativeBridge.getConfiguredThreads() != t) {
                                errorMsg = "Native thread configuration failed."
                                break
                            }
                            val warmup = nativeBridge.transcribe(floatPcm, floatPcm.size, benchmarkLanguage)
                            nativeBridge.clearLastTranscript()
                            if (!isCompletedInference(warmup)) {
                                if (!cancelFlag.get()) errorMsg = "Warm-up failed ($warmup)."
                                break
                            }
                        }

                        // Measured rounds: rotate configuration order each round to avoid thermal drift bias.
                        for (round in 0 until measuredPerConfig) {
                            if (errorMsg != null) break
                            if (cancelFlag.get() || generation.get() != myGen) break
                            val roundOrder = BenchmarkStats.rotateOrder(configs, round)
                            for (t in roundOrder) {
                                if (cancelFlag.get() || generation.get() != myGen) break
                                step += 1
                                updateProgress(myGen, t, step, totalSteps, "Round ${round + 1}/$measuredPerConfig (${t}T)")
                                if (!nativeBridge.setThreadCount(t) || nativeBridge.getConfiguredThreads() != t) {
                                    errorMsg = "Native thread configuration failed."
                                    break
                                }

                                val cpuBefore = telemetryProvider.readProcessCpuTicks()
                                val wallBefore = telemetryProvider.readWallClockMs()
                                val endToStart = clock.currentTimeMillis()
                                val code = nativeBridge.transcribe(floatPcm, floatPcm.size, benchmarkLanguage)
                                val endToEndMs = (clock.currentTimeMillis() - endToStart).coerceAtLeast(0L)
                                val wallAfter = telemetryProvider.readWallClockMs()
                                val cpuAfter = telemetryProvider.readProcessCpuTicks()

                                if (code == WhisperNativeBridge.TRANSCRIBE_CANCELLED) {
                                    cancelFlag.set(true)
                                    val tCancel = cancelRequestedAtMs.get()
                                    if (tCancel > 0L) {
                                        cancelMs = (clock.currentTimeMillis() - tCancel).coerceAtLeast(0L)
                                    }
                                    break
                                }
                                if (!isCompletedInference(code)) {
                                    errorMsg = nativeBridge.getLastError().ifBlank { "Native inference error." }
                                    break
                                }

                                val cpuPct = computeCpuPercent(cpuBefore, cpuAfter, wallBefore, wallAfter)
                                val mem = telemetryProvider.readMemory()
                                val rawText = nativeBridge.getLastTranscriptText()
                                val normText = WerCalculator.normalizeTokens(rawText).joinToString(" ")
                                val digestHex = sha256ShortHex(normText)
                                if (!mode.isFixedFixture && lastWer == null && refText.isNotBlank() && code == WhisperNativeBridge.TRANSCRIBE_SUCCESS) {
                                    lastWer = WerCalculator.compute(refText, rawText)
                                }
                                val infMs = nativeBridge.getLastInferenceDurationMs()
                                val stages = StageTimingsMs(
                                    melMs = nativeBridge.getLastMelMs(),
                                    encodeMs = nativeBridge.getLastEncodeMs(),
                                    decodeMs = nativeBridge.getLastDecodeMs(),
                                    batchdMs = nativeBridge.getLastBatchdMs(),
                                    promptMs = nativeBridge.getLastPromptMs(),
                                    sampleMs = nativeBridge.getLastSampleMs(),
                                    extractMs = nativeBridge.getLastExtractMs()
                                )
                                nativeBridge.clearLastTranscript()

                                allTrials.add(
                                    BenchmarkTrialSample(
                                        threadCount = t,
                                        iterationIndex = round + 1,
                                        isWarmup = false,
                                        audioDurationMs = audioDurMs,
                                        preprocessMs = prepMs,
                                        inferenceMs = infMs,
                                        endToTextMs = endToEndMs,
                                        stages = stages,
                                        inferenceCpuPercent = cpuPct,
                                        pssKb = mem.pssKb,
                                        rssKb = mem.rssKb,
                                        swapKb = mem.swapKb,
                                        nativeHeapAllocBytes = mem.nativeHeapAllocBytes,
                                        outputDigestHex = digestHex
                                    )
                                )
                            }
                            if (errorMsg != null) break
                        }

                    } finally {
                        floatPcm.fill(0f)
                        nativeBridge.clearLastTranscript()
                        nativeBridge.setThreadCount(restore)
                    }
                }
            } finally {
                pcmSnapshot.fill(0)
                // Task 3 privacy rule: clear temporary benchmark sample immediately on finish or cancel.
                clearVolatileSampleLocked()
                busyGuard.set(false)
            }

            if (generation.get() != myGen) return@launch
            val thermalEnd = telemetryProvider.readThermalStatusLabel()
            val summaries = BenchmarkStats.summarizeByThreadCount(allTrials)
            val variantTag = nativeBridge.getBuildVariant()
            // Export only completed, synthetic Base runs. No transcript, digest or microphone data.
            if (BuildConfig.BUILD_TYPE == "profileableR8" && mode.isFixedFixture &&
                !cancelFlag.get() && errorMsg == null && allTrials.size == measuredPerConfig &&
                allTrials.all { it.threadCount == 4 && it.audioDurationMs == 4500L } &&
                nativeBridge.getModelType().equals("base", ignoreCase = true) &&
                nativeBridge.getModelVocabSize() == 51865 && nativeBridge.getModelAudioCtx() == 1500 &&
                nativeBridge.getModelDataType().startsWith("MOSTLY_F16") &&
                variantTag == ArmBuildVariant.fromId(BuildConfig.NOVA_ARM_VARIANT).label
            ) {
                val before = thermalStart.substringBefore(' ').toIntOrNull() ?: -1
                val after = thermalEnd.substringBefore(' ').toIntOrNull() ?: -1
                val rows = allTrials.joinToString(";") { trial ->
                    with(trial) {
                        "$inferenceMs,${stages.encodeMs},${stages.decodeMs},${inferenceCpuPercent ?: -1.0}," +
                            "${pssKb ?: -1L},${rssKb ?: -1L},${swapKb ?: -1L}"
                    }
                }
                Log.i("NovaArm4T", "v1|${BuildConfig.NOVA_ARM_VARIANT}|$before|$after|$rows")
            }

            _uiState.value = _uiState.value.copy(
                isRunning = false,
                hasVolatileSample = false,
                sampleDurationMs = 0L,
                thermalAfter = thermalEnd,
                summaries = summaries,
                werResult = lastWer,
                cancelLatencyMs = cancelMs,
                currentIterationLabel = if (cancelFlag.get()) "Cancelled" else if (errorMsg != null) "Error" else "Complete",
                errorMessage = errorMsg,
                statusMessage = when {
                    cancelFlag.get() -> "Benchmark cancelled ($variantTag); temporary audio cleared."
                    errorMsg != null -> "Benchmark stopped on error ($variantTag); temporary audio cleared."
                    mode.isFixedFixture -> "Fixture benchmark complete on $variantTag (${allTrials.size} measured runs @ 4T)."
                    else -> "Benchmark complete on $variantTag (${allTrials.size} measured runs). Temporary audio cleared."
                }
            )
        }
        return true
    }

    fun cancelBenchmark() {
        if (!_uiState.value.isRunning) return
        cancelRequestedAtMs.set(clock.currentTimeMillis())
        cancelFlag.set(true)
        nativeBridge.requestCancel()
        clearVolatileSampleLocked()
        _uiState.value = _uiState.value.copy(
            currentIterationLabel = "Cancelling...",
            statusMessage = "Cancellation requested..."
        )
    }

    fun clearOnLeaveLockOrBackground() {
        if (_uiState.value.isCapturingSample) {
            audioEngine.setUtteranceFrameConsumer(null)
            audioEngine.stop(AudioStopReason.APP_BACKGROUNDED)
            audioCoordinator.releaseListening("Benchmark capture cleared on lock/background")
        }
        if (_uiState.value.isRunning) {
            cancelFlag.set(true)
            nativeBridge.requestCancel()
        }
        generation.incrementAndGet()
        captureBuffer.clear()
        clearVolatileSampleLocked()
        _uiState.value = _uiState.value.copy(
            isCapturingSample = false,
            hasVolatileSample = false,
            sampleDurationMs = 0L,
            isRunning = false,
            currentIterationLabel = "Cleared",
            statusMessage = "Temporary benchmark audio cleared."
        )
        // The running job owns the guard until the native call returns.
    }

    private fun isCompletedInference(code: Int) =
        code == WhisperNativeBridge.TRANSCRIBE_SUCCESS || code == WhisperNativeBridge.TRANSCRIBE_NO_SPEECH

    private fun updateProgress(gen: Long, threads: Int, step: Int, total: Int, label: String) {
        if (generation.get() != gen) return
        _uiState.value = _uiState.value.copy(
            currentThreadConfig = threads,
            currentStep = step,
            totalSteps = total,
            currentIterationLabel = label
        )
    }

    private fun clearVolatileSampleLocked() {
        synchronized(sampleLock) {
            cachedPcm16?.fill(0)
            cachedPcm16 = null
        }
    }

    private fun computeCpuPercent(
        ticksBefore: Long?,
        ticksAfter: Long?,
        wallBeforeMs: Long,
        wallAfterMs: Long
    ): Double? {
        if (ticksBefore == null || ticksAfter == null || ticksAfter < ticksBefore) return null
        val wallDeltaMs = wallAfterMs - wallBeforeMs
        if (wallDeltaMs <= 0L) return null
        // Standard Linux USER_HZ = 100 ticks/sec (10 ms/tick) on Android arm64.
        val cpuMs = (ticksAfter - ticksBefore) * 10.0
        return (cpuMs / wallDeltaMs.toDouble()) * 100.0
    }

    private fun sha256ShortHex(normalized: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.toHexLower().take(12)
    }

    override fun onCleared() {
        clearOnLeaveLockOrBackground()
        super.onCleared()
    }

    class Factory(
        private val audioEngine: AudioCaptureEngine,
        private val audioCoordinator: AudioCoordinator,
        private val nativeBridge: WhisperNativeGateway,
        private val telemetryProvider: BenchmarkTelemetryProvider
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ThreadBenchmarkViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return ThreadBenchmarkViewModel(
                audioEngine = audioEngine,
                audioCoordinator = audioCoordinator,
                nativeBridge = nativeBridge,
                telemetryProvider = telemetryProvider
            ) as T
        }
    }
}
