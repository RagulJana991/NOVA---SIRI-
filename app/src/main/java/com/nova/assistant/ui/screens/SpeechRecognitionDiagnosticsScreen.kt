package com.nova.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nova.assistant.core.DiagnosticsFormatting
import com.nova.assistant.speech.asr.ModelAvailabilityStatus
import com.nova.assistant.speech.asr.NativeLibraryStatus
import com.nova.assistant.speech.asr.WhisperConfig
import com.nova.assistant.speech.asr.WhisperDiagnosticsUiState
import com.nova.assistant.speech.asr.WhisperEngineState
import com.nova.assistant.speech.asr.WhisperMemorySnapshot
import com.nova.assistant.models.ModelManagementUiState
import com.nova.assistant.speech.asr.RecognitionLanguage
import com.nova.assistant.speech.asr.BenchmarkMode
import com.nova.assistant.speech.asr.SpeechRecognitionSessionUiState
import com.nova.assistant.speech.asr.ThreadBenchmarkUiState
import com.nova.assistant.speech.audio.WaveformState
import com.nova.assistant.ui.components.BadgeTone
import com.nova.assistant.ui.components.DiagnosticBadge
import com.nova.assistant.ui.components.DiagnosticBadgeRow
import com.nova.assistant.ui.components.DiagnosticRow
import com.nova.assistant.ui.components.DiagnosticSectionCard
import com.nova.assistant.ui.components.ModelManagementSectionCard
import com.nova.assistant.ui.components.SpeechRecognitionSessionCard
import com.nova.assistant.ui.components.ThreadBenchmarkCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.nova.assistant.ui.theme.NovaPalette
import java.util.Locale

@Composable
fun SpeechRecognitionDiagnosticsScreen(
    uiState: WhisperDiagnosticsUiState,
    onBackClick: () -> Unit,
    onInitializeClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onReleaseClick: () -> Unit,
    modifier: Modifier = Modifier,
    modelState: ModelManagementUiState = ModelManagementUiState(),
    onImportModelClick: () -> Unit = {},
    onCancelImportClick: () -> Unit = {},
    onVerifyModelClick: () -> Unit = {},
    onLoadModelClick: () -> Unit = {},
    onUnloadModelClick: () -> Unit = {},
    onRunModelCyclesClick: () -> Unit = {},
    onRequestRemoveModelClick: () -> Unit = {},
    onConfirmRemoveModelClick: () -> Unit = {},
    onDismissRemoveModelClick: () -> Unit = {},
    sessionState: SpeechRecognitionSessionUiState = SpeechRecognitionSessionUiState(),
    waveformStateFlow: StateFlow<WaveformState> = MutableStateFlow(WaveformState.empty(64)),
    onLanguageSelected: (RecognitionLanguage) -> Unit = {},
    onStartListeningClick: () -> Unit = {},
    onStopAndTranscribeClick: () -> Unit = {},
    onCancelTranscriptionClick: () -> Unit = {},
    onClearTranscriptClick: () -> Unit = {},
    benchmarkState: ThreadBenchmarkUiState = ThreadBenchmarkUiState(),
    onBenchmarkModeSelected: (BenchmarkMode) -> Unit = {},
    onBenchmarkRefSelected: (Int) -> Unit = {},
    onBenchmarkCaptureClick: () -> Unit = {},
    onBenchmarkStopCaptureClick: () -> Unit = {},
    onBenchmarkStartClick: () -> Unit = {},
    onBenchmarkCancelClick: () -> Unit = {}
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(NovaPalette.Background)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "header") {
                AsrHeaderCard(uiState = uiState, onBackClick = onBackClick)
            }

            item(key = "controls") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onInitializeClick,
                        enabled = uiState.canInitialize,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NovaPalette.ElectricBlue,
                            contentColor = NovaPalette.TextPrimary,
                            disabledContainerColor = NovaPalette.SurfaceElevated,
                            disabledContentColor = NovaPalette.TextMuted
                        )
                    ) {
                        Text(
                            text = "Initialize Native Engine",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRefreshClick,
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, NovaPalette.Cyan.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = "Refresh Diagnostics",
                                style = MaterialTheme.typography.labelMedium,
                                color = NovaPalette.Cyan
                            )
                        }
                        OutlinedButton(
                            onClick = onReleaseClick,
                            enabled = uiState.canRelease,
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (uiState.canRelease) NovaPalette.StatusAlert else NovaPalette.SurfaceBorder
                            )
                        ) {
                            Text(
                                text = "Release Native Resources",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (uiState.canRelease) NovaPalette.StatusAlert else NovaPalette.TextMuted
                            )
                        }
                    }
                }
            }

            item(key = "engine_status") {
                DiagnosticSectionCard(
                    title = "Native Engine & Backend",
                    accentTag = "CPU ONLY"
                ) {
                    DiagnosticRow("Recognition Engine", uiState.recognitionEngineName)
                    DiagnosticBadgeRow(
                        label = "Native Library Status",
                        badgeText = uiState.nativeLibraryStatus.label,
                        tone = when (uiState.nativeLibraryStatus) {
                            NativeLibraryStatus.LOADED -> BadgeTone.OK
                            NativeLibraryStatus.NOT_LOADED -> BadgeTone.NEUTRAL
                            NativeLibraryStatus.UNAVAILABLE -> BadgeTone.ALERT
                        }
                    )
                    DiagnosticBadgeRow(
                        label = "Current Engine State",
                        badgeText = uiState.engineState.label,
                        tone = when (uiState.engineState) {
                            WhisperEngineState.NATIVE_READY,
                            WhisperEngineState.MODEL_READY -> BadgeTone.CYAN
                            WhisperEngineState.NOT_INITIALIZED,
                            WhisperEngineState.RELEASED -> BadgeTone.NEUTRAL
                            WhisperEngineState.MODEL_MISSING -> BadgeTone.WARN
                            WhisperEngineState.ERROR,
                            WhisperEngineState.UNAVAILABLE -> BadgeTone.ALERT
                            else -> BadgeTone.BLUE
                        }
                    )
                    DiagnosticRow("whisper.cpp Revision", uiState.pinnedRevision, valueIsMonospace = true)
                    DiagnosticRow("Reported Version", uiState.whisperVersion, valueIsMonospace = true)
                    StackedDiagnosticRow("Native Build Variant", uiState.buildVariant)
                    StackedDiagnosticRow("Compiled ARM Opts", uiState.compiledOptimizations)
                    DiagnosticRow("CPU Backend", uiState.backendInfo, valueIsMonospace = true)
                    DiagnosticRow("Device ABI", uiState.deviceAbi, valueIsMonospace = true)
                    DiagnosticRow(
                        label = "Available Processors",
                        value = if (uiState.availableProcessors > 0) "${uiState.availableProcessors}" else "Unavailable",
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        label = "Configured Threads",
                        value = if (uiState.configuredThreads > 0) "${uiState.configuredThreads}" else "Not set",
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        label = "Native Init Duration",
                        value = uiState.nativeInitDurationMs?.let { "$it ms" } ?: "Unavailable",
                        valueIsMonospace = true
                    )
                    StackedDiagnosticRow(
                        label = "Runtime CPU Features",
                        value = uiState.cpuFeatures
                    )
                    StackedDiagnosticRow(
                        label = "Runtime Fallback Status",
                        value = uiState.fallbackStatus,
                        monospace = false
                    )
                    StackedDiagnosticRow(
                        label = "Model Data Type",
                        value = uiState.modelDataType,
                        monospace = false
                    )
                    StackedDiagnosticRow(
                        label = "Active Kernel Path",
                        value = uiState.activeKernelInfo,
                        monospace = false
                    )
                    Text(
                        text = uiState.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextSecondary,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    if (!uiState.errorMessage.isNullOrBlank()) {
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaPalette.StatusAlert,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }

            item(key = "stt_session") {
                SpeechRecognitionSessionCard(
                    sessionState = sessionState,
                    modelState = modelState,
                    waveformStateFlow = waveformStateFlow,
                    onLanguageSelected = onLanguageSelected,
                    onStartListeningClick = onStartListeningClick,
                    onStopAndTranscribeClick = onStopAndTranscribeClick,
                    onCancelClick = onCancelTranscriptionClick,
                    onClearTranscriptClick = onClearTranscriptClick
                )
            }

            item(key = "thread_benchmark") {
                ThreadBenchmarkCard(
                    state = benchmarkState,
                    isModelLoaded = modelState.isLoadedInMemory,
                    onSelectMode = onBenchmarkModeSelected,
                    onSelectRef = onBenchmarkRefSelected,
                    onCaptureSampleClick = onBenchmarkCaptureClick,
                    onStopCaptureClick = onBenchmarkStopCaptureClick,
                    onStartBenchmarkClick = onBenchmarkStartClick,
                    onCancelBenchmarkClick = onBenchmarkCancelClick
                )
            }

            item(key = "model_management") {
                ModelManagementSectionCard(
                    state = modelState,
                    onImportClick = onImportModelClick,
                    onCancelImportClick = onCancelImportClick,
                    onVerifyClick = onVerifyModelClick,
                    onLoadClick = onLoadModelClick,
                    onUnloadClick = onUnloadModelClick,
                    onRunCyclesClick = onRunModelCyclesClick,
                    onRequestRemoveClick = onRequestRemoveModelClick,
                    onConfirmRemoveClick = onConfirmRemoveModelClick,
                    onDismissRemoveClick = onDismissRemoveModelClick
                )
            }

            item(key = "model_status") {
                DiagnosticSectionCard(
                    title = "Model Status",
                    accentTag = "NO AUTO-DOWNLOAD"
                ) {
                    DiagnosticBadgeRow(
                        label = "Model Availability",
                        badgeText = if (modelState.isInstalledOnDisk) "Installed" else uiState.modelAvailability.label,
                        tone = if (modelState.isInstalledOnDisk) BadgeTone.OK else BadgeTone.WARN
                    )
                    StackedDiagnosticRow(
                        label = "Model Loading Status",
                        value = uiState.modelLoadingStatus,
                        monospace = false
                    )
                    DiagnosticRow("Licence (Library)", WhisperConfig.LICENSE_NAME)
                    Text(
                        text = "Native library loading is distinct from model loading. Unloading a model frees only the whisper_context; libnova_whisper.so remains mapped in process memory.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextMuted,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }

            item(key = "memory") {
                DiagnosticSectionCard(
                    title = "Memory Snapshot",
                    accentTag = "NO SWAP"
                ) {
                    DiagnosticRow(
                        label = "Available System Memory",
                        value = formatBytes(uiState.memoryCurrent.availableSystemBytes),
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        label = "Kernel Total Memory",
                        value = formatBytes(uiState.memoryCurrent.totalSystemBytes),
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        label = "Nova Process PSS",
                        value = formatKb(uiState.memoryCurrent.novaPssKb),
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        label = "Native Heap Allocated",
                        value = DiagnosticsFormatting.formatMemoryBytesAdaptive(uiState.memoryCurrent.nativeHeapAllocatedBytes),
                        valueIsMonospace = true
                    )
                    uiState.memoryBeforeInit?.let { before ->
                        Spacer(modifier = Modifier.height(6.dp))
                        DiagnosticRow(
                            label = "Pre-Init PSS / Heap",
                            value = "${formatKb(before.novaPssKb)} / ${DiagnosticsFormatting.formatMemoryBytesAdaptive(before.nativeHeapAllocatedBytes)}",
                            valueIsMonospace = true
                        )
                    }
                    StackedDiagnosticRow(
                        label = "ggml System Info",
                        value = uiState.whisperSystemInfo
                    )
                }
            }

            item(key = "privacy") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = NovaPalette.Surface.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, NovaPalette.SurfaceBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "OFFLINE NATIVE BOUNDARY",
                            style = MaterialTheme.typography.labelMedium,
                            color = NovaPalette.Cyan
                        )
                        Text(
                            text = "Local whisper.cpp CPU backend only. No INTERNET permission, no cloud transcription, no API keys, no model auto-downloads, no audio persistence, and no transcript logging. Phase 1D.1 validates native build, 16 KB alignment, JNI lifecycle, and R8 survival only.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaPalette.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AsrHeaderCard(
    uiState: WhisperDiagnosticsUiState,
    onBackClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = NovaPalette.Surface,
        border = BorderStroke(1.dp, NovaPalette.ElectricBlue.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(
                    onClick = onBackClick,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, NovaPalette.SurfaceBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("< Back", style = MaterialTheme.typography.labelMedium, color = NovaPalette.TextPrimary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiagnosticBadge(
                        text = if (uiState.nativeLibraryStatus == NativeLibraryStatus.LOADED) "JNI READY" else "NATIVE IDLE",
                        tone = if (uiState.nativeLibraryStatus == NativeLibraryStatus.LOADED) BadgeTone.CYAN else BadgeTone.NEUTRAL
                    )
                    DiagnosticBadge(text = "SIMULATION", tone = BadgeTone.BLUE)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Speech Recognition Diagnostics",
                style = MaterialTheme.typography.displaySmall,
                color = NovaPalette.TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "whisper.cpp Native Inference Foundation (Phase 1D.1)",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Normal),
                color = NovaPalette.TextSecondary
            )
        }
    }
}

@Composable
private fun StackedDiagnosticRow(
    label: String,
    value: String,
    monospace: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = NovaPalette.Background,
            border = BorderStroke(1.dp, NovaPalette.SurfaceBorder.copy(alpha = 0.6f))
        ) {
            Text(
                text = value,
                style = if (monospace) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
                color = NovaPalette.Cyan,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
}

private fun formatBytes(bytes: Long?): String =
    DiagnosticsFormatting.formatGiB(bytes)

private fun formatKb(kb: Long?): String {
    if (kb == null || kb < 0L) return "Unavailable"
    val mib = kb / 1024.0
    return String.format(Locale.US, "%.1f MiB", mib)
}
