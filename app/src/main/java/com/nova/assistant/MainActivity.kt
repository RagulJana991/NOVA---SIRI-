package com.nova.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nova.assistant.diagnostics.AndroidDiagnosticsProvider
import com.nova.assistant.diagnostics.DiagnosticsViewModel
import com.nova.assistant.models.AndroidModelMemoryProvider
import com.nova.assistant.models.FileModelStorage
import com.nova.assistant.models.ModelImporter
import com.nova.assistant.models.ModelManagementViewModel
import com.nova.assistant.speech.asr.AndroidBenchmarkTelemetryProvider
import com.nova.assistant.speech.asr.AndroidWhisperDiagnosticsProvider
import com.nova.assistant.speech.asr.SpeechRecognitionViewModel
import com.nova.assistant.speech.asr.ThreadBenchmarkViewModel
import com.nova.assistant.speech.asr.WhisperDiagnosticsViewModel
import com.nova.assistant.speech.asr.WhisperNativeBridge
import com.nova.assistant.speech.audio.AndroidAudioCaptureEngine
import com.nova.assistant.speech.audio.AudioCaptureViewModel
import com.nova.assistant.speech.audio.AudioStopReason
import com.nova.assistant.speech.coordination.AudioCoordinator
import com.nova.assistant.speech.tts.AndroidAudioFocusController
import com.nova.assistant.speech.tts.AndroidTextToSpeechEngine
import com.nova.assistant.speech.tts.SpeechOutputViewModel
import com.nova.assistant.ui.screens.AudioDiagnosticsScreen
import com.nova.assistant.ui.screens.DiagnosticsScreen
import com.nova.assistant.ui.screens.SpeechRecognitionDiagnosticsScreen
import com.nova.assistant.ui.screens.VoiceDiagnosticsScreen
import com.nova.assistant.ui.theme.NovaTheme

private enum class NovaRoute {
    DIAGNOSTICS,
    AUDIO_DIAGNOSTICS,
    VOICE_DIAGNOSTICS,
    ASR_DIAGNOSTICS
}

class MainActivity : ComponentActivity() {

    // Shared mutual-exclusion coordinator preventing simultaneous mic capture and TTS playback.
    private val audioCoordinator = AudioCoordinator()

    private val diagnosticsViewModel: DiagnosticsViewModel by viewModels {
        DiagnosticsViewModel.Factory(
            provider = AndroidDiagnosticsProvider(applicationContext),
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE
        )
    }

    // Single shared AudioCaptureEngine owner (prevents opening a second AudioRecord).
    private val sharedAudioEngine: AndroidAudioCaptureEngine by lazy {
        AndroidAudioCaptureEngine.createAndroidEngine(applicationContext)
    }

    private val audioCaptureViewModel: AudioCaptureViewModel by viewModels {
        AudioCaptureViewModel.Factory(engine = sharedAudioEngine)
    }

    private val speechOutputViewModel: SpeechOutputViewModel by viewModels {
        SpeechOutputViewModel.Factory(
            engine = AndroidTextToSpeechEngine(applicationContext),
            coordinator = audioCoordinator,
            focusController = AndroidAudioFocusController(applicationContext),
            stopMicrophoneAndClear = {
                audioCaptureViewModel.stopCapture(AudioStopReason.USER_STOP)
            }
        )
    }

    private val whisperDiagnosticsViewModel: WhisperDiagnosticsViewModel by viewModels {
        WhisperDiagnosticsViewModel.Factory(
            nativeBridge = WhisperNativeBridge,
            diagnosticsProvider = AndroidWhisperDiagnosticsProvider(applicationContext)
        )
    }

    private val modelManagementViewModel: ModelManagementViewModel by viewModels {
        val storage = FileModelStorage.createAppPrivate(applicationContext)
        ModelManagementViewModel.Factory(
            storage = storage,
            importer = ModelImporter(storage),
            nativeBridge = WhisperNativeBridge,
            recognizer = whisperDiagnosticsViewModel.recognizer,
            memoryProvider = AndroidModelMemoryProvider(applicationContext)
        )
    }

    private val speechRecognitionViewModel: SpeechRecognitionViewModel by viewModels {
        SpeechRecognitionViewModel.Factory(
            audioEngine = sharedAudioEngine,
            audioCoordinator = audioCoordinator,
            nativeBridge = WhisperNativeBridge
        )
    }

    private val threadBenchmarkViewModel: ThreadBenchmarkViewModel by viewModels {
        ThreadBenchmarkViewModel.Factory(
            audioEngine = sharedAudioEngine,
            audioCoordinator = audioCoordinator,
            nativeBridge = WhisperNativeBridge,
            telemetryProvider = AndroidBenchmarkTelemetryProvider(applicationContext)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            NovaTheme {
                var currentRoute by rememberSaveable { mutableStateOf(NovaRoute.DIAGNOSTICS) }
                val lifecycleOwner = LocalLifecycleOwner.current

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { isGranted ->
                    val shouldShowRationale = ActivityCompat.shouldShowRequestPermissionRationale(
                        this@MainActivity,
                        Manifest.permission.RECORD_AUDIO
                    )
                    if (isGranted) {
                        if (currentRoute == NovaRoute.AUDIO_DIAGNOSTICS && audioCoordinator.tryAcquireForListening()) {
                            audioCaptureViewModel.onPermissionResult(
                                granted = true,
                                shouldShowRationale = shouldShowRationale
                            )
                        } else {
                            audioCaptureViewModel.syncPermissionState(
                                isGranted = true,
                                shouldShowRationale = shouldShowRationale
                            )
                        }
                    } else {
                        audioCaptureViewModel.onPermissionResult(
                            granted = false,
                            shouldShowRationale = shouldShowRationale
                        )
                    }
                    diagnosticsViewModel.refreshDiagnostics()
                }

                // Stop mic & TTS on backgrounding, pause, or lock; sync permission on resume (no auto-restart).
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_PAUSE,
                            Lifecycle.Event.ON_STOP -> {
                                threadBenchmarkViewModel.clearOnLeaveLockOrBackground()
                                speechRecognitionViewModel.onLockOrBackground()
                                audioCaptureViewModel.onAppBackgrounded()
                                audioCoordinator.releaseListening("Mic stopped on background")
                                speechOutputViewModel.onAppBackgroundedOrLocked()
                            }
                            Lifecycle.Event.ON_RESUME -> {
                                diagnosticsViewModel.refreshDiagnostics()
                                syncAudioPermissionState()
                                if (isDeviceLocked()) {
                                    threadBenchmarkViewModel.clearOnLeaveLockOrBackground()
                                    speechRecognitionViewModel.onLockOrBackground()
                                    audioCaptureViewModel.onDeviceLocked()
                                    audioCoordinator.releaseListening("Mic stopped on lock")
                                    speechOutputViewModel.onAppBackgroundedOrLocked()
                                }
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)

                    val screenOffReceiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                                threadBenchmarkViewModel.clearOnLeaveLockOrBackground()
                                speechRecognitionViewModel.onLockOrBackground()
                                audioCaptureViewModel.onDeviceLocked()
                                audioCoordinator.releaseListening("Mic stopped on screen off")
                                speechOutputViewModel.onAppBackgroundedOrLocked()
                            }
                        }
                    }
                    ContextCompat.registerReceiver(
                        this@MainActivity,
                        screenOffReceiver,
                        IntentFilter(Intent.ACTION_SCREEN_OFF),
                        ContextCompat.RECEIVER_NOT_EXPORTED
                    )

                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        try {
                            unregisterReceiver(screenOffReceiver)
                        } catch (_: IllegalArgumentException) {
                            // Receiver already unregistered.
                        }
                    }
                }

                when (currentRoute) {
                    NovaRoute.DIAGNOSTICS -> {
                        val uiState by diagnosticsViewModel.uiState.collectAsStateWithLifecycle()
                        DiagnosticsScreen(
                            uiState = uiState,
                            onRefreshClick = diagnosticsViewModel::refreshDiagnostics,
                            onOpenAudioDiagnosticsClick = {
                                speechOutputViewModel.stopSpeaking()
                                currentRoute = NovaRoute.AUDIO_DIAGNOSTICS
                            },
                            onOpenVoiceDiagnosticsClick = {
                                audioCaptureViewModel.onScreenLeft()
                                audioCoordinator.releaseListening("Left audio screen")
                                currentRoute = NovaRoute.VOICE_DIAGNOSTICS
                            },
                            onOpenAsrDiagnosticsClick = {
                                audioCaptureViewModel.onScreenLeft()
                                audioCoordinator.releaseListening("Left audio screen")
                                speechOutputViewModel.stopSpeaking()
                                whisperDiagnosticsViewModel.refreshDiagnostics()
                                currentRoute = NovaRoute.ASR_DIAGNOSTICS
                            }
                        )
                    }

                    NovaRoute.AUDIO_DIAGNOSTICS -> {
                        LaunchedEffect(Unit) {
                            syncAudioPermissionState()
                        }

                        val handleBack = {
                            audioCaptureViewModel.onScreenLeft()
                            audioCoordinator.releaseListening("Left audio screen")
                            diagnosticsViewModel.refreshDiagnostics()
                            currentRoute = NovaRoute.DIAGNOSTICS
                        }

                        BackHandler(onBack = handleBack)

                        AudioDiagnosticsScreen(
                            controlStateFlow = audioCaptureViewModel.controlState,
                            waveformStateFlow = audioCaptureViewModel.waveformState,
                            levelMeterStateFlow = audioCaptureViewModel.levelMeterState,
                            statsStateFlow = audioCaptureViewModel.statsState,
                            durationSecondsFlow = audioCaptureViewModel.durationSeconds,
                            displayModeFlow = audioCaptureViewModel.displayMode,
                            onDisplayModeChange = audioCaptureViewModel::setDisplayMode,
                            onBackClick = handleBack,
                            onStartClick = {
                                val granted = hasRecordAudioPermission()
                                syncAudioPermissionState()
                                if (granted) {
                                    if (audioCoordinator.tryAcquireForListening()) {
                                        val started = audioCaptureViewModel.startCaptureIfAllowed()
                                        if (!started) audioCoordinator.releaseListening("Mic start rejected")
                                    }
                                } else {
                                    audioCaptureViewModel.markPermissionRequestLaunched()
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            onStopClick = {
                                audioCaptureViewModel.stopCapture()
                                audioCoordinator.releaseListening("Mic stopped by user")
                            },
                            onGlobalMicDisabledChange = { disabled ->
                                audioCaptureViewModel.setGlobalMicDisabled(disabled)
                                if (disabled) audioCoordinator.releaseListening("Global mic off")
                            },
                            onOpenSettingsClick = {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null)
                                )
                                startActivity(intent)
                            }
                        )
                    }

                    NovaRoute.VOICE_DIAGNOSTICS -> {
                        val voiceState by speechOutputViewModel.uiState.collectAsStateWithLifecycle()

                        val handleBack = {
                            speechOutputViewModel.stopSpeaking()
                            diagnosticsViewModel.refreshDiagnostics()
                            currentRoute = NovaRoute.DIAGNOSTICS
                        }

                        BackHandler(onBack = handleBack)

                        VoiceDiagnosticsScreen(
                            uiState = voiceState,
                            onBackClick = handleBack,
                            onInitializeClick = speechOutputViewModel::initializeEngine,
                            onVoiceSelected = speechOutputViewModel::selectVoice,
                            onRateChange = speechOutputViewModel::setSpeechRate,
                            onPitchChange = speechOutputViewModel::setPitch,
                            onResetSettingsClick = speechOutputViewModel::resetVoiceSettings,
                            onSelectUtterance = speechOutputViewModel::selectTestUtterance,
                            onCustomTextChange = speechOutputViewModel::updateCustomText,
                            onClearCustomTextClick = speechOutputViewModel::clearCustomText,
                            onSpeakClick = speechOutputViewModel::speakSelectedOrCustom,
                            onStopClick = speechOutputViewModel::stopSpeaking,
                            onStartBenchmarkClick = speechOutputViewModel::startWarmBenchmark,
                            onStopBenchmarkClick = speechOutputViewModel::stopBenchmark,
                            onSetAirplaneVerification = speechOutputViewModel::setAirplaneModeVerification
                        )
                    }

                    NovaRoute.ASR_DIAGNOSTICS -> {
                        val asrState by whisperDiagnosticsViewModel.uiState.collectAsStateWithLifecycle()
                        val modelState by modelManagementViewModel.uiState.collectAsStateWithLifecycle()
                        val sessionState by speechRecognitionViewModel.uiState.collectAsStateWithLifecycle()
                        val benchmarkState by threadBenchmarkViewModel.uiState.collectAsStateWithLifecycle()

                        LaunchedEffect(modelState.isLoadedInMemory) {
                            whisperDiagnosticsViewModel.refreshDiagnostics()
                        }

                        val modelPickerLauncher = rememberLauncherForActivityResult(
                            contract = ActivityResultContracts.OpenDocument()
                        ) { uri ->
                            if (uri != null) {
                                val sizeBytes = queryDocumentSize(uri)
                                modelManagementViewModel.startImport(
                                    openStream = { contentResolver.openInputStream(uri) },
                                    reportedSizeBytes = sizeBytes
                                )
                            }
                        }

                        val handleBack = {
                            threadBenchmarkViewModel.clearOnLeaveLockOrBackground()
                            speechRecognitionViewModel.onLockOrBackground()
                            diagnosticsViewModel.refreshDiagnostics()
                            currentRoute = NovaRoute.DIAGNOSTICS
                        }

                        BackHandler(onBack = handleBack)

                        SpeechRecognitionDiagnosticsScreen(
                            uiState = asrState,
                            modelState = modelState,
                            sessionState = sessionState,
                            benchmarkState = benchmarkState,
                            waveformStateFlow = speechRecognitionViewModel.waveformState,
                            onBackClick = handleBack,
                            onInitializeClick = {
                                whisperDiagnosticsViewModel.initializeNative()
                                modelManagementViewModel.refreshDiagnostics()
                            },
                            onRefreshClick = {
                                whisperDiagnosticsViewModel.refreshDiagnostics()
                                modelManagementViewModel.refreshDiagnostics()
                            },
                            onReleaseClick = {
                                threadBenchmarkViewModel.clearOnLeaveLockOrBackground()
                                speechRecognitionViewModel.onLockOrBackground()
                                whisperDiagnosticsViewModel.releaseNative()
                                modelManagementViewModel.refreshDiagnostics()
                            },
                            onImportModelClick = {
                                modelPickerLauncher.launch(arrayOf("*/*"))
                            },
                            onCancelImportClick = modelManagementViewModel::cancelActiveImport,
                            onVerifyModelClick = modelManagementViewModel::verifyInstalledModel,
                            onLoadModelClick = modelManagementViewModel::loadModel,
                            onUnloadModelClick = {
                                if (!sessionState.isTranscribing && !benchmarkState.isRunning) {
                                    modelManagementViewModel.unloadModel()
                                }
                            },
                            onRunModelCyclesClick = {
                                if (!sessionState.isTranscribing && !sessionState.isListening && !benchmarkState.isRunning) {
                                    modelManagementViewModel.runLoadUnloadCycles(5)
                                }
                            },
                            onRequestRemoveModelClick = modelManagementViewModel::requestRemoveConfirmation,
                            onConfirmRemoveModelClick = modelManagementViewModel::confirmRemoveInstalledModel,
                            onDismissRemoveModelClick = modelManagementViewModel::dismissRemoveConfirmation,
                            onLanguageSelected = speechRecognitionViewModel::selectLanguage,
                            onStartListeningClick = {
                                if (hasRecordAudioPermission()) {
                                    speechRecognitionViewModel.startListening(
                                        hasMicPermission = true,
                                        isModelReady = modelState.isLoadedInMemory,
                                        modelLoadDurationMs = modelState.modelLoadDurationMs
                                    )
                                } else {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            onStopAndTranscribeClick = {
                                speechRecognitionViewModel.stopAndTranscribe()
                            },
                            onCancelTranscriptionClick = {
                                speechRecognitionViewModel.cancel()
                            },
                            onClearTranscriptClick = speechRecognitionViewModel::clearTranscript,
                            onBenchmarkModeSelected = threadBenchmarkViewModel::selectMode,
                            onBenchmarkRefSelected = threadBenchmarkViewModel::selectReferenceSentence,
                            onBenchmarkCaptureClick = {
                                if (hasRecordAudioPermission()) {
                                    threadBenchmarkViewModel.startSampleCapture(
                                        hasMicPermission = true,
                                        isModelLoaded = modelState.isLoadedInMemory
                                    )
                                } else {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            onBenchmarkStopCaptureClick = {
                                threadBenchmarkViewModel.stopSampleCapture()
                            },
                            onBenchmarkStartClick = {
                                threadBenchmarkViewModel.startBenchmark(
                                    languageCode = sessionState.selectedLanguage.whisperCode
                                )
                            },
                            onBenchmarkCancelClick = threadBenchmarkViewModel::cancelBenchmark
                        )
                    }
                }
            }
        }
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    private fun syncAudioPermissionState() {
        val granted = hasRecordAudioPermission()
        val rationale = ActivityCompat.shouldShowRequestPermissionRationale(
            this,
            Manifest.permission.RECORD_AUDIO
        )
        audioCaptureViewModel.syncPermissionState(
            isGranted = granted,
            shouldShowRationale = rationale
        )
    }

    private fun queryDocumentSize(uri: Uri): Long? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else null
            } else {
                null
            }
        }
    } catch (_: Throwable) {
        null
    }

    private fun isDeviceLocked(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isKeyguardLocked
    }
}
