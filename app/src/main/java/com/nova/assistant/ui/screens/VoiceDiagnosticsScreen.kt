package com.nova.assistant.ui.screens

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nova.assistant.speech.coordination.AudioOwnershipState
import com.nova.assistant.speech.tts.AirplaneModeVerification
import com.nova.assistant.speech.tts.OfflineVoiceResolver
import com.nova.assistant.speech.tts.SpeechOutputConfig
import com.nova.assistant.speech.tts.SpeechOutputUiState
import com.nova.assistant.speech.tts.SpeechPlaybackState
import com.nova.assistant.speech.tts.TtsInitState
import com.nova.assistant.speech.tts.VoiceDescriptor
import com.nova.assistant.ui.components.BadgeTone
import com.nova.assistant.ui.components.DiagnosticBadge
import com.nova.assistant.ui.components.DiagnosticBadgeRow
import com.nova.assistant.ui.components.DiagnosticRow
import com.nova.assistant.ui.components.DiagnosticSectionCard
import com.nova.assistant.ui.theme.NovaPalette
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceDiagnosticsScreen(
    uiState: SpeechOutputUiState,
    onBackClick: () -> Unit,
    onInitializeClick: () -> Unit,
    onVoiceSelected: (VoiceDescriptor) -> Unit,
    onRateChange: (Float) -> Unit,
    onPitchChange: (Float) -> Unit,
    onResetSettingsClick: () -> Unit,
    onSelectUtterance: (String) -> Unit,
    onCustomTextChange: (String) -> Unit,
    onClearCustomTextClick: () -> Unit,
    onSpeakClick: () -> Unit,
    onStopClick: () -> Unit,
    onStartBenchmarkClick: () -> Unit,
    onStopBenchmarkClick: () -> Unit,
    onSetAirplaneVerification: (AirplaneModeVerification) -> Unit,
    modifier: Modifier = Modifier
) {
    val latency = uiState.latency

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
                VoiceHeaderCard(uiState = uiState, onBackClick = onBackClick)
            }

            item(key = "playback_controls") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = if (uiState.initState == TtsInitState.READY) onSpeakClick else onInitializeClick,
                        enabled = uiState.initState != TtsInitState.INITIALIZING && !uiState.isSpeaking && !latency.benchmarkRunning,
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
                            text = when (uiState.initState) {
                                TtsInitState.READY -> "Speak"
                                TtsInitState.INITIALIZING -> "Initializing..."
                                else -> "Initialize TTS"
                            },
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    OutlinedButton(
                        onClick = onStopClick,
                        enabled = uiState.isSpeaking || latency.benchmarkRunning,
                        modifier = Modifier
                            .weight(0.85f)
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (uiState.isSpeaking || latency.benchmarkRunning) {
                                NovaPalette.StatusAlert
                            } else {
                                NovaPalette.SurfaceBorder
                            }
                        )
                    ) {
                        Text(
                            text = "Stop Speaking",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (uiState.isSpeaking || latency.benchmarkRunning) {
                                NovaPalette.StatusAlert
                            } else {
                                NovaPalette.TextMuted
                            }
                        )
                    }
                }
            }

            item(key = "engine_status") {
                DiagnosticSectionCard(
                    title = "Engine & Offline Policy",
                    accentTag = "NO INTERNET"
                ) {
                    DiagnosticRow("TTS Engine", uiState.engineName, valueIsMonospace = true)
                    DiagnosticBadgeRow(
                        label = "Initialization Status",
                        badgeText = uiState.initState.label,
                        tone = when (uiState.initState) {
                            TtsInitState.READY -> BadgeTone.OK
                            TtsInitState.INITIALIZING -> BadgeTone.BLUE
                            TtsInitState.TIMEOUT, TtsInitState.ERROR -> BadgeTone.ALERT
                            else -> BadgeTone.NEUTRAL
                        }
                    )
                    DiagnosticBadgeRow(
                        label = "Speech State",
                        badgeText = uiState.playbackState.label,
                        tone = when (uiState.playbackState) {
                            SpeechPlaybackState.SPEAKING -> BadgeTone.CYAN
                            SpeechPlaybackState.PREPARING, SpeechPlaybackState.STOPPING -> BadgeTone.BLUE
                            SpeechPlaybackState.INTERRUPTED, SpeechPlaybackState.ERROR -> BadgeTone.ALERT
                            SpeechPlaybackState.IDLE -> BadgeTone.NEUTRAL
                        }
                    )
                    DiagnosticBadgeRow(
                        label = "Audio Coordination",
                        badgeText = uiState.audioOwnershipState.label,
                        tone = when (uiState.audioOwnershipState) {
                            AudioOwnershipState.SPEAKING -> BadgeTone.CYAN
                            AudioOwnershipState.LISTENING -> BadgeTone.WARN
                            AudioOwnershipState.INTERRUPTED, AudioOwnershipState.ERROR -> BadgeTone.ALERT
                            else -> BadgeTone.OK
                        }
                    )
                    DiagnosticRow("Coordination Event", uiState.coordinationDetail)
                    DiagnosticRow("Selected Voice", uiState.selectedVoice?.name ?: "Unavailable", valueIsMonospace = true)
                    DiagnosticRow("Selected Language", uiState.selectedLanguageLabel, valueIsMonospace = true)
                    DiagnosticBadgeRow(
                        label = "Offline Eligibility",
                        badgeText = uiState.offlineEligibilityLabel,
                        tone = if (uiState.selectedVoice?.isOfflineEligible == true) BadgeTone.OK else BadgeTone.WARN
                    )
                    DiagnosticRow(
                        label = "en-IN / en / ta-IN",
                        value = "${boolTag(uiState.hasOfflineIndianEnglish)} / ${boolTag(uiState.hasOfflineEnglish)} / ${boolTag(uiState.hasOfflineTamil)}",
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        label = "Offline / Network Rejected / Missing",
                        value = "${uiState.offlineVoices.size} / ${uiState.rejectedNetworkVoiceCount} / ${uiState.missingDataVoiceCount}",
                        valueIsMonospace = true
                    )
                    DiagnosticBadgeRow(
                        label = "Airplane-Mode Check",
                        badgeText = uiState.airplaneModeVerification.label,
                        tone = when (uiState.airplaneModeVerification) {
                            AirplaneModeVerification.VERIFIED_OFFLINE -> BadgeTone.OK
                            AirplaneModeVerification.FAILED -> BadgeTone.ALERT
                            AirplaneModeVerification.NOT_VERIFIED -> BadgeTone.WARN
                        }
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSetAirplaneVerification(AirplaneModeVerification.VERIFIED_OFFLINE) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, NovaPalette.StatusOk.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(vertical = 6.dp)
                        ) {
                            Text("Mark Offline OK", style = MaterialTheme.typography.labelMedium, color = NovaPalette.StatusOk)
                        }
                        OutlinedButton(
                            onClick = { onSetAirplaneVerification(AirplaneModeVerification.NOT_VERIFIED) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, NovaPalette.SurfaceBorder),
                            contentPadding = PaddingValues(vertical = 6.dp)
                        ) {
                            Text("Reset Check", style = MaterialTheme.typography.labelMedium, color = NovaPalette.TextSecondary)
                        }
                    }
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
                    if (!uiState.setupInstructions.isNullOrBlank()) {
                        Text(
                            text = uiState.setupInstructions,
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaPalette.StatusWarn,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }

            item(key = "voices") {
                DiagnosticSectionCard(
                    title = "Installed Offline Voices",
                    accentTag = "${uiState.offlineVoices.size} ELIGIBLE"
                ) {
                    if (uiState.offlineVoices.isEmpty()) {
                        Text(
                            text = if (uiState.initState == TtsInitState.READY) {
                                "No offline voices installed. Nova will stay in text-only mode and never downloads voices automatically."
                            } else {
                                "Tap Initialize TTS to enumerate local offline voices."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaPalette.TextMuted
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            uiState.offlineVoices.take(16).forEach { voice ->
                                val selected = voice.name == uiState.selectedVoice?.name
                                val pilotTag = if (OfflineVoiceResolver.isTamil(voice)) " [PILOT]" else ""
                                OutlinedButton(
                                    onClick = { onVoiceSelected(voice) },
                                    shape = RoundedCornerShape(10.dp),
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
                                        text = "${voice.languageTag}$pilotTag • ${voice.quality}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) NovaPalette.Cyan else NovaPalette.TextPrimary
                                    )
                                }
                            }
                        }
                        uiState.selectedVoice?.let { v ->
                            Text(
                                text = "Selected metadata: ${v.name} | ${v.languageTag} | Quality: ${v.qualityLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaPalette.TextMuted,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                    }
                }
            }

            item(key = "parameters") {
                DiagnosticSectionCard(
                    title = "Speech Rate & Pitch",
                    accentTag = "BOUNDED"
                ) {
                    Text(
                        text = String.format(Locale.US, "Speech Rate: %.2fx (default 0.95)", uiState.speechRate),
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextPrimary
                    )
                    Slider(
                        value = uiState.speechRate,
                        onValueChange = onRateChange,
                        valueRange = SpeechOutputConfig.MIN_SPEECH_RATE..SpeechOutputConfig.MAX_SPEECH_RATE,
                        colors = SliderDefaults.colors(
                            thumbColor = NovaPalette.Cyan,
                            activeTrackColor = NovaPalette.ElectricBlue
                        )
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = String.format(Locale.US, "Pitch: %.2fx (default 1.00)", uiState.pitch),
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextPrimary
                    )
                    Slider(
                        value = uiState.pitch,
                        onValueChange = onPitchChange,
                        valueRange = SpeechOutputConfig.MIN_PITCH..SpeechOutputConfig.MAX_PITCH,
                        colors = SliderDefaults.colors(
                            thumbColor = NovaPalette.Cyan,
                            activeTrackColor = NovaPalette.ElectricBlue
                        )
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onResetSettingsClick,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, NovaPalette.SurfaceBorder)
                    ) {
                        Text("Reset Voice Settings", style = MaterialTheme.typography.bodyMedium, color = NovaPalette.TextPrimary)
                    }
                }
            }

            item(key = "utterances") {
                DiagnosticSectionCard(
                    title = "Test Sentences & Temporary Input",
                    accentTag = "PLAYBACK ONLY"
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SpeechOutputConfig.predefinedUtterances.forEach { u ->
                            val selected = u.id == uiState.selectedUtteranceId && uiState.customText.isBlank()
                            OutlinedButton(
                                onClick = {
                                    onClearCustomTextClick()
                                    onSelectUtterance(u.id)
                                },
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
                                    text = u.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) NovaPalette.Cyan else NovaPalette.TextPrimary
                                )
                            }
                        }
                    }
                    val activeText = if (uiState.customText.isNotBlank()) {
                        uiState.customText
                    } else {
                        SpeechOutputConfig.predefinedUtterances
                            .firstOrNull { it.id == uiState.selectedUtteranceId }?.text.orEmpty()
                    }
                    Text(
                        text = "Preview: \"$activeText\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextSecondary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
                    )
                    OutlinedTextField(
                        value = uiState.customText,
                        onValueChange = onCustomTextChange,
                        label = { Text("Custom temporary text (never saved)") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = NovaPalette.Cyan,
                            unfocusedBorderColor = NovaPalette.SurfaceBorder,
                            focusedTextColor = NovaPalette.TextPrimary,
                            unfocusedTextColor = NovaPalette.TextPrimary
                        )
                    )
                    if (uiState.customText.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onClearCustomTextClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, NovaPalette.SurfaceBorder)
                        ) {
                            Text("Clear Temporary Text", style = MaterialTheme.typography.labelMedium, color = NovaPalette.TextSecondary)
                        }
                    }
                }
            }

            item(key = "latency_benchmark") {
                DiagnosticSectionCard(
                    title = "Latency & 30-Run Benchmark",
                    accentTag = "CALLBACKS"
                ) {
                    DiagnosticRow("Cold Init Time", formatMs(latency.coldInitMs), valueIsMonospace = true)
                    DiagnosticRow("Request → onStart", formatMs(latency.lastStartLatencyMs), valueIsMonospace = true)
                    DiagnosticRow("Completion Duration", formatMs(latency.lastCompletionDurationMs), valueIsMonospace = true)
                    DiagnosticRow("Stop → Callback", formatMs(latency.lastStopToCallbackMs), valueIsMonospace = true)
                    DiagnosticRow(
                        "Warm Benchmark Runs",
                        "${latency.benchmarkCompletedRuns} / ${latency.benchmarkTotalRuns}",
                        valueIsMonospace = true
                    )
                    DiagnosticRow(
                        "Median / P95 Start",
                        "${formatMs(latency.benchmarkMedianStartMs)} / ${formatMs(latency.benchmarkP95StartMs)}",
                        valueIsMonospace = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onStartBenchmarkClick,
                            enabled = uiState.initState == TtsInitState.READY && !latency.benchmarkRunning && !uiState.isSpeaking,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = NovaPalette.ElectricBlue)
                        ) {
                            Text("Run 30x Benchmark", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onStopBenchmarkClick,
                            enabled = latency.benchmarkRunning,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (latency.benchmarkRunning) NovaPalette.StatusAlert else NovaPalette.SurfaceBorder
                            )
                        ) {
                            Text(
                                "Stop Benchmark",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (latency.benchmarkRunning) NovaPalette.StatusAlert else NovaPalette.TextMuted
                            )
                        }
                    }
                    Text(
                        text = "Timings reflect Android UtteranceProgressListener callbacks, distinct from independently measured audible speaker onset.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaPalette.TextMuted,
                        modifier = Modifier.padding(top = 6.dp)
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
                            text = "OFFLINE PRIVACY GUARANTEE",
                            style = MaterialTheme.typography.labelMedium,
                            color = NovaPalette.Cyan
                        )
                        Text(
                            text = "Strict offline voices only (isNetworkConnectionRequired == false). No INTERNET permission, no cloud TTS, no auto-downloads, no speech logging, and custom text is cleared on exit. Test sentences are playback-only and never trigger commands or phone actions.",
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
private fun VoiceHeaderCard(
    uiState: SpeechOutputUiState,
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
                        text = if (uiState.isSpeaking) "SPEAKING" else "OFFLINE TTS",
                        tone = if (uiState.isSpeaking) BadgeTone.CYAN else BadgeTone.NEUTRAL
                    )
                    DiagnosticBadge(text = "SIMULATION", tone = BadgeTone.BLUE)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Voice Diagnostics",
                style = MaterialTheme.typography.displaySmall,
                color = NovaPalette.TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Strict Offline Android TextToSpeech & Audio Coordination",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Normal),
                color = NovaPalette.TextSecondary
            )
        }
    }
}

private fun formatMs(value: Long?): String = if (value == null || value < 0L) "Unavailable" else "$value ms"
private fun boolTag(value: Boolean): String = if (value) "Yes" else "No"

