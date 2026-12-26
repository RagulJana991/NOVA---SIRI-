package com.nova.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nova.assistant.core.DiagnosticsFormatting
import com.nova.assistant.models.ModelInstallState
import com.nova.assistant.models.ModelLifecycleState
import com.nova.assistant.models.ModelManagementUiState
import com.nova.assistant.ui.theme.NovaPalette
import java.util.Locale

/**
 * Reusable Model Management section embedded in Speech Recognition Diagnostics.
 * Uses stacked rows for long identifiers/checksums so labels never wrap vertically.
 */
@Composable
fun ModelManagementSectionCard(
    state: ModelManagementUiState,
    onImportClick: () -> Unit,
    onCancelImportClick: () -> Unit,
    onVerifyClick: () -> Unit,
    onLoadClick: () -> Unit,
    onUnloadClick: () -> Unit,
    onRunCyclesClick: () -> Unit,
    onRequestRemoveClick: () -> Unit,
    onConfirmRemoveClick: () -> Unit,
    onDismissRemoveClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val desc = state.descriptor

    DiagnosticSectionCard(
        title = "Offline Model Management",
        accentTag = desc.format,
        modifier = modifier
    ) {
        DiagnosticBadgeRow(
            label = "Lifecycle State",
            badgeText = state.lifecycleState.label,
            tone = when (state.lifecycleState) {
                ModelLifecycleState.READY -> BadgeTone.CYAN
                ModelLifecycleState.INSTALLED -> BadgeTone.OK
                ModelLifecycleState.IMPORTING,
                ModelLifecycleState.VERIFYING,
                ModelLifecycleState.LOADING,
                ModelLifecycleState.UNLOADING -> BadgeTone.BLUE
                ModelLifecycleState.NOT_INSTALLED -> BadgeTone.WARN
                ModelLifecycleState.ERROR -> BadgeTone.ALERT
            }
        )
        DiagnosticRow("Model Name", desc.name)
        DiagnosticRow("Model Variant", desc.variant)
        DiagnosticRow("Model Format", desc.format, valueIsMonospace = true)
        DiagnosticRow("Expected Size", formatMiBDecimal(desc.expectedSizeBytes), valueIsMonospace = true)
        DiagnosticRow("Import Status", state.importStatusLabel)
        DiagnosticRow("Verification Status", state.verificationStatusLabel)
        StackedValueBox(label = "Model Revision (Pinned)", value = desc.revision)
        StackedValueBox(label = "SHA-256 Status", value = state.sha256StatusLabel)
        StackedValueBox(label = "Licence", value = desc.license, monospace = false)
        DiagnosticRow(
            label = "Storage Usage (Private)",
            value = formatMiBDecimal(state.storageUsageBytes),
            valueIsMonospace = true
        )
        DiagnosticRow(
            label = "Available Storage",
            value = DiagnosticsFormatting.formatStorageGB(state.availableStorageBytes),
            valueIsMonospace = true
        )
        DiagnosticRow("Native Engine Status", state.nativeEngineStatusLabel)
        DiagnosticRow(
            label = "Model Loading Status",
            value = if (state.isLoadedInMemory) "Loaded (${state.loadedModelInfo.modelType})" else "Unloaded"
        )
        DiagnosticRow(
            label = "Multilingual Capability",
            value = if (state.isLoadedInMemory) {
                if (state.loadedModelInfo.isMultilingual) "Yes (vocab ${state.loadedModelInfo.vocabSize})" else "English-only"
            } else {
                "Load model to inspect"
            },
            valueIsMonospace = true
        )
        DiagnosticRow(
            label = "Configured Threads",
            value = if (state.configuredThreads > 0) "${state.configuredThreads}" else "Not set",
            valueIsMonospace = true
        )
        DiagnosticRow(
            label = "Load / Unload Duration",
            value = "${formatMs(state.modelLoadDurationMs)} / ${formatMs(state.modelUnloadDurationMs)}",
            valueIsMonospace = true
        )
        DiagnosticRow(
            label = "System Available RAM",
            value = DiagnosticsFormatting.formatGiB(state.memorySnapshot.availableSystemBytes),
            valueIsMonospace = true
        )
        DiagnosticRow(
            label = "Nova PSS / RSS",
            value = "${formatKb(state.memorySnapshot.novaPssKb)} / ${formatKb(state.memorySnapshot.novaRssKb)}",
            valueIsMonospace = true
        )
        DiagnosticRow(
            label = "Native / Java Heap",
            value = "${DiagnosticsFormatting.formatMemoryBytesAdaptive(state.memorySnapshot.nativeHeapAllocatedBytes)} / ${DiagnosticsFormatting.formatMemoryBytesAdaptive(state.memorySnapshot.javaHeapUsedBytes)}",
            valueIsMonospace = true
        )

        if (state.lifecycleState == ModelLifecycleState.IMPORTING ||
            state.lifecycleState == ModelLifecycleState.VERIFYING
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            val fraction = state.importProgressFraction
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = NovaPalette.Cyan,
                    trackColor = NovaPalette.SurfaceElevated
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = NovaPalette.Cyan,
                    trackColor = NovaPalette.SurfaceElevated
                )
            }
            Text(
                text = "Copied ${formatMiBDecimal(state.bytesCopied)} / ${formatMiBDecimal(state.totalImportBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = NovaPalette.Cyan,
                modifier = Modifier.padding(top = 4.dp)
            )
            OutlinedButton(
                onClick = onCancelImportClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, NovaPalette.StatusAlert)
            ) {
                Text("Cancel Import", style = MaterialTheme.typography.labelMedium, color = NovaPalette.StatusAlert)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onImportClick,
                enabled = state.canImport,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.ElectricBlue,
                    disabledContainerColor = NovaPalette.SurfaceElevated
                )
            ) {
                Text("Import Model", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedButton(
                onClick = onVerifyClick,
                enabled = state.canVerify,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (state.canVerify) NovaPalette.Cyan else NovaPalette.SurfaceBorder
                )
            ) {
                Text(
                    "Verify Model",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.canVerify) NovaPalette.Cyan else NovaPalette.TextMuted
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onLoadClick,
                enabled = state.canLoad,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan.copy(alpha = 0.85f),
                    contentColor = NovaPalette.Background,
                    disabledContainerColor = NovaPalette.SurfaceElevated,
                    disabledContentColor = NovaPalette.TextMuted
                )
            ) {
                Text("Load Model", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedButton(
                onClick = onUnloadClick,
                enabled = state.canUnload,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (state.canUnload) NovaPalette.StatusWarn else NovaPalette.SurfaceBorder
                )
            ) {
                Text(
                    "Unload Model",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.canUnload) NovaPalette.StatusWarn else NovaPalette.TextMuted
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onRunCyclesClick,
                enabled = !state.isBusy && state.installState == ModelInstallState.INSTALLED,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (!state.isBusy && state.installState == ModelInstallState.INSTALLED) {
                        NovaPalette.ElectricBlue
                    } else {
                        NovaPalette.SurfaceBorder
                    }
                )
            ) {
                Text(
                    "5x Load/Unload",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (!state.isBusy && state.installState == ModelInstallState.INSTALLED) {
                        NovaPalette.TextPrimary
                    } else {
                        NovaPalette.TextMuted
                    }
                )
            }
            OutlinedButton(
                onClick = onRequestRemoveClick,
                enabled = state.canRemove,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (state.canRemove) NovaPalette.StatusAlert else NovaPalette.SurfaceBorder
                )
            ) {
                Text(
                    "Remove Installed Model",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.canRemove) NovaPalette.StatusAlert else NovaPalette.TextMuted
                )
            }
        }

        if (state.cycleMetrics.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            StackedValueBox(
                label = "5-Cycle Load / Unload Summary",
                value = state.cycleMetrics.joinToString(separator = "\n") { m ->
                    "#${m.cycleIndex}: load=${m.loadDurationMs}ms unload=${m.unloadDurationMs}ms PSS=${formatKb(m.pssAfterLoadKb)}→${formatKb(m.pssAfterUnloadKb)}"
                }
            )
        }

        Text(
            text = state.statusMessage,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary,
            modifier = Modifier.padding(top = 8.dp)
        )
        if (!state.errorMessage.isNullOrBlank()) {
            Text(
                text = state.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.StatusAlert,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Text(
            text = "Stored in non-backed-up app-private storage (noBackupFilesDir). Nova never modifies or deletes your original file and never auto-downloads weights.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextMuted,
            modifier = Modifier.padding(top = 6.dp)
        )
    }

    if (state.isConfirmRemoveVisible) {
        AlertDialog(
            onDismissRequest = onDismissRemoveClick,
            title = { Text("Remove installed model?") },
            text = {
                Text(
                    "This deletes only Nova's private verified copy of ${desc.canonicalFileName}. Your original file in device storage will not be touched."
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmRemoveClick) {
                    Text("Remove", color = NovaPalette.StatusAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRemoveClick) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun StackedValueBox(
    label: String,
    value: String,
    monospace: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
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
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}

private fun formatMiBDecimal(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val mib = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mib < 1.0) {
        "$bytes B"
    } else {
        String.format(Locale.US, "%.1f MiB (%d B)", mib, bytes)
    }
}

private fun formatKb(kb: Long?): String {
    if (kb == null || kb < 0L) return "Unavailable"
    return String.format(Locale.US, "%.1f MiB", kb / 1024.0)
}

private fun formatMs(ms: Long?): String = if (ms == null || ms < 0L) "Unavailable" else "$ms ms"
