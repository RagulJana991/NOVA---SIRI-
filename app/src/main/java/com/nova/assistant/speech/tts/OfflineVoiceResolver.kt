package com.nova.assistant.speech.tts

/**
 * Strict offline voice selection policy.
 *
 * Rules:
 * - Never selects a voice with [VoiceDescriptor.isNetworkConnectionRequired] == true.
 * - Never selects a voice whose local data is not installed.
 * - Never silently translates or silently falls back from Tamil to English.
 *
 * Preferred default English selection order:
 * 1. Installed offline Indian English (en-IN)
 * 2. Other installed offline English (en-*)
 * 3. None (text-only mode with setup instructions)
 */
object OfflineVoiceResolver {

    data class ResolutionResult(
        val selectedVoice: VoiceDescriptor?,
        val offlineVoices: List<VoiceDescriptor>,
        val rejectedNetworkVoiceCount: Int,
        val missingDataVoiceCount: Int,
        val hasOfflineIndianEnglish: Boolean,
        val hasOfflineEnglish: Boolean,
        val hasOfflineTamil: Boolean,
        val fallbackNote: String?
    )

    fun resolve(allVoices: List<VoiceDescriptor>): ResolutionResult {
        val offlineVoices = allVoices.filter { it.isOfflineEligible }
            .sortedWith(compareBy<VoiceDescriptor>({ it.languageTag }, { -it.quality }, { it.name }))
        val rejectedNetwork = allVoices.count { it.isNetworkConnectionRequired }
        val missingData = allVoices.count { !it.isNetworkConnectionRequired && !it.isInstalled }

        val offlineEnIn = offlineVoices.filter { isIndianEnglish(it) }
        val offlineOtherEn = offlineVoices.filter { isEnglish(it) && !isIndianEnglish(it) }
        val offlineTamil = offlineVoices.filter { isTamil(it) }

        val selected = offlineEnIn.firstOrNull() ?: offlineOtherEn.firstOrNull()
        val fallbackNote = when {
            offlineEnIn.isNotEmpty() -> null
            offlineOtherEn.isNotEmpty() ->
                "Offline Indian English (en-IN) not found. Using installed offline ${selected?.languageTag} voice."
            else ->
                "No offline English voice data installed. Operating in text-only mode. Download an offline voice manually in Android Settings → Text-to-speech output."
        }

        return ResolutionResult(
            selectedVoice = selected,
            offlineVoices = offlineVoices,
            rejectedNetworkVoiceCount = rejectedNetwork,
            missingDataVoiceCount = missingData,
            hasOfflineIndianEnglish = offlineEnIn.isNotEmpty(),
            hasOfflineEnglish = offlineEnIn.isNotEmpty() || offlineOtherEn.isNotEmpty(),
            hasOfflineTamil = offlineTamil.isNotEmpty(),
            fallbackNote = fallbackNote
        )
    }

    fun findBestOfflineTamilVoice(allVoices: List<VoiceDescriptor>): VoiceDescriptor? =
        allVoices
            .filter { it.isOfflineEligible && isTamil(it) }
            .sortedWith(compareBy<VoiceDescriptor>({ -it.quality }, { it.name }))
            .firstOrNull()

    fun isIndianEnglish(voice: VoiceDescriptor): Boolean =
        voice.languageCode.equals("en", ignoreCase = true) &&
            voice.countryCode.equals("IN", ignoreCase = true)

    fun isEnglish(voice: VoiceDescriptor): Boolean =
        voice.languageCode.equals("en", ignoreCase = true)

    fun isTamil(voice: VoiceDescriptor): Boolean =
        voice.languageCode.equals("ta", ignoreCase = true)
}

