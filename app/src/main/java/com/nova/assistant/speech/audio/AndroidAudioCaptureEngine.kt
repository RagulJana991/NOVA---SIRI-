package com.nova.assistant.speech.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import com.nova.assistant.core.Clock
import com.nova.assistant.core.SystemClockProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground-only PCM capture engine backed by [AudioRecord] via [PcmFrameSource].
 *
 * Audio processing always runs at full rate (50 frames/sec, 16 kHz mono PCM 16-bit,
 * 20 ms frames, 5-second bounded circular buffer).
 *
 * UI telemetry streams are emitted independently off the main thread:
 * - Waveform: ~15 FPS (66 ms), unboxed FloatArray snapshot
 * - Level meter: 10 FPS (100 ms), pre-formatted dBFS label
 * - Stats: 2 FPS (500 ms), pre-formatted RMS/peak/silence/FPS labels
 * - Duration: 1 FPS (1000 ms), integer seconds (distinctUntilChanged)
 * - Status / Error: on change only
 */
class AndroidAudioCaptureEngine(
    override val config: AudioCaptureConfig = AudioCaptureConfig(),
    private val frameSourceFactory: () -> PcmFrameSource,
    private val clock: Clock = SystemClockProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : AudioCaptureEngine {

    private val ringBuffer = AudioRingBuffer(config.ringBufferCapacitySamples)
    private val silenceDetector = SilenceDetector(
        calibrationDurationMs = config.calibrationDurationMs,
        defaultNoiseFloorDbFs = config.defaultNoiseFloorDbFs,
        minActivityThresholdDbFs = config.minActivityThresholdDbFs,
        activityMarginAboveFloorDb = config.activityMarginAboveFloorDb,
        hysteresisDb = config.hysteresisDb,
        minSilenceDurationMs = config.minSilenceDurationMs
    )

    private val isRunning = AtomicBoolean(false)
    private val sessionLock = Any()
    private var captureJob: Job? = null
    private var activeSource: PcmFrameSource? = null
    private val emptyWaveform = WaveformState.empty(config.waveformBarCount)
    private val emptyLevel = LevelMeterState()
    private val emptyStats = AudioStatsState(bufferCapacitySamples = config.ringBufferCapacitySamples)

    @Volatile
    private var lastStopLatencyMs: Long? = null

    @Volatile
    private var lastFramesProcessed: Long = 0L

    @Volatile
    private var lastDroppedSamples: Long = 0L

    @Volatile
    private var lastReadErrors: Long = 0L

    @Volatile
    private var lastFramesPerSecond: Double = 0.0

    @Volatile
    private var utteranceFrameConsumer: ((samples: ShortArray, count: Int) -> Boolean)? = null

    override fun setUtteranceFrameConsumer(consumer: ((samples: ShortArray, count: Int) -> Boolean)?) {
        utteranceFrameConsumer = consumer
    }

    private val _status = MutableStateFlow(CaptureStatus.IDLE)
    override val status: StateFlow<CaptureStatus> = _status.asStateFlow()

    private val _lastError = MutableStateFlow(AudioSourceError.NONE)
    override val lastError: StateFlow<AudioSourceError> = _lastError.asStateFlow()

    private val _waveformState = MutableStateFlow(emptyWaveform)
    override val waveformState: StateFlow<WaveformState> = _waveformState.asStateFlow()

    private val _levelMeterState = MutableStateFlow(emptyLevel)
    override val levelMeterState: StateFlow<LevelMeterState> = _levelMeterState.asStateFlow()

    private val _statsState = MutableStateFlow(emptyStats)
    override val statsState: StateFlow<AudioStatsState> = _statsState.asStateFlow()

    private val _durationSeconds = MutableStateFlow(0L)
    override val durationSeconds: StateFlow<Long> = _durationSeconds.asStateFlow()

    private val _telemetry = MutableStateFlow(emptyTelemetry())
    override val telemetry: StateFlow<AudioTelemetrySnapshot> = _telemetry.asStateFlow()

    override val isAvailable: Boolean
        get() = true

    override fun start(scope: CoroutineScope): Boolean {
        synchronized(sessionLock) {
            if (!isRunning.compareAndSet(false, true)) {
                return false
            }
            _lastError.value = AudioSourceError.NONE
            _status.value = CaptureStatus.INITIALIZING
            lastFramesProcessed = 0L
            lastDroppedSamples = 0L
            lastReadErrors = 0L
            lastFramesPerSecond = 0.0
            ringBuffer.clear()
            silenceDetector.reset()
            resetTelemetryStreams(keepStopLatency = true, preserveSessionCounters = false)

            val source = frameSourceFactory()
            activeSource = source

            captureJob = scope.launch(ioDispatcher) {
                runCaptureLoop(source)
            }
            return true
        }
    }

    override fun stop(reason: AudioStopReason) {
        val stopStartMs = clock.currentTimeMillis()
        val jobToCancel: Job?
        val sourceToClose: PcmFrameSource?
        synchronized(sessionLock) {
            if (!isRunning.compareAndSet(true, false)) {
                ringBuffer.clear()
                resetTelemetryStreams(keepStopLatency = true)
                return
            }
            jobToCancel = captureJob
            sourceToClose = activeSource
            captureJob = null
            activeSource = null
        }

        try {
            sourceToClose?.close()
        } catch (_: Throwable) {
            // Safe cleanup only.
        }
        jobToCancel?.cancel()
        ringBuffer.clear()
        silenceDetector.reset()

        val stopElapsedMs = (clock.currentTimeMillis() - stopStartMs).coerceAtLeast(0L)
        lastStopLatencyMs = stopElapsedMs

        val nextStatus = when (reason) {
            AudioStopReason.SYSTEM_INTERRUPTED -> CaptureStatus.INTERRUPTED
            AudioStopReason.CAPTURE_ERROR -> CaptureStatus.ERROR
            else -> CaptureStatus.STOPPED
        }
        val nextError = when (reason) {
            AudioStopReason.SYSTEM_INTERRUPTED -> AudioSourceError.INTERRUPTED_BY_SYSTEM
            AudioStopReason.PERMISSION_REVOKED -> AudioSourceError.PERMISSION_DENIED
            AudioStopReason.MICROPHONE_DISABLED -> AudioSourceError.MICROPHONE_DISABLED
            AudioStopReason.DEVICE_LOCKED -> AudioSourceError.DEVICE_LOCKED
            AudioStopReason.APP_BACKGROUNDED,
            AudioStopReason.NAVIGATED_AWAY -> AudioSourceError.LIFECYCLE_STOPPED
            AudioStopReason.CAPTURE_ERROR -> AudioSourceError.READ_ERROR
            else -> AudioSourceError.NONE
        }
        _lastError.value = nextError
        _status.value = nextStatus
        resetTelemetryStreams(keepStopLatency = true)
        logIntegritySummary(event = "stop:$reason")
    }

    override fun clearBuffer() {
        ringBuffer.clear()
        _waveformState.value = emptyWaveform
        _levelMeterState.value = emptyLevel
        _statsState.value = _statsState.value.copy(
            bufferSamples = 0,
            bufferUtilization = 0f
        )
        _telemetry.value = _telemetry.value.copy(
            bufferSamples = 0,
            bufferUtilization = 0f
        )
    }

    private suspend fun runCaptureLoop(source: PcmFrameSource) {
        val frameSamples = ShortArray(config.samplesPerFrame)
        val waveformScratch = FloatArray(config.waveformBarCount)
        var waveformWriteCursor = 0
        var waveformSequence = 0L

        var framesProcessed = 0L
        var readErrors = 0L
        var droppedSamples = 0L
        var clippingCount = 0L
        var peakHoldDbfs = AudioFrameMetrics.SILENCE_FLOOR_DBFS
        var recordingDurationMs = 0L
        var lastUiTickMs = 0L
        var uiTickCount = 0L
        var lastLogMs = 0L
        var sessionStartMs = 0L
        var prevDbfs = Double.NaN
        var prevDbfsLabel = "-∞ dBFS"
        var prevLevelPctLabel = "0%"
        var prevRmsPeakLabel = "0.0000 / 0.0000"
        var prevPeakHoldLabel = "-∞ dBFS"
        var prevSilenceLabel = "00:00.0"
        var prevFpsLabel = "0.0 fps"
        var terminalStatus: CaptureStatus? = null
        var terminalError: AudioSourceError = AudioSourceError.NONE

        try {
            val openResult = source.open(config) { _ ->
                handleSystemInterruption()
            }
            if (openResult is PcmOpenResult.Failed) {
                terminalStatus = CaptureStatus.ERROR
                terminalError = openResult.error
                return
            }

            if (!isRunning.get()) {
                return
            }

            _status.value = CaptureStatus.LISTENING
            val startNow = clock.currentTimeMillis()
            sessionStartMs = startNow
            lastUiTickMs = startNow
            lastLogMs = startNow

            var consecutiveErrors = 0
            while (isRunning.get()) {
                if (source.isClientSilenced) {
                    terminalStatus = CaptureStatus.INTERRUPTED
                    terminalError = AudioSourceError.INTERRUPTED_BY_SYSTEM
                    break
                }

                val readCount = source.readFrame(frameSamples)
                if (!isRunning.get()) {
                    break
                }

                if (readCount < 0) {
                    readErrors += 1
                    lastReadErrors = readErrors
                    consecutiveErrors += 1
                    if (readCount == AudioRecord.ERROR_DEAD_OBJECT || consecutiveErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                        terminalStatus = CaptureStatus.ERROR
                        terminalError = AudioSourceError.READ_ERROR
                        break
                    }
                    continue
                }

                if (readCount == 0) {
                    yield()
                    continue
                }

                if (readCount < config.samplesPerFrame) {
                    droppedSamples += (config.samplesPerFrame - readCount).toLong()
                    lastDroppedSamples = droppedSamples
                }

                consecutiveErrors = 0
                ringBuffer.write(frameSamples, readCount)
                val consumer = utteranceFrameConsumer
                if (consumer != null) {
                    val accepted = consumer(frameSamples, readCount)
                    if (!accepted) {
                        // Utterance limit reached; stop capture cleanly without overwriting start.
                        terminalStatus = CaptureStatus.STOPPED
                        terminalError = AudioSourceError.NONE
                        break
                    }
                }
                val metrics = AudioLevelCalculator.analyze(frameSamples, readCount)
                val frameDurationMs = (readCount * 1000) / config.sampleRateHz
                silenceDetector.processFrame(metrics.dbfs, frameDurationMs)

                framesProcessed += 1
                lastFramesProcessed = framesProcessed
                recordingDurationMs += frameDurationMs.toLong()
                if (metrics.isClipping) clippingCount += 1
                if (metrics.dbfs > peakHoldDbfs) peakHoldDbfs = metrics.dbfs

                waveformScratch[waveformWriteCursor] = metrics.normalizedAmplitude
                waveformWriteCursor = (waveformWriteCursor + 1) % waveformScratch.size

                val nowMs = clock.currentTimeMillis()
                val elapsedSec = ((nowMs - sessionStartMs).coerceAtLeast(1L)) / 1000.0
                lastFramesPerSecond = framesProcessed.toDouble() / elapsedSec

                // Single shared visualization tick (10 FPS / 100 ms by default).
                // Safety-critical events bypass this tick via stop() / _status.
                if (nowMs - lastUiTickMs >= config.uiTickIntervalMs) {
                    lastUiTickMs = nowMs
                    uiTickCount += 1

                    // Every tick (10 FPS): Waveform + draw-phase level meter bar.
                    waveformSequence += 1
                    _waveformState.value = WaveformState(
                        samples = snapshotWaveformArray(waveformScratch, waveformWriteCursor),
                        sequence = waveformSequence,
                        isActive = true,
                        isClipping = metrics.isClipping
                    )
                    _levelMeterState.value = LevelMeterState(
                        normalizedAmplitude = metrics.normalizedAmplitude,
                        isClipping = metrics.isClipping,
                        isActive = true
                    )

                    // Every 5th tick (2 FPS): Formatted numerical metrics (skip formatting unchanged).
                    if (uiTickCount % config.statsTicksPerUpdate.toLong() == 0L) {
                        val fps = lastFramesPerSecond
                        val bufferSize = ringBuffer.sizeSamples()
                        val bufferUtil = ringBuffer.utilizationFraction()

                        val dbfsLabel = if (metrics.dbfs != prevDbfs) {
                            prevDbfs = metrics.dbfs
                            AudioTelemetryFormatting.formatDbFs(metrics.dbfs).also { prevDbfsLabel = it }
                        } else {
                            prevDbfsLabel
                        }
                        val pctLabel = AudioTelemetryFormatting.formatPercent(metrics.normalizedAmplitude)
                        val levelPctLabel = if (pctLabel != prevLevelPctLabel) {
                            pctLabel.also { prevLevelPctLabel = it }
                        } else {
                            prevLevelPctLabel
                        }
                        val rmsPeakLabel = AudioTelemetryFormatting.formatRmsPeak(metrics.rms, metrics.peak)
                            .let { if (it != prevRmsPeakLabel) it.also { v -> prevRmsPeakLabel = v } else prevRmsPeakLabel }
                        val peakHoldLabel = AudioTelemetryFormatting.formatDbFs(peakHoldDbfs)
                            .let { if (it != prevPeakHoldLabel) it.also { v -> prevPeakHoldLabel = v } else prevPeakHoldLabel }
                        val silenceLabel = AudioTelemetryFormatting.formatDurationMs(silenceDetector.silenceDurationMs)
                            .let { if (it != prevSilenceLabel) it.also { v -> prevSilenceLabel = v } else prevSilenceLabel }
                        val fpsLabel = AudioTelemetryFormatting.formatFps(fps)
                            .let { if (it != prevFpsLabel) it.also { v -> prevFpsLabel = v } else prevFpsLabel }

                        _statsState.value = AudioStatsState(
                            dbfs = metrics.dbfs,
                            dbfsLabel = dbfsLabel,
                            levelPercentLabel = levelPctLabel,
                            rms = metrics.rms,
                            peak = metrics.peak,
                            rmsPeakLabel = rmsPeakLabel,
                            peakHoldDbfs = peakHoldDbfs,
                            peakHoldLabel = peakHoldLabel,
                            isClipping = metrics.isClipping,
                            clippingCount = clippingCount,
                            isCalibrating = silenceDetector.isCalibrating,
                            isAudioActive = silenceDetector.isAudioActive,
                            silenceDurationMs = silenceDetector.silenceDurationMs,
                            silenceDurationLabel = silenceLabel,
                            activeThresholdDbFs = silenceDetector.activityThresholdDbFs,
                            framesProcessed = framesProcessed,
                            framesPerSecond = fps,
                            framesPerSecondLabel = fpsLabel,
                            readErrors = readErrors,
                            droppedSamples = droppedSamples,
                            bufferUtilization = bufferUtil,
                            bufferSamples = bufferSize,
                            bufferCapacitySamples = ringBuffer.capacitySamples,
                            stopLatencyMs = lastStopLatencyMs,
                            stopLatencyLabel = AudioTelemetryFormatting.formatStopLatency(lastStopLatencyMs),
                            isClientSilenced = source.isClientSilenced
                        )

                        _telemetry.value = AudioTelemetrySnapshot(
                            rms = metrics.rms,
                            peak = metrics.peak,
                            normalizedAmplitude = metrics.normalizedAmplitude,
                            dbfs = metrics.dbfs,
                            peakHoldDbfs = peakHoldDbfs,
                            isClipping = metrics.isClipping,
                            clippingCount = clippingCount,
                            isCalibrating = silenceDetector.isCalibrating,
                            isAudioActive = silenceDetector.isAudioActive,
                            silenceDurationMs = silenceDetector.silenceDurationMs,
                            activeThresholdDbFs = silenceDetector.activityThresholdDbFs,
                            recordingDurationMs = recordingDurationMs,
                            framesProcessed = framesProcessed,
                            framesPerSecond = fps,
                            readErrors = readErrors,
                            droppedSamples = droppedSamples,
                            bufferUtilization = bufferUtil,
                            bufferSamples = bufferSize,
                            bufferCapacitySamples = ringBuffer.capacitySamples,
                            isClientSilenced = source.isClientSilenced
                        )
                    }

                    // Every 10th tick (1 FPS): integer duration seconds.
                    if (uiTickCount % config.durationTicksPerUpdate.toLong() == 0L) {
                        val currentDurationSec = recordingDurationMs / 1000L
                        if (_durationSeconds.value != currentDurationSec) {
                            _durationSeconds.value = currentDurationSec
                        }
                    }
                }

                // Non-sensitive numeric integrity log every 5s (works even when UI telemetry is frozen).
                if (nowMs - lastLogMs >= INTEGRITY_LOG_INTERVAL_MS) {
                    lastLogMs = nowMs
                    logIntegritySummary(event = "tick")
                }
            }
        } catch (_: CancellationException) {
            // Expected on explicit stop / lifecycle teardown.
        } catch (_: Throwable) {
            if (isRunning.get()) {
                terminalStatus = CaptureStatus.ERROR
                terminalError = AudioSourceError.READ_ERROR
            }
        } finally {
            frameSamples.fill(0)
            waveformScratch.fill(0f)
            ringBuffer.clear()
            silenceDetector.reset()
            try {
                source.close()
            } catch (_: Throwable) {
                // Safe cleanup only.
            }

            synchronized(sessionLock) {
                if (activeSource === source) {
                    activeSource = null
                    captureJob = null
                    isRunning.set(false)
                }
            }

            if (terminalStatus != null) {
                _lastError.value = terminalError
                _status.value = terminalStatus
                _waveformState.value = emptyWaveform
                _levelMeterState.value = emptyLevel
                _statsState.value = emptyStats.copy(
                    framesProcessed = framesProcessed,
                    readErrors = readErrors,
                    droppedSamples = droppedSamples,
                    stopLatencyMs = lastStopLatencyMs,
                    stopLatencyLabel = AudioTelemetryFormatting.formatStopLatency(lastStopLatencyMs)
                )
                _telemetry.value = emptyTelemetry().copy(
                    framesProcessed = framesProcessed,
                    readErrors = readErrors,
                    droppedSamples = droppedSamples,
                    recordingDurationMs = recordingDurationMs
                )
            }
        }
    }

    private fun handleSystemInterruption() {
        if (isRunning.get()) {
            stop(AudioStopReason.SYSTEM_INTERRUPTED)
        }
    }

    private fun snapshotWaveformArray(scratch: FloatArray, cursor: Int): FloatArray {
        val out = FloatArray(scratch.size)
        val firstPart = scratch.size - cursor
        System.arraycopy(scratch, cursor, out, 0, firstPart)
        if (cursor > 0) {
            System.arraycopy(scratch, 0, out, firstPart, cursor)
        }
        return out
    }

    private fun resetTelemetryStreams(
        keepStopLatency: Boolean,
        preserveSessionCounters: Boolean = true
    ) {
        val latency = if (keepStopLatency) lastStopLatencyMs else null
        val savedFrames = if (preserveSessionCounters) lastFramesProcessed else 0L
        val savedDropped = if (preserveSessionCounters) lastDroppedSamples else 0L
        _waveformState.value = emptyWaveform
        _levelMeterState.value = emptyLevel
        _durationSeconds.value = 0L
        _statsState.value = emptyStats.copy(
            framesProcessed = savedFrames,
            framesPerSecond = lastFramesPerSecond,
            framesPerSecondLabel = AudioTelemetryFormatting.formatFps(lastFramesPerSecond),
            readErrors = lastReadErrors,
            droppedSamples = lastDroppedSamples,
            stopLatencyMs = latency,
            stopLatencyLabel = AudioTelemetryFormatting.formatStopLatency(latency)
        )
        _telemetry.value = emptyTelemetry()
    }

    private fun logIntegritySummary(event: String) {
        try {
            // Non-sensitive numeric counters only. Zero audio samples, text, or identifiers.
            Log.i(
                INTEGRITY_LOG_TAG,
                "event=$event frames=$lastFramesProcessed fps=${AudioTelemetryFormatting.formatFps(lastFramesPerSecond)} " +
                    "readErrors=$lastReadErrors droppedSamples=$lastDroppedSamples " +
                    "buf=${ringBuffer.sizeSamples()}/${ringBuffer.capacitySamples} stopLatencyMs=${lastStopLatencyMs ?: -1}"
            )
        } catch (_: Throwable) {
            // Ignore stubbed android.util.Log during JVM unit tests.
        }
    }

    private fun emptyTelemetry(): AudioTelemetrySnapshot = AudioTelemetrySnapshot(
        bufferSamples = 0,
        bufferCapacitySamples = ringBuffer.capacitySamples
    )

    companion object {
        private const val MAX_CONSECUTIVE_READ_ERRORS = 5
        private const val INTEGRITY_LOG_INTERVAL_MS = 5_000L
        private const val INTEGRITY_LOG_TAG = "NovaAudioMetrics"

        fun createAndroidEngine(
            context: Context,
            config: AudioCaptureConfig = AudioCaptureConfig(),
            clock: Clock = SystemClockProvider
        ): AndroidAudioCaptureEngine {
            val appContext = context.applicationContext
            return AndroidAudioCaptureEngine(
                config = config,
                frameSourceFactory = { AndroidAudioRecordSource(appContext) },
                clock = clock
            )
        }
    }
}

/**
 * Real Android [AudioRecord] implementation of [PcmFrameSource].
 * Registers [AudioManager.AudioRecordingCallback] on API 29+ to detect OS silencing.
 */
class AndroidAudioRecordSource(
    private val appContext: Context
) : PcmFrameSource {

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var silencedBySystem: Boolean = false

    @Volatile
    private var recordingCallback: Any? = null

    override val isClientSilenced: Boolean
        get() = silencedBySystem

    @SuppressLint("MissingPermission")
    override fun open(
        config: AudioCaptureConfig,
        onInterrupted: (String) -> Unit
    ): PcmOpenResult {
        val channelMask = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT

        val minBufferSize = AudioRecord.getMinBufferSize(
            config.sampleRateHz,
            channelMask,
            encoding
        )
        if (minBufferSize == AudioRecord.ERROR ||
            minBufferSize == AudioRecord.ERROR_BAD_VALUE ||
            minBufferSize <= 0
        ) {
            return PcmOpenResult.Failed(
                error = AudioSourceError.UNSUPPORTED_CONFIG,
                detail = "getMinBufferSize returned $minBufferSize"
            )
        }

        val bufferSizeBytes = maxOf(minBufferSize, config.bytesPerFrame * 8)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                config.sampleRateHz,
                channelMask,
                encoding,
                bufferSizeBytes
            )
        } catch (_: SecurityException) {
            return PcmOpenResult.Failed(
                error = AudioSourceError.PERMISSION_DENIED,
                detail = "RECORD_AUDIO permission denied"
            )
        } catch (_: IllegalArgumentException) {
            return PcmOpenResult.Failed(
                error = AudioSourceError.UNSUPPORTED_CONFIG,
                detail = "AudioRecord rejected configuration"
            )
        } catch (_: Throwable) {
            return PcmOpenResult.Failed(
                error = AudioSourceError.INIT_FAILED,
                detail = "AudioRecord construction failed"
            )
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            try {
                record.release()
            } catch (_: Throwable) {
                // Ignore release error on uninitialized instance.
            }
            return PcmOpenResult.Failed(
                error = AudioSourceError.INIT_FAILED,
                detail = "AudioRecord state was ${record.state}"
            )
        }

        audioRecord = record
        silencedBySystem = false
        registerRecordingCallback(record, onInterrupted)

        return try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                close()
                PcmOpenResult.Failed(
                    error = AudioSourceError.START_FAILED,
                    detail = "recordingState=${record.recordingState}"
                )
            } else {
                PcmOpenResult.Ready
            }
        } catch (_: SecurityException) {
            close()
            PcmOpenResult.Failed(
                error = AudioSourceError.PERMISSION_DENIED,
                detail = "RECORD_AUDIO denied on startRecording"
            )
        } catch (_: Throwable) {
            close()
            PcmOpenResult.Failed(
                error = AudioSourceError.START_FAILED,
                detail = "startRecording threw"
            )
        }
    }

    override fun readFrame(target: ShortArray): Int {
        val record = audioRecord ?: return AudioRecord.ERROR_INVALID_OPERATION
        return try {
            record.read(target, 0, target.size, AudioRecord.READ_BLOCKING)
        } catch (_: Throwable) {
            AudioRecord.ERROR
        }
    }

    @Synchronized
    override fun close() {
        val record = audioRecord ?: return
        audioRecord = null
        unregisterRecordingCallback(record)
        try {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
            }
        } catch (_: Throwable) {
            // Safe cleanup only.
        }
        try {
            record.release()
        } catch (_: Throwable) {
            // Safe cleanup only.
        }
    }

    private fun registerRecordingCallback(
        record: AudioRecord,
        onInterrupted: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val callback = object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                    val mySessionId = record.audioSessionId
                    val mine = configs.firstOrNull { it.clientAudioSessionId == mySessionId }
                    if (mine != null && mine.isClientSilenced) {
                        silencedBySystem = true
                        onInterrupted("Capture silenced by Android")
                    }
                }
            }
            recordingCallback = callback
            record.registerAudioRecordingCallback(appContext.mainExecutor, callback)
        } catch (_: Throwable) {
            // Callback registration is best-effort.
        }
    }

    private fun unregisterRecordingCallback(record: AudioRecord) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val cb = recordingCallback as? AudioManager.AudioRecordingCallback ?: return
        recordingCallback = null
        try {
            record.unregisterAudioRecordingCallback(cb)
        } catch (_: Throwable) {
            // Safe cleanup only.
        }
    }
}
