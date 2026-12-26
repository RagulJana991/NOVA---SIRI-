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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nova.assistant.BuildConfig
import com.nova.assistant.speech.audio.AudioCaptureConfig
import com.nova.assistant.speech.audio.AudioControlState
import com.nova.assistant.speech.audio.AudioStatsState
import com.nova.assistant.speech.audio.AudioTelemetryFormatting
import com.nova.assistant.speech.audio.CaptureStatus
import com.nova.assistant.speech.audio.LevelMeterState
import com.nova.assistant.speech.audio.MicrophonePermissionStatus
import com.nova.assistant.speech.audio.TelemetryDisplayMode
import com.nova.assistant.speech.audio.WaveformState
import com.nova.assistant.ui.components.BadgeTone
import com.nova.assistant.ui.components.DeferredLevelMeterBar
import com.nova.assistant.ui.components.DiagnosticBadge
import com.nova.assistant.ui.components.DiagnosticBadgeRow
import com.nova.assistant.ui.components.DiagnosticRow
import com.nova.assistant.ui.components.DiagnosticSectionCard
import com.nova.assistant.ui.components.UsageMeter
import com.nova.assistant.ui.components.WaveformVisualizer
import com.nova.assistant.ui.theme.NovaPalette
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Optimized Audio Diagnostics screen with isolated, multi-rate StateFlow collection:
 * - Control / permission / status: on change only
 * - Waveform: ~15 FPS (draw-phase read, zero screen recomposition)
 * - Level meter: 10 FPS (draw-phase bar, leaf text)
 * - Numerical stats & buffer: 2 FPS (leaf card)
 * - Recording duration: 1 FPS (leaf text)
 */
@Composable
fun AudioDiagnosticsScreen(
    controlStateFlow: StateFlow<AudioControlState>,
    waveformStateFlow: StateFlow<WaveformState>,
    levelMeterStateFlow: StateFlow<LevelMeterState>,
    statsStateFlow: StateFlow<AudioStatsState>,
    durationSecondsFlow: StateFlow<Long>,
    displayModeFlow: StateFlow<TelemetryDisplayMode>,
    onDisplayModeChange: (TelemetryDisplayMode) -> Unit,
    onBackClick: () -> Unit,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onGlobalMicDisabledChange: (Boolean) -> Unit,
    onOpenSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val backgroundBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                NovaPalette.ElectricBlueSoft.copy(alpha = 0.34f),
                NovaPalette.Background,
                NovaPalette.Background
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "header") {
                AudioHeaderSection(
                    controlStateFlow = controlStateFlow,
                    onBackClick = onBackClick
                )
            }

            item(key = "listening_banner") {
                ListeningBannerSection(
                    controlStateFlow = controlStateFlow,
                    durationSecondsFlow = durationSecondsFlow,
                    displayModeFlow = displayModeFlow
                )
            }

            if (BuildConfig.ENABLE_PROFILING_CONTROLS) {
                item(key = "profiling_mode") {
                    DebugTelemetryModeCard(
                        displayModeFlow = displayModeFlow,
                        onDisplayModeChange = onDisplayModeChange
                    )
                }
            }

            item(key = "waveform_and_level") {
                DiagnosticSectionCard(
                    title = "Live Waveform & Level",
                    accentTag = "15 / 10 / 2 FPS"
                ) {
                    WaveformLeaf(
                        waveformStateFlow = waveformStateFlow,
                        displayModeFlow = displayModeFlow
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    LevelMeterLeaf(
                        levelMeterStateFlow = levelMeterStateFlow,
                        displayModeFlow = displayModeFlow
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    AudioStatsLeaf(
                        controlStateFlow = controlStateFlow,
                        statsStateFlow = statsStateFlow,
                        displayModeFlow = displayModeFlow
                    )
                    Text(
                        text = "dBFS is relative to digital full scale, not calibrated SPL. Energy-based detection measures level only and does not reliably identify human speech.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextMuted,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }

            item(key = "actions") {
                ActionButtonsSection(
                    controlStateFlow = controlStateFlow,
                    onStartClick = onStartClick,
                    onStopClick = onStopClick
                )
            }

            item(key = "controls") {
                ControlsSection(
                    controlStateFlow = controlStateFlow,
                    onGlobalMicDisabledChange = onGlobalMicDisabledChange,
                    onOpenSettingsClick = onOpenSettingsClick
                )
            }

            item(key = "stream_buffer") {
                StreamBufferSection(
                    controlStateFlow = controlStateFlow,
                    statsStateFlow = statsStateFlow,
                    durationSecondsFlow = durationSecondsFlow,
                    displayModeFlow = displayModeFlow
                )
            }

            item(key = "privacy") {
                PrivacyFooterCard()
            }
        }
    }
}

@Composable
private fun AudioHeaderSection(
    controlStateFlow: StateFlow<AudioControlState>,
    onBackClick: () -> Unit
) {
    val control by controlStateFlow.collectAsStateWithLifecycle()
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
                    Text(
                        text = "< Back",
                        style = MaterialTheme.typography.labelMedium,
                        color = NovaPalette.TextPrimary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiagnosticBadge(
                        text = if (control.isListening) "LIVE MIC" else "MIC IDLE",
                        tone = if (control.isListening) BadgeTone.CYAN else BadgeTone.NEUTRAL
                    )
                    DiagnosticBadge(
                        text = control.runtimeMode.badgeLabel,
                        tone = BadgeTone.BLUE
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Audio Diagnostics",
                style = MaterialTheme.typography.displaySmall,
                color = NovaPalette.TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Foreground Microphone & PCM Signal Foundation",
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextSecondary
            )
        }
    }
}

@Composable
private fun ListeningBannerSection(
    controlStateFlow: StateFlow<AudioControlState>,
    durationSecondsFlow: StateFlow<Long>,
    displayModeFlow: StateFlow<TelemetryDisplayMode>
) {
    val control by controlStateFlow.collectAsStateWithLifecycle()
    if (!control.isListening) return

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = NovaPalette.CyanSoft,
        border = BorderStroke(1.dp, NovaPalette.Cyan.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(NovaPalette.Cyan)
                )
                Text(
                    text = "LISTENING — MICROPHONE ACTIVE",
                    style = MaterialTheme.typography.labelMedium,
                    color = NovaPalette.Cyan
                )
            }
            DurationLeafText(
                durationSecondsFlow = durationSecondsFlow,
                displayModeFlow = displayModeFlow
            )
        }
    }
}

@Composable
private fun DurationLeafText(
    durationSecondsFlow: StateFlow<Long>,
    displayModeFlow: StateFlow<TelemetryDisplayMode>
) {
    val displayMode by displayModeFlow.collectAsStateWithLifecycle()
    val frozen = displayMode == TelemetryDisplayMode.NO_METRICS ||
        displayMode == TelemetryDisplayMode.FROZEN_ALL
    val text = if (frozen) {
        "Frozen"
    } else {
        val seconds by durationSecondsFlow.collectAsStateWithLifecycle()
        AudioTelemetryFormatting.formatDurationSeconds(seconds)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = NovaPalette.TextPrimary
    )
}

@Composable
private fun WaveformLeaf(
    waveformStateFlow: StateFlow<WaveformState>,
    displayModeFlow: StateFlow<TelemetryDisplayMode>
) {
    val displayMode by displayModeFlow.collectAsStateWithLifecycle()
    val waveformEnabled = displayMode == TelemetryDisplayMode.FULL ||
        displayMode == TelemetryDisplayMode.NO_METRICS
    val emptyWaveform = remember { WaveformState.empty(AudioCaptureConfig().waveformBarCount) }

    if (waveformEnabled) {
        val waveformState = waveformStateFlow.collectAsStateWithLifecycle()
        WaveformVisualizer(waveformProvider = { waveformState.value })
    } else {
        WaveformVisualizer(waveformProvider = { emptyWaveform })
    }
}

@Composable
private fun LevelMeterLeaf(
    levelMeterStateFlow: StateFlow<LevelMeterState>,
    displayModeFlow: StateFlow<TelemetryDisplayMode>
) {
    val displayMode by displayModeFlow.collectAsStateWithLifecycle()
    val metricsEnabled = displayMode == TelemetryDisplayMode.FULL ||
        displayMode == TelemetryDisplayMode.NO_WAVEFORM

    if (!metricsEnabled) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Live audio level (frozen)",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaPalette.TextMuted
                )
                Text(
                    text = "Frozen",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            DeferredLevelMeterBar(
                fractionProvider = { 0f },
                isWarningProvider = { false }
            )
        }
        return
    }

    val levelState = levelMeterStateFlow.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Live audio level (${levelState.value.dbfsLabel})",
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextMuted
            )
            Text(
                text = "${(levelState.value.normalizedAmplitude * 100f).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = if (levelState.value.isClipping) NovaPalette.StatusAlert else NovaPalette.Cyan
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        DeferredLevelMeterBar(
            fractionProvider = { if (levelState.value.isActive) levelState.value.normalizedAmplitude else 0f },
            isWarningProvider = { levelState.value.isClipping }
        )
    }
}

@Composable
private fun AudioStatsLeaf(
    controlStateFlow: StateFlow<AudioControlState>,
    statsStateFlow: StateFlow<AudioStatsState>,
    displayModeFlow: StateFlow<TelemetryDisplayMode>
) {
    val displayMode by displayModeFlow.collectAsStateWithLifecycle()
    val control by controlStateFlow.collectAsStateWithLifecycle()
    val metricsEnabled = displayMode == TelemetryDisplayMode.FULL ||
        displayMode == TelemetryDisplayMode.NO_WAVEFORM

    if (!metricsEnabled) {
        DiagnosticRow("RMS / Peak Amplitude", "Frozen (debug mode)", valueIsMonospace = true)
        DiagnosticRow("Peak Hold (dBFS)", "Frozen", valueIsMonospace = true)
        DiagnosticBadgeRow("Clipping Status", "Frozen", BadgeTone.NEUTRAL)
        DiagnosticBadgeRow("Activity (Energy-based)", "Frozen", BadgeTone.NEUTRAL)
        DiagnosticRow("Silence Duration", "Frozen", valueIsMonospace = true)
        return
    }

    val stats by statsStateFlow.collectAsStateWithLifecycle()
    DiagnosticRow("RMS / Peak Amplitude", stats.rmsPeakLabel, valueIsMonospace = true)
    DiagnosticRow("Peak Hold (dBFS)", stats.peakHoldLabel, valueIsMonospace = true)
    DiagnosticBadgeRow(
        label = "Clipping Status",
        badgeText = if (stats.isClipping) {
            "CLIPPING (${stats.clippingCount})"
        } else {
            "Clear (${stats.clippingCount})"
        },
        tone = if (stats.isClipping) BadgeTone.ALERT else BadgeTone.OK
    )
    DiagnosticBadgeRow(
        label = "Activity (Energy-based)",
        badgeText = when {
            !control.isListening -> "Inactive"
            stats.isCalibrating -> "Calibrating..."
            stats.isAudioActive -> "Audio Activity"
            else -> "Silence"
        },
        tone = when {
            !control.isListening -> BadgeTone.NEUTRAL
            stats.isCalibrating -> BadgeTone.BLUE
            stats.isAudioActive -> BadgeTone.CYAN
            else -> BadgeTone.OK
        }
    )
    DiagnosticRow("Silence Duration", stats.silenceDurationLabel, valueIsMonospace = true)
}

@Composable
private fun ActionButtonsSection(
    controlStateFlow: StateFlow<AudioControlState>,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit
) {
    val control by controlStateFlow.collectAsStateWithLifecycle()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onStartClick,
            enabled = control.canStart,
            modifier = Modifier
                .weight(1f)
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
                text = "Start Mic Test",
                style = MaterialTheme.typography.titleMedium
            )
        }
        OutlinedButton(
            onClick = onStopClick,
            enabled = control.isBusy,
            modifier = Modifier
                .weight(0.75f)
                .height(50.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(
                1.dp,
                if (control.isBusy) NovaPalette.StatusAlert else NovaPalette.SurfaceBorder
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = if (control.isBusy) NovaPalette.StatusAlert else NovaPalette.TextMuted
            )
        ) {
            Text(
                text = "Stop",
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

@Composable
private fun ControlsSection(
    controlStateFlow: StateFlow<AudioControlState>,
    onGlobalMicDisabledChange: (Boolean) -> Unit,
    onOpenSettingsClick: () -> Unit
) {
    val control by controlStateFlow.collectAsStateWithLifecycle()
    DiagnosticSectionCard(
        title = "Microphone Controls & Access",
        accentTag = "FOREGROUND"
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Global Microphone Off",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = NovaPalette.TextPrimary
                )
                Text(
                    text = if (control.globalMicDisabled) {
                        "Disabled — capture blocked and buffer cleared."
                    } else {
                        "Toggle on to block microphone access immediately."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaPalette.TextSecondary
                )
            }
            Switch(
                checked = control.globalMicDisabled,
                onCheckedChange = onGlobalMicDisabledChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = NovaPalette.StatusAlert,
                    checkedTrackColor = NovaPalette.StatusAlertBg,
                    uncheckedThumbColor = NovaPalette.Cyan,
                    uncheckedTrackColor = NovaPalette.SurfaceElevated
                )
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        DiagnosticBadgeRow(
            label = "Microphone Permission",
            badgeText = control.permissionStatus.label,
            tone = when (control.permissionStatus) {
                MicrophonePermissionStatus.GRANTED -> BadgeTone.OK
                MicrophonePermissionStatus.DENIED,
                MicrophonePermissionStatus.NOT_REQUESTED -> BadgeTone.WARN
                MicrophonePermissionStatus.PERMANENTLY_DENIED,
                MicrophonePermissionStatus.REVOKED -> BadgeTone.ALERT
                MicrophonePermissionStatus.UNAVAILABLE -> BadgeTone.NEUTRAL
            }
        )
        DiagnosticBadgeRow(
            label = "Audio Capture State",
            badgeText = control.captureStatus.label,
            tone = when (control.captureStatus) {
                CaptureStatus.LISTENING -> BadgeTone.CYAN
                CaptureStatus.INITIALIZING,
                CaptureStatus.REQUESTING_PERMISSION -> BadgeTone.BLUE
                CaptureStatus.INTERRUPTED,
                CaptureStatus.ERROR -> BadgeTone.ALERT
                CaptureStatus.IDLE,
                CaptureStatus.STOPPED -> BadgeTone.NEUTRAL
            }
        )
        Text(
            text = control.statusDetail,
            style = MaterialTheme.typography.bodySmall,
            color = if (control.captureStatus == CaptureStatus.ERROR ||
                control.captureStatus == CaptureStatus.INTERRUPTED
            ) {
                NovaPalette.StatusAlert
            } else {
                NovaPalette.TextSecondary
            },
            modifier = Modifier.padding(top = 6.dp)
        )
        if (control.isPermissionSettingsPromptVisible) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onOpenSettingsClick,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, NovaPalette.Cyan.copy(alpha = 0.6f))
            ) {
                Text(
                    text = "Open Android App Settings",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NovaPalette.Cyan
                )
            }
        }
    }
}

@Composable
private fun StreamBufferSection(
    controlStateFlow: StateFlow<AudioControlState>,
    statsStateFlow: StateFlow<AudioStatsState>,
    durationSecondsFlow: StateFlow<Long>,
    displayModeFlow: StateFlow<TelemetryDisplayMode>
) {
    val control by controlStateFlow.collectAsStateWithLifecycle()
    val displayMode by displayModeFlow.collectAsStateWithLifecycle()
    val config = control.config
    val metricsEnabled = displayMode == TelemetryDisplayMode.FULL ||
        displayMode == TelemetryDisplayMode.NO_WAVEFORM

    DiagnosticSectionCard(
        title = "Stream & Ring Buffer",
        accentTag = "${config.ringBufferDurationSeconds}s MAX"
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Recording Duration",
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextSecondary
            )
            DurationLeafText(
                durationSecondsFlow = durationSecondsFlow,
                displayModeFlow = displayModeFlow
            )
        }
        DiagnosticRow("Sample Rate", "${config.sampleRateHz} Hz", valueIsMonospace = true)
        DiagnosticRow(
            "Channel / Format",
            "${config.channelLabel} • ${config.encodingLabel} • ${config.frameDurationMs} ms",
            valueIsMonospace = true
        )
        DiagnosticRow(
            "Frame Size",
            "${config.samplesPerFrame} samples / ${config.bytesPerFrame} bytes",
            valueIsMonospace = true
        )
        Spacer(modifier = Modifier.height(8.dp))

        if (!metricsEnabled) {
            UsageMeter(label = "Circular buffer (frozen)", fractionUsed = null)
            Spacer(modifier = Modifier.height(8.dp))
            DiagnosticRow("Frames Processed / Rate", "Frozen", valueIsMonospace = true)
            DiagnosticRow("Read Errors / Dropped", "Frozen", valueIsMonospace = true)
            DiagnosticRow("Last Stop Latency", "Frozen", valueIsMonospace = true)
        } else {
            val stats by statsStateFlow.collectAsStateWithLifecycle()
            UsageMeter(
                label = "Circular buffer (${stats.bufferSamples}/${stats.bufferCapacitySamples} samples)",
                fractionUsed = stats.bufferUtilization
            )
            Spacer(modifier = Modifier.height(8.dp))
            DiagnosticRow(
                "Frames Processed / Rate",
                "${stats.framesProcessed} (${stats.framesPerSecondLabel})",
                valueIsMonospace = true
            )
            DiagnosticRow(
                "Read Errors / Dropped",
                "${stats.readErrors} / ${stats.droppedSamples}",
                valueIsMonospace = true
            )
            DiagnosticRow("Last Stop Latency", stats.stopLatencyLabel, valueIsMonospace = true)
        }
        DiagnosticRow("Sessions Started", "${control.sessionCount}", valueIsMonospace = true)
    }
}

@Composable
private fun DebugTelemetryModeCard(
    displayModeFlow: StateFlow<TelemetryDisplayMode>,
    onDisplayModeChange: (TelemetryDisplayMode) -> Unit
) {
    val currentMode by displayModeFlow.collectAsStateWithLifecycle()
    DiagnosticSectionCard(
        title = "Telemetry Isolation",
        accentTag = "PROFILING"
    ) {
        Text(
            text = currentMode.label,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.Cyan
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TelemetryDisplayMode.entries.forEach { mode ->
                val selected = mode == currentMode
                OutlinedButton(
                    onClick = { onDisplayModeChange(mode) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        if (selected) NovaPalette.Cyan else NovaPalette.SurfaceBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (selected) NovaPalette.CyanSoft else NovaPalette.Background,
                        contentColor = if (selected) NovaPalette.Cyan else NovaPalette.TextSecondary
                    ),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    Text(
                        text = mode.shortCode,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
        Text(
            text = "A: Full  •  B: No waveform  •  C: Metrics frozen  •  D: All frozen. Audio processing stays at 50 fps.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextMuted,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun PrivacyFooterCard() {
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
                text = "PRIVACY & SIMULATION NOTICE",
                style = MaterialTheme.typography.labelMedium,
                color = NovaPalette.Cyan
            )
            Text(
                text = "Audio capture is LIVE ONLY while this screen is active and stops automatically on Stop, back navigation, backgrounding, lock, revocation, or interruption. Samples stay in a bounded 5-second RAM buffer and are wiped on exit. Never saved, logged, or sent over network. Phone actions remain in SIMULATION mode.",
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextSecondary
            )
        }
    }
}
