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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nova.assistant.speech.audio.AudioDiagnosticsUiState
import com.nova.assistant.speech.audio.AudioFrameMetrics
import com.nova.assistant.speech.audio.CaptureStatus
import com.nova.assistant.speech.audio.MicrophonePermissionStatus
import com.nova.assistant.ui.components.BadgeTone
import com.nova.assistant.ui.components.DiagnosticBadge
import com.nova.assistant.ui.components.DiagnosticBadgeRow
import com.nova.assistant.ui.components.DiagnosticRow
import com.nova.assistant.ui.components.DiagnosticSectionCard
import com.nova.assistant.ui.components.UsageMeter
import com.nova.assistant.ui.components.WaveformVisualizer
import com.nova.assistant.ui.theme.NovaPalette
import java.util.Locale

@Composable
fun AudioDiagnosticsScreen(
    uiState: AudioDiagnosticsUiState,
    onBackClick: () -> Unit,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onGlobalMicDisabledChange: (Boolean) -> Unit,
    onOpenSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val telemetry = uiState.telemetry
    val config = uiState.config

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        NovaPalette.ElectricBlueSoft.copy(alpha = 0.34f),
                        NovaPalette.Background,
                        NovaPalette.Background
                    )
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                AudioHeaderCard(
                    uiState = uiState,
                    onBackClick = onBackClick
                )
            }

            if (uiState.isListening) {
                item {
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
                            Text(
                                text = formatDuration(telemetry.recordingDurationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = NovaPalette.TextPrimary
                            )
                        }
                    }
                }
            }

            item {
                DiagnosticSectionCard(
                    title = "Live Waveform & Level",
                    accentTag = "dBFS DIGITAL"
                ) {
                    WaveformVisualizer(
                        samples = telemetry.waveform,
                        isActive = uiState.isListening,
                        isClipping = telemetry.isClipping
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    UsageMeter(
                        label = "Live audio level (${formatDbFs(telemetry.dbfs)})",
                        fractionUsed = if (uiState.isListening) telemetry.normalizedAmplitude else 0f,
                        isWarning = telemetry.isClipping
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    DiagnosticRow(
                        label = "RMS / Peak Amplitude",
                        value = String.format(
                            Locale.US,
                            "%.4f / %.4f",
                            telemetry.rms,
                            telemetry.peak
                        ),
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        label = "Peak Hold (dBFS)",
                        value = formatDbFs(telemetry.peakHoldDbfs),
                        valueIsMonospace = true
                    )
                    DiagnosticBadgeRow(
                        label = "Clipping Status",
                        badgeText = if (telemetry.isClipping) {
                            "CLIPPING (${telemetry.clippingCount})"
                        } else {
                            "Clear (${telemetry.clippingCount})"
                        },
                        tone = if (telemetry.isClipping) BadgeTone.ALERT else BadgeTone.OK
                    )
                    DiagnosticBadgeRow(
                        label = "Activity (Energy-based)",
                        badgeText = when {
                            !uiState.isListening -> "Inactive"
                            telemetry.isCalibrating -> "Calibrating..."
                            telemetry.isAudioActive -> "Audio Activity"
                            else -> "Silence"
                        },
                        tone = when {
                            !uiState.isListening -> BadgeTone.NEUTRAL
                            telemetry.isCalibrating -> BadgeTone.BLUE
                            telemetry.isAudioActive -> BadgeTone.CYAN
                            else -> BadgeTone.OK
                        }
                    )
                    DiagnosticRow(
                        label = "Silence Duration",
                        value = formatDuration(telemetry.silenceDurationMs),
                        valueIsMonospace = true
                    )
                    Text(
                        text = "dBFS is relative to digital full scale, not calibrated SPL. Energy-based detection measures level only and does not reliably identify human speech.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextMuted,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onStartClick,
                        enabled = uiState.canStart,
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
                        enabled = uiState.isBusy,
                        modifier = Modifier
                            .weight(0.75f)
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (uiState.isBusy) NovaPalette.StatusAlert else NovaPalette.SurfaceBorder
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (uiState.isBusy) {
                                NovaPalette.StatusAlert
                            } else {
                                NovaPalette.TextMuted
                            }
                        )
                    ) {
                        Text(
                            text = "Stop",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
            }

            item {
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
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Medium
                                ),
                                color = NovaPalette.TextPrimary
                            )
                            Text(
                                text = if (uiState.globalMicDisabled) {
                                    "Disabled — capture blocked and buffer cleared."
                                } else {
                                    "Toggle on to block microphone access immediately."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaPalette.TextSecondary
                            )
                        }
                        Switch(
                            checked = uiState.globalMicDisabled,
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
                        badgeText = uiState.permissionStatus.label,
                        tone = when (uiState.permissionStatus) {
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
                        badgeText = uiState.captureStatus.label,
                        tone = when (uiState.captureStatus) {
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
                        text = uiState.statusDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.captureStatus == CaptureStatus.ERROR ||
                            uiState.captureStatus == CaptureStatus.INTERRUPTED
                        ) {
                            NovaPalette.StatusAlert
                        } else {
                            NovaPalette.TextSecondary
                        },
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    if (uiState.isPermissionSettingsPromptVisible) {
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

            item {
                DiagnosticSectionCard(
                    title = "Stream & Ring Buffer",
                    accentTag = "${config.ringBufferDurationSeconds}s MAX"
                ) {
                    DiagnosticRow("Recording Duration", formatDuration(telemetry.recordingDurationMs), valueIsMonospace = true)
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
                    UsageMeter(
                        label = "Circular buffer (${telemetry.bufferSamples}/${telemetry.bufferCapacitySamples} samples)",
                        fractionUsed = telemetry.bufferUtilization
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    DiagnosticRow("Frames Processed", "${telemetry.framesProcessed}", valueIsMonospace = true)
                    DiagnosticRow("Read Errors", "${telemetry.readErrors}", valueIsMonospace = true)
                    DiagnosticRow("Sessions Started", "${uiState.sessionCount}", valueIsMonospace = true)
                }
            }

            item {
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
        }
    }
}

@Composable
private fun AudioHeaderCard(
    uiState: AudioDiagnosticsUiState,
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
                    Text(
                        text = "< Back",
                        style = MaterialTheme.typography.labelMedium,
                        color = NovaPalette.TextPrimary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiagnosticBadge(
                        text = if (uiState.isListening) "LIVE MIC" else "MIC IDLE",
                        tone = if (uiState.isListening) BadgeTone.CYAN else BadgeTone.NEUTRAL
                    )
                    DiagnosticBadge(
                        text = uiState.runtimeMode.badgeLabel,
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

private fun formatDbFs(dbfs: Double): String {
    if (dbfs <= AudioFrameMetrics.SILENCE_FLOOR_DBFS + 0.1) return "-∞ dBFS"
    return String.format(Locale.US, "%.1f dBFS", dbfs)
}

private fun formatDuration(durationMs: Long): String {
    val safeMs = durationMs.coerceAtLeast(0L)
    val totalSeconds = safeMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val tenths = (safeMs % 1000L) / 100L
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}
