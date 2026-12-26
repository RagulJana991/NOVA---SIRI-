package com.nova.assistant.speech.tts

import androidx.compose.runtime.Immutable

/**
 * Immutable metadata describing an Android TTS voice.
 * Does NOT infer voice gender from unreliable voice naming conventions.
 */
@Immutable
data class VoiceDescriptor(
    val name: String,
    val languageTag: String,
    val languageCode: String,
    val countryCode: String,
    val quality: Int,
    val latency: Int,
    val isNetworkConnectionRequired: Boolean,
    val isInstalled: Boolean
) {
    /**
     * Strict Release 1 offline eligibility rule:
     * must NOT require a network connection AND must have local voice data installed.
     */
    val isOfflineEligible: Boolean
        get() = !isNetworkConnectionRequired && isInstalled

    val eligibilityLabel: String
        get() = when {
            isNetworkConnectionRequired -> "Network required (rejected)"
            !isInstalled -> "Missing local voice data"
            else -> "Offline eligible"
        }

    val qualityLabel: String
        get() = when {
            quality >= 500 -> "Very High ($quality)"
            quality >= 400 -> "High ($quality)"
            quality >= 300 -> "Normal ($quality)"
            quality >= 200 -> "Low ($quality)"
            else -> "Very Low ($quality)"
        }
}
