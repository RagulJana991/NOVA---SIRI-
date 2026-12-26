package com.nova.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nova.assistant.models.ModelManagementUiState
import com.nova.assistant.speech.asr.RecognitionLanguage
import com.nova.assistant.speech.asr.RecognitionSessionState
import com.nova.assistant.speech.asr.SpeechRecognitionSessionUiState
import com.nova.assistant.speech.audio.WaveformState
import com.nova.assistant.ui.theme.NovaPalette
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Offline microphone-to-text session card embedded inside Speech Recognition Diagnostics.
 * Reuses the Phase 1B.2 draw-phase [WaveformVisualizer] in its own leaf composable so
 * waveform frames never recompose the surrounding screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeechRecognitionSessionCard(
    sessionState: SpeechRecognitionSessionUiState,
    modelState: ModelManagementUiState,
    waveformStateFlow: StateFlow<WaveformState>,
    onLanguageSelected: (RecognitionLanguage) -> Unit,
    onStartListeningClick: () -> Unit,
    onStopAndTranscribeClick: () -> Unit,
    onCancelClick: () -> Unit,
    onClearTranscriptClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val metrics = sessionState.metrics

    DiagnosticSectionCard(
        title = "Offline Speech-to-Text",
        accentTag = "DISPLAY ONLY",
        modifier = modifier
    ) {
        DiagnosticBadgeRow(
            label = "Recognition State",
            badgeText = sessionState.sessionState.label,
            tone = when (sessionState.sessionState) {
                RecognitionSessionState.LISTENING,
                RecognitionSessionState.COMPLETED -> BadgeTone.CYAN
                RecognitionSessionState.READY -> BadgeTone.OK
                RecognitionSessionState.PROCESSING,
                RecognitionSessionState.TRANSCRIBING,
                RecognitionSessionState.MODEL_LOADING -> BadgeTone.BLUE
                RecognitionSessionState.NO_SPEECH,
                RecognitionSessionState.CANCELLED -> BadgeTone.WARN
                RecognitionSessionState.ERROR -> BadgeTone.ALERT
                RecognitionSessionState.IDLE -> BadgeTone.NEUTRAL
            }
        )
        DiagnosticRow("Installed Model", if (modelState.isInstalledOnDisk) modelState.descriptor.name else "Not Installed")
        DiagnosticRow(
            label = "Model Readiness",
            value = if (modelState.isLoadedInMemory) "Ready (Loaded)" else "Unloaded"
        )
        DiagnosticRow(
            label = "Thread Count",
            value = if (modelState.configuredThreads > 0) "${modelState.configuredThreads}" else "Not set",
            valueIsMonospace = true
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Recognition Language",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RecognitionLanguage.entries.forEach { lang ->
                val selected = lang == sessionState.selectedLanguage
                OutlinedButton(
                    onClick = { onLanguageSelected(lang) },
                    enabled = !sessionState.isListening && !sessionState.isTranscribing,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        if (selected) NovaPalette.Cyan else NovaPalette.SurfaceBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (selected) NovaPalette.CyanSoft else NovaPalette.Background
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = lang.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) NovaPalette.Cyan else NovaPalette.TextPrimary
                    )
                }
            }
        }

        if (sessionState.isListening) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = NovaPalette.CyanSoft,
                border = BorderStroke(1.dp, NovaPalette.Cyan.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(NovaPalette.Cyan)
                        )
                        Text(
                            text = "MIC ACTIVE",
                            style = MaterialTheme.typography.labelMedium,
                            color = NovaPalette.Cyan
                        )
                    }
                    Text(
                        text = "${formatDurationSec(sessionState.recordingDurationMs)} / rem ${formatDurationSec(sessionState.remainingDurationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaPalette.TextPrimary
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            AsrWaveformLeaf(waveformStateFlow = waveformStateFlow)
        }

        if (sessionState.isTranscribing) {
            Spacer(modifier = Modifier.height(10.dp))
            val pct = sessionState.inferenceProgressPercent
            if (pct != null && pct in 0..100) {
                LinearProgressIndicator(
                    progress = { pct / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = NovaPalette.Cyan,
                    trackColor = NovaPalette.SurfaceElevated
                )
                Text(
                    text = "Inference progress (whisper callback): $pct%",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.Cyan,
                    modifier = Modifier.padding(top = 4.dp)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = NovaPalette.Cyan,
                    trackColor = NovaPalette.SurfaceElevated
                )
                Text(
                    text = "Transcribing locally (progress unavailable)...",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onStartListeningClick,
                enabled = sessionState.canStartListening && modelState.isLoadedInMemory,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.ElectricBlue,
                    disabledContainerColor = NovaPalette.SurfaceElevated
                )
            ) {
                Text("Start Listening", style = MaterialTheme.typography.labelMedium)
            }
            Button(
                onClick = onStopAndTranscribeClick,
                enabled = sessionState.canStopAndTranscribe,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan.copy(alpha = 0.85f),
                    contentColor = NovaPalette.Background,
                    disabledContainerColor = NovaPalette.SurfaceElevated,
                    disabledContentColor = NovaPalette.TextMuted
                )
            ) {
                Text("Stop & Transcribe", style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onCancelClick,
                enabled = sessionState.canCancel,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (sessionState.canCancel) NovaPalette.StatusAlert else NovaPalette.SurfaceBorder
                )
            ) {
                Text(
                    "Cancel",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (sessionState.canCancel) NovaPalette.StatusAlert else NovaPalette.TextMuted
                )
            }
            OutlinedButton(
                onClick = onClearTranscriptClick,
                enabled = sessionState.transcriptText.isNotEmpty(),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, NovaPalette.SurfaceBorder)
            ) {
                Text(
                    "Clear Transcript",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (sessionState.transcriptText.isNotEmpty()) NovaPalette.TextPrimary else NovaPalette.TextMuted
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = if (sessionState.wasTruncatedAtLimit) {
                "Recognized Text (PARTIAL — 15s limit reached)"
            } else {
                "Recognized Text (temporary RAM only)"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (sessionState.wasTruncatedAtLimit) NovaPalette.StatusWarn else NovaPalette.TextSecondary
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            shape = RoundedCornerShape(10.dp),
            color = NovaPalette.Background,
            border = BorderStroke(
                1.dp,
                if (sessionState.transcriptText.isNotEmpty()) NovaPalette.Cyan.copy(alpha = 0.6f) else NovaPalette.SurfaceBorder
            )
        ) {
            Text(
                text = sessionState.transcriptText.ifEmpty { "No transcript yet." },
                style = MaterialTheme.typography.bodyMedium,
                color = if (sessionState.transcriptText.isNotEmpty()) NovaPalette.TextPrimary else NovaPalette.TextMuted,
                modifier = Modifier.padding(12.dp)
            )
        }

        if (sessionState.detectedLanguage.isNotEmpty()) {
            DiagnosticRow("Detected Language", sessionState.detectedLanguage, valueIsMonospace = true)
        }
        sessionState.maxNoSpeechProb?.let { prob ->
            DiagnosticRow(
                "Max No-Speech Indicator",
                String.format(Locale.US, "%.2f", prob),
                valueIsMonospace = true
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        DiagnosticRow("Audio Duration", formatMs(metrics.audioDurationMs), valueIsMonospace = true)
        DiagnosticRow("Model Load Duration", formatMs(metrics.modelLoadDurationMs), valueIsMonospace = true)
        DiagnosticRow("Preprocess (PCM→F32)", formatMs(metrics.preprocessDurationMs), valueIsMonospace = true)
        DiagnosticRow("Native Inference", formatMs(metrics.inferenceDurationMs), valueIsMonospace = true)
        DiagnosticRow("End-of-Rec → Text", formatMs(metrics.totalLatencyMs), valueIsMonospace = true)
        DiagnosticRow(
            "Real-Time Factor (RTF)",
            metrics.realTimeFactor?.let { String.format(Locale.US, "%.2fx", it) } ?: "Unavailable",
            valueIsMonospace = true
        )
        metrics.cancelLatencyMs?.let { cMs ->
            DiagnosticRow("Cancel Latency", "$cMs ms", valueIsMonospace = true)
        }

        Text(
            text = sessionState.statusMessage,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary,
            modifier = Modifier.padding(top = 6.dp)
        )
        if (!sessionState.errorMessage.isNullOrBlank()) {
            Text(
                text = sessionState.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.StatusAlert,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Text(
            text = "Transcripts stay strictly in temporary UI memory, are cleared on lock/background, are never logged, and never execute commands or speak automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextMuted,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun AsrWaveformLeaf(
    waveformStateFlow: StateFlow<WaveformState>
) {
    val waveform = waveformStateFlow.collectAsStateWithLifecycle()
    WaveformVisualizer(waveformProvider = { waveform.value })
}

private fun formatMs(ms: Long?): String = if (ms == null || ms < 0L) "Unavailable" else "$ms ms"

private fun formatDurationSec(ms: Long): String {
    val secs = (ms.coerceAtLeast(0L)) / 1000.0
    return String.format(Locale.US, "%.1fs", secs)
}
