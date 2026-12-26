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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nova.assistant.core.EngineStatus
import com.nova.assistant.diagnostics.ChargingState
import com.nova.assistant.diagnostics.DiagnosticsUiState
import com.nova.assistant.diagnostics.PermissionState
import com.nova.assistant.diagnostics.ThermalState
import com.nova.assistant.ui.components.BadgeTone
import com.nova.assistant.ui.components.DiagnosticBadge
import com.nova.assistant.ui.components.DiagnosticBadgeRow
import com.nova.assistant.ui.components.DiagnosticRow
import com.nova.assistant.ui.components.DiagnosticSectionCard
import com.nova.assistant.ui.components.UsageMeter
import com.nova.assistant.ui.theme.NovaPalette

@Composable
fun DiagnosticsScreen(
    uiState: DiagnosticsUiState,
    onRefreshClick: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAudioDiagnosticsClick: () -> Unit = {},
    onOpenVoiceDiagnosticsClick: () -> Unit = {},
    onOpenAsrDiagnosticsClick: () -> Unit = {}
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        NovaPalette.ElectricBlueSoft.copy(alpha = 0.32f),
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
                DashboardHeader(uiState = uiState)
            }

            item {
                Button(
                    onClick = onRefreshClick,
                    enabled = !uiState.isRefreshing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NovaPalette.ElectricBlue,
                        contentColor = NovaPalette.TextPrimary
                    )
                ) {
                    Text(
                        text = if (uiState.isRefreshing) "Refreshing..." else "Refresh Diagnostics",
                        style = MaterialTheme.typography.titleMedium,
                        color = NovaPalette.TextPrimary
                    )
                }
            }

            item {
                Surface(
                    onClick = onOpenAudioDiagnosticsClick,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = NovaPalette.CyanSoft.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, NovaPalette.Cyan.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Audio Diagnostics",
                                style = MaterialTheme.typography.titleMedium,
                                color = NovaPalette.TextPrimary
                            )
                            Text(
                                text = "Foreground microphone & real-time PCM level test",
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaPalette.TextSecondary
                            )
                        }
                        DiagnosticBadge(
                            text = "LIVE TEST >",
                            tone = BadgeTone.CYAN
                        )
                    }
                }
            }

            item {
                Surface(
                    onClick = onOpenVoiceDiagnosticsClick,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = NovaPalette.ElectricBlueSoft.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, NovaPalette.ElectricBlue.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Voice Diagnostics",
                                style = MaterialTheme.typography.titleMedium,
                                color = NovaPalette.TextPrimary
                            )
                            Text(
                                text = "Offline Android TTS, voice policy & latency test",
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaPalette.TextSecondary
                            )
                        }
                        DiagnosticBadge(
                            text = "OFFLINE TTS >",
                            tone = BadgeTone.BLUE
                        )
                    }
                }
            }

            item {
                Surface(
                    onClick = onOpenAsrDiagnosticsClick,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = NovaPalette.Surface,
                    border = BorderStroke(1.dp, NovaPalette.Cyan.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Speech Recognition Diagnostics",
                                style = MaterialTheme.typography.titleMedium,
                                color = NovaPalette.TextPrimary
                            )
                            Text(
                                text = "whisper.cpp native CPU backend, JNI & alignment status",
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaPalette.TextSecondary
                            )
                        }
                        DiagnosticBadge(
                            text = "NATIVE ASR >",
                            tone = BadgeTone.CYAN
                        )
                    }
                }
            }

            item {
                DiagnosticSectionCard(
                    title = "Device & Compute",
                    accentTag = uiState.cpuArchitectureLabel
                ) {
                    DiagnosticRow("Manufacturer", uiState.manufacturerLabel)
                    DiagnosticRow("Model", uiState.modelLabel)
                    DiagnosticRow("OS Version", uiState.androidVersionLabel)
                    DiagnosticRow("CPU Architecture", uiState.cpuArchitectureLabel, valueIsMonospace = true)
                    DiagnosticRow("Processor Count", uiState.processorCountLabel)
                    DiagnosticRow("SoC Manufacturer", uiState.socManufacturerLabel)
                    DiagnosticRow("SoC Model", uiState.socModelLabel, valueIsMonospace = true)
                }
            }

            item {
                DiagnosticSectionCard(
                    title = "Memory & Storage",
                    accentTag = "NO SWAP"
                ) {
                    UsageMeter(
                        label = "Kernel RAM utilization",
                        fractionUsed = uiState.memoryUsedFraction,
                        isWarning = uiState.lowMemory == true
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    DiagnosticRow("Advertised Memory", uiState.advertisedMemoryLabel, valueIsMonospace = true)
                    DiagnosticRow("Kernel Total Memory", uiState.kernelTotalMemoryLabel, valueIsMonospace = true)
                    DiagnosticRow("Available Memory", uiState.availableMemoryLabel, valueIsMonospace = true)
                    DiagnosticBadgeRow(
                        label = "Low-Memory Status",
                        badgeText = uiState.lowMemoryLabel,
                        tone = when (uiState.lowMemory) {
                            true -> BadgeTone.ALERT
                            false -> BadgeTone.OK
                            null -> BadgeTone.NEUTRAL
                        }
                    )
                    DiagnosticRow(
                        label = "Low-Memory Threshold",
                        value = uiState.lowMemoryThresholdLabel,
                        valueIsMonospace = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    UsageMeter(
                        label = "Internal storage utilization",
                        fractionUsed = uiState.storageUsedFraction
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    DiagnosticRow(
                        label = "Available Internal Storage",
                        value = uiState.availableStorageLabel,
                        valueIsMonospace = true
                    )
                }
            }

            item {
                DiagnosticSectionCard(
                    title = "Power & Thermal",
                    accentTag = uiState.batteryPercentLabel
                ) {
                    DiagnosticRow("Battery Level", uiState.batteryPercentLabel, valueIsMonospace = true)
                    DiagnosticBadgeRow(
                        label = "Charging State",
                        badgeText = uiState.chargingState.label,
                        tone = when (uiState.chargingState) {
                            ChargingState.CHARGING, ChargingState.FULL -> BadgeTone.CYAN
                            ChargingState.DISCHARGING, ChargingState.NOT_CHARGING -> BadgeTone.BLUE
                            ChargingState.UNAVAILABLE -> BadgeTone.NEUTRAL
                        }
                    )
                    DiagnosticBadgeRow(
                        label = "Thermal Status",
                        badgeText = uiState.thermalState.label,
                        tone = when (uiState.thermalState) {
                            ThermalState.NONE -> BadgeTone.OK
                            ThermalState.LIGHT, ThermalState.MODERATE -> BadgeTone.WARN
                            ThermalState.SEVERE,
                            ThermalState.CRITICAL,
                            ThermalState.EMERGENCY,
                            ThermalState.SHUTDOWN -> BadgeTone.ALERT
                            ThermalState.UNAVAILABLE -> BadgeTone.NEUTRAL
                        }
                    )
                }
            }

            item {
                DiagnosticSectionCard(
                    title = "Permissions & Assistant Engines",
                    accentTag = "OFFLINE ONLY"
                ) {
                    DiagnosticBadgeRow(
                        label = "Microphone Permission",
                        badgeText = uiState.microphonePermission.label,
                        tone = when (uiState.microphonePermission) {
                            PermissionState.GRANTED -> BadgeTone.OK
                            PermissionState.NOT_GRANTED -> BadgeTone.WARN
                            PermissionState.UNAVAILABLE -> BadgeTone.NEUTRAL
                        }
                    )
                    DiagnosticBadgeRow(
                        label = "Wake-Word Engine",
                        badgeText = uiState.wakeWordStatus.label,
                        tone = engineTone(uiState.wakeWordStatus)
                    )
                    DiagnosticBadgeRow(
                        label = "Speech Recognition Engine",
                        badgeText = uiState.speechRecognitionStatus.label,
                        tone = engineTone(uiState.speechRecognitionStatus)
                    )
                    DiagnosticBadgeRow(
                        label = "Local LLM Engine",
                        badgeText = uiState.localLlmStatus.label,
                        tone = engineTone(uiState.localLlmStatus)
                    )
                    DiagnosticBadgeRow(
                        label = "Offline TTS",
                        badgeText = uiState.offlineTtsStatus.label,
                        tone = engineTone(uiState.offlineTtsStatus)
                    )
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
                            text = "PRIVACY & SAFETY BOUNDARY",
                            style = MaterialTheme.typography.labelMedium,
                            color = NovaPalette.Cyan
                        )
                        Text(
                            text = "Live on-device diagnostics only. No serial numbers, IMEI, Android ID, network permissions, contacts, calls, or SMS are active in Phase 1D.1. Native whisper.cpp loads on demand with no model import or transcription yet.",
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
private fun DashboardHeader(uiState: DiagnosticsUiState) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = NovaPalette.Surface,
        border = BorderStroke(1.dp, NovaPalette.ElectricBlue.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(NovaPalette.Cyan, NovaPalette.ElectricBlue)
                                )
                            )
                    )
                    Text(
                        text = "NOVA",
                        style = MaterialTheme.typography.displaySmall,
                        color = NovaPalette.TextPrimary
                    )
                }
                DiagnosticBadge(
                    text = uiState.runtimeMode.badgeLabel,
                    tone = BadgeTone.CYAN
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Hardware-Aware Diagnostics Foundation",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = NovaPalette.TextSecondary
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "v${uiState.appVersionName} (${uiState.appVersionCode})",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.Cyan
                )
                Text(
                    text = "Updated ${uiState.lastUpdatedLabel} • #${uiState.refreshCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaPalette.TextMuted
                )
            }
        }
    }
}

private fun engineTone(status: EngineStatus): BadgeTone = when (status) {
    EngineStatus.READY -> BadgeTone.OK
    EngineStatus.NOT_CONFIGURED -> BadgeTone.NEUTRAL
    EngineStatus.UNAVAILABLE -> BadgeTone.WARN
    EngineStatus.ERROR -> BadgeTone.ALERT
}
