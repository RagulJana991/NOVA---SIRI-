package com.nova.assistant.speech.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground-only PCM capture engine backed by [AudioRecord] via [PcmFrameSource].
 *
 * Guarantees:
 * - Zero disk writes, zero sample logging, zero network transmission.
 * - Single active session enforced with atomic transition guard (no duplicate AudioRecord).
 * - Never auto-restarts after stop, lock, backgrounding, error, or system interruption.
 * - Runs blocking PCM reads exclusively on [ioDispatcher].
 * - Clears bounded 5-second [AudioRingBuffer] on every stop, interruption, or error path.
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
    private val zeroWaveform = List(config.waveformBarCount) { 0f }

    private val _status = MutableStateFlow(CaptureStatus.IDLE)
    override val status: StateFlow<CaptureStatus> = _status.asStateFlow()

    private val _telemetry = MutableStateFlow(emptyTelemetry())
    override val telemetry: StateFlow<AudioTelemetrySnapshot> = _telemetry.asStateFlow()

    private val _lastError = MutableStateFlow(AudioSourceError.NONE)
    override val lastError: StateFlow<AudioSourceError> = _lastError.asStateFlow()

    override val isAvailable: Boolean
        get() = true

    override fun start(scope: CoroutineScope): Boolean {
        synchronized(sessionLock) {
            if (!isRunning.compareAndSet(false, true)) {
                return false
            }
            _lastError.value = AudioSourceError.NONE
            _status.value = CaptureStatus.INITIALIZING
            ringBuffer.clear()
            silenceDetector.reset()
            _telemetry.value = emptyTelemetry()

            val source = frameSourceFactory()
            activeSource = source

            captureJob = scope.launch(ioDispatcher) {
                runCaptureLoop(source)
            }
            return true
        }
    }

    override fun stop(reason: AudioStopReason) {
        val jobToCancel: Job?
        val sourceToClose: PcmFrameSource?
        synchronized(sessionLock) {
            if (!isRunning.compareAndSet(true, false)) {
                // Already stopped; still ensure buffer is wiped and status reflects final state.
                ringBuffer.clear()
                _telemetry.value = emptyTelemetry()
                return
            }
            jobToCancel = captureJob
            sourceToClose = activeSource
            captureJob = null
            activeSource = null
        }

        // Immediately unblock any pending read() before cancelling the coroutine.
        try {
            sourceToClose?.close()
        } catch (_: Throwable) {
            // Safe cleanup only.
        }
        jobToCancel?.cancel()
        ringBuffer.clear()
        silenceDetector.reset()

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
        _telemetry.value = emptyTelemetry()
    }

    override fun clearBuffer() {
        ringBuffer.clear()
        _telemetry.value = _telemetry.value.copy(
            waveform = zeroWaveform,
            bufferSamples = 0,
            bufferUtilization = 0f
        )
    }

    private suspend fun runCaptureLoop(source: PcmFrameSource) {
        val frameSamples = ShortArray(config.samplesPerFrame)
        val waveformScratch = FloatArray(config.waveformBarCount)
        var waveformWriteCursor = 0
        var framesProcessed = 0L
        var readErrors = 0L
        var clippingCount = 0L
        var peakHoldDbfs = AudioFrameMetrics.SILENCE_FLOOR_DBFS
        var recordingDurationMs = 0L
        var lastUiEmitMs = 0L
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
            lastUiEmitMs = clock.currentTimeMillis()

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
                    consecutiveErrors += 1
                    if (readCount == AudioRecord.ERROR_DEAD_OBJECT || consecutiveErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                        terminalStatus = CaptureStatus.ERROR
                        terminalError = AudioSourceError.READ_ERROR
                        break
                    }
                    continue
                }

                if (readCount == 0) {
                    // Cooperatively yield on transient empty reads to avoid busy-spinning.
                    yield()
                    continue
                }

                consecutiveErrors = 0
                ringBuffer.write(frameSamples, readCount)
                val metrics = AudioLevelCalculator.analyze(frameSamples, readCount)
                val frameDurationMs = (readCount * 1000) / config.sampleRateHz
                silenceDetector.processFrame(metrics.dbfs, frameDurationMs)

                framesProcessed += 1
                recordingDurationMs += frameDurationMs.toLong()
                if (metrics.isClipping) clippingCount += 1
                if (metrics.dbfs > peakHoldDbfs) peakHoldDbfs = metrics.dbfs

                // Push one normalized amplitude point per frame into fixed-size waveform ring.
                waveformScratch[waveformWriteCursor] = metrics.normalizedAmplitude
                waveformWriteCursor = (waveformWriteCursor + 1) % waveformScratch.size

                val nowMs = clock.currentTimeMillis()
                if (nowMs - lastUiEmitMs >= config.uiEmitIntervalMs) {
                    lastUiEmitMs = nowMs
                    _telemetry.value = AudioTelemetrySnapshot(
                        waveform = snapshotWaveform(waveformScratch, waveformWriteCursor),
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
                        readErrors = readErrors,
                        bufferUtilization = ringBuffer.utilizationFraction(),
                        bufferSamples = ringBuffer.sizeSamples(),
                        bufferCapacitySamples = ringBuffer.capacitySamples,
                        isClientSilenced = source.isClientSilenced
                    )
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
            // Always wipe audio scratch memory and release hardware resources.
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
                _telemetry.value = emptyTelemetry().copy(
                    framesProcessed = framesProcessed,
                    readErrors = readErrors,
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

    private fun snapshotWaveform(scratch: FloatArray, cursor: Int): List<Float> {
        val result = ArrayList<Float>(scratch.size)
        for (i in scratch.indices) {
            result.add(scratch[(cursor + i) % scratch.size])
        }
        return result
    }

    private fun emptyTelemetry(): AudioTelemetrySnapshot = AudioTelemetrySnapshot(
        waveform = zeroWaveform,
        bufferSamples = 0,
        bufferCapacitySamples = ringBuffer.capacitySamples
    )

    companion object {
        private const val MAX_CONSECUTIVE_READ_ERRORS = 5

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
            // Callback registration is best-effort; capture still works safely without it.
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
