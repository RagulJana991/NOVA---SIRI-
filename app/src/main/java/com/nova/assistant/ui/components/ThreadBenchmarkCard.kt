package com.nova.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nova.assistant.speech.asr.BenchmarkMode
import com.nova.assistant.speech.asr.BenchmarkStats
import com.nova.assistant.speech.asr.ThreadBenchmarkUiState
import com.nova.assistant.ui.theme.NovaPalette
import java.util.Locale

/**
 * Reproducible volatile CPU thread-count benchmark card (Phase 1D.4A).
 * Reuses a single RAM-only captured utterance across thread counts and clears it immediately
 * on completion, cancel, exit, lock, or background.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThreadBenchmarkCard(
    state: ThreadBenchmarkUiState,
    isModelLoaded: Boolean,
    onSelectMode: (BenchmarkMode) -> Unit,
    onSelectRef: (Int) -> Unit,
    onCaptureSampleClick: () -> Unit,
    onStopCaptureClick: () -> Unit,
    onStartBenchmarkClick: () -> Unit,
    onCancelBenchmarkClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    DiagnosticSectionCard(
        title = "CPU / ARM Benchmark",
        accentTag = "PHASE 1D.4B",
        modifier = modifier
    ) {
        Text(
            text = "Mode",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BenchmarkMode.entries.forEach { mode ->
                val selected = mode == state.selectedMode
                OutlinedButton(
                    onClick = { onSelectMode(mode) },
                    enabled = !state.isRunning && !state.isCapturingSample,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        if (selected) NovaPalette.Cyan else NovaPalette.SurfaceBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (selected) NovaPalette.CyanSoft else NovaPalette.Background
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) NovaPalette.Cyan else NovaPalette.TextPrimary
                    )
                }
            }
        }

        if (!state.selectedMode.isFixedFixture) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Reference Sentence (for numeric WER only)",
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BenchmarkStats.REFERENCE_SENTENCES.forEachIndexed { idx, (_, text) ->
                    val selected = idx == state.selectedRefIndex
                    OutlinedButton(
                        onClick = { onSelectRef(idx) },
                        enabled = !state.isRunning && !state.isCapturingSample,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (selected) NovaPalette.ElectricBlue else NovaPalette.SurfaceBorder
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) NovaPalette.ElectricBlueSoft else NovaPalette.Background
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Ref ${idx + 1}: ${text.take(18)}…",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) NovaPalette.TextPrimary else NovaPalette.TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.selectedMode.isFixedFixture) {
                Button(
                    onClick = if (state.isCapturingSample) onStopCaptureClick else onCaptureSampleClick,
                    enabled = !state.isRunning && (state.isCapturingSample || isModelLoaded),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isCapturingSample) NovaPalette.Cyan else NovaPalette.ElectricBlue,
                        contentColor = if (state.isCapturingSample) NovaPalette.Background else NovaPalette.TextPrimary,
                        disabledContainerColor = NovaPalette.SurfaceElevated
                    )
                ) {
                    Text(
                        if (state.isCapturingSample) "Stop Capture" else "Capture Sample",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            val canStart = !state.isRunning && !state.isCapturingSample && isModelLoaded &&
                (state.hasVolatileSample || state.selectedMode.isFixedFixture)
            Button(
                onClick = onStartBenchmarkClick,
                enabled = canStart,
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
                Text("Start Benchmark", style = MaterialTheme.typography.labelMedium)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onCancelBenchmarkClick,
            enabled = state.isRunning,
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                1.dp,
                if (state.isRunning) NovaPalette.StatusAlert else NovaPalette.SurfaceBorder
            )
        ) {
            Text(
                "Cancel Benchmark",
                style = MaterialTheme.typography.labelMedium,
                color = if (state.isRunning) NovaPalette.StatusAlert else NovaPalette.TextMuted
            )
        }

        if (state.isRunning) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { state.progressFraction },
                modifier = Modifier.fillMaxWidth(),
                color = NovaPalette.Cyan,
                trackColor = NovaPalette.SurfaceElevated
            )
            Text(
                text = "${state.currentIterationLabel} — Step ${state.currentStep}/${state.totalSteps} (${state.currentThreadConfig}T)",
                style = MaterialTheme.typography.labelSmall,
                color = NovaPalette.Cyan,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        DiagnosticRow(
            "Sample Buffer",
            if (state.hasVolatileSample) "${state.sampleDurationMs} ms (RAM)" else "Empty",
            valueIsMonospace = true
        )
        DiagnosticRow("Thermal Before / After", "${state.thermalBefore} / ${state.thermalAfter}", valueIsMonospace = true)
        state.werResult?.let { w ->
            DiagnosticRow(
                "Normalized WER (S/D/I)",
                String.format(Locale.US, "%.1f%% (%d/%d/%d of %d)", w.werPercent, w.substitutions, w.deletions, w.insertions, w.referenceWords),
                valueIsMonospace = true
            )
        }
        state.cancelLatencyMs?.let { cMs ->
            DiagnosticRow("Cancel Latency", "$cMs ms", valueIsMonospace = true)
        }

        if (state.summaries.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = NovaPalette.Background,
                border = BorderStroke(1.dp, NovaPalette.SurfaceBorder.copy(alpha = 0.7f))
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.summaries.forEach { s ->
                        val p95 = s.p95InferenceMs?.let { String.format(Locale.US, "%.0f", it) } ?: "-"
                        val sp = s.speedupVs1T?.let { String.format(Locale.US, "%.2fx", it) } ?: "-"
                        val eff = s.efficiencyPercent?.let { String.format(Locale.US, "%.0f%%", it) } ?: "-"
                        val red = s.latencyReductionVs4TPct?.let { String.format(Locale.US, "%+.1f%%", it) } ?: "-"
                        val rtf = s.avgRtf?.let { String.format(Locale.US, "%.2fx", it) } ?: "-"
                        val cpuA = s.avgCpuPercent?.let { String.format(Locale.US, "%.0f%%", it) } ?: "-"
                        val cpuP = s.peakCpuPercent?.let { String.format(Locale.US, "%.0f%%", it) } ?: "-"
                        val pss = s.peakPssKb?.let { String.format(Locale.US, "%.0f", it / 1024.0) } ?: "-"
                        val rss = s.peakRssKb?.let { String.format(Locale.US, "%.0f", it / 1024.0) } ?: "-"
                        val swap = s.maxSwapKb?.let { String.format(Locale.US, "%.0f", it / 1024.0) } ?: "-"
                        Text(
                            text = String.format(
                                Locale.US,
                                "%dT (n=%d) | med=%.0f mean=%.0f p95=%s ms | RTF=%s\nSpd=%s Eff=%s vs4T=%s | uniq=%d\nmel=%.0f enc=%.0f dec=%.0f bat=%.0f prm=%.0f smp=%.0f ext=%.1f\nCPU avg/pk=%s/%s | PSS/RSS/Sw=%s/%s/%s MiB",
                                s.threadCount, s.measuredRuns, s.medianInferenceMs, s.meanInferenceMs, p95, rtf,
                                sp, eff, red, s.uniqueOutputCount,
                                s.meanMelMs, s.meanEncodeMs, s.meanDecodeMs, s.meanBatchdMs, s.meanPromptMs, s.meanSampleMs, s.meanExtractMs,
                                cpuA, cpuP, pss, rss, swap
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaPalette.Cyan
                        )
                    }
                }
            }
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
            text = "Samples stay strictly in volatile RAM and are wiped on completion, cancel, exit, lock, or background. Zero disk storage, zero transcript logging.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextMuted,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}
