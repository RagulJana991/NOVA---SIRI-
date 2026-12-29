package com.nova.assistant.speech.asr

import kotlin.math.PI
import kotlin.math.sin

/**
 * Experimental ARM64 GGML build variants evaluated in Phase 1D.4B.
 *
 * All non-portable variants require explicit runtime CPU hwcap verification
 * before any ggml/whisper entry point is executed, preserving [ARM0_PORTABLE]
 * as the safe fallback.
 */
enum class ArmBuildVariant(
    val id: String,
    val label: String,
    val marchFlag: String,
    val requiredFeatures: Set<String>,
    val compiledFeatures: Set<String>
) {
    ARM0_PORTABLE(
        id = "arm0",
        label = "ARM-0 (portable)",
        marchFlag = "",
        requiredFeatures = emptySet(),
        compiledFeatures = setOf("NEON", "FMA", "FP16_FORMAT_IEEE")
    ),
    ARM1_FP16(
        id = "arm1",
        label = "ARM-1 (armv8.2-a+fp16)",
        marchFlag = "armv8.2-a+fp16",
        requiredFeatures = setOf("FPHP", "ASIMDHP"),
        compiledFeatures = setOf("NEON", "FMA", "FP16_FORMAT_IEEE", "FP16_VA")
    ),
    ARM2_DOTPROD(
        id = "arm2",
        label = "ARM-2 (armv8.2-a+fp16+dotprod)",
        marchFlag = "armv8.2-a+fp16+dotprod",
        requiredFeatures = setOf("FPHP", "ASIMDHP", "ASIMDDP"),
        compiledFeatures = setOf("NEON", "FMA", "FP16_FORMAT_IEEE", "FP16_VA", "DOTPROD")
    ),
    ARM3_I8MM(
        id = "arm3",
        label = "ARM-3 (armv8.2-a+fp16+dotprod+i8mm)",
        marchFlag = "armv8.2-a+fp16+dotprod+i8mm",
        requiredFeatures = setOf("FPHP", "ASIMDHP", "ASIMDDP", "I8MM"),
        compiledFeatures = setOf("NEON", "FMA", "FP16_FORMAT_IEEE", "FP16_VA", "DOTPROD", "I8MM")
    );

    companion object {
        fun fromId(id: String?): ArmBuildVariant =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: ARM0_PORTABLE
    }
}

data class ArmSelectionResult(
    val selected: ArmBuildVariant,
    val preferred: ArmBuildVariant,
    val usedFallback: Boolean,
    val missingForPreferred: List<String>
)

/**
 * Pure-Kotlin policy helpers separating:
 * 1) Hardware-detected runtime CPU features
 * 2) Compile-time enabled ISA features
 * 3) Features actually applicable to a model's GGML tensor data type
 */
object ArmBackendPolicy {

    fun parseRuntimeFeatures(raw: String): Set<String> {
        if (raw.isBlank() || raw.equals("Unavailable", ignoreCase = true) || raw.equals("None reported", ignoreCase = true)) {
            return emptySet()
        }
        return raw.split(',', ' ')
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun missingFeaturesFor(variant: ArmBuildVariant, detectedFeatures: Set<String>): List<String> {
        val normalized = detectedFeatures.map { it.trim().uppercase() }.toSet()
        return variant.requiredFeatures.filterNot { it in normalized }.sorted()
    }

    /**
     * Picks the highest-capability variant supported by [detectedFeatures], starting from
     * [preferred] and falling back down to [ArmBuildVariant.ARM0_PORTABLE] when unsupported.
     */
    fun selectSafeVariant(preferred: ArmBuildVariant, detectedFeatures: Set<String>): ArmSelectionResult {
        val missingPref = missingFeaturesFor(preferred, detectedFeatures)
        if (missingPref.isEmpty()) {
            return ArmSelectionResult(
                selected = preferred,
                preferred = preferred,
                usedFallback = false,
                missingForPreferred = emptyList()
            )
        }
        val candidates = ArmBuildVariant.entries
            .filter { it.ordinal < preferred.ordinal }
            .sortedByDescending { it.ordinal }
        val chosen = candidates.firstOrNull { missingFeaturesFor(it, detectedFeatures).isEmpty() }
            ?: ArmBuildVariant.ARM0_PORTABLE
        return ArmSelectionResult(
            selected = chosen,
            preferred = preferred,
            usedFallback = true,
            missingForPreferred = missingPref
        )
    }

    /**
     * Factually reports which compiled optimizations are exercised by GGML v1.9.6
     * for a given model [ftype]. Never claims DOTPROD/I8MM/FP16_VA run on F16 weights.
     */
    fun describeApplicableFeatures(variant: ArmBuildVariant, modelFtype: Int?): String = when (modelFtype) {
        null, -1 -> "Model not loaded — kernel applicability depends on model ftype."
        0 -> "F32 model (ftype=0): NEON F32 FMA active; ${unusedSummary(variant, listOf("FP16_VA", "DOTPROD", "I8MM"))}."
        1 -> "F16 model (ftype=1): ggml_vec_dot_f16_f32 widens F16->F32 + NEON F32 FMA; " +
            unusedSummary(variant, listOf("FP16_VA", "DOTPROD", "I8MM")) + "."
        else -> {
            val active = mutableListOf("NEON", "FMA")
            if ("DOTPROD" in variant.compiledFeatures) active.add("DOTPROD")
            if ("I8MM" in variant.compiledFeatures) active.add("I8MM")
            "Quantized model (ftype=$modelFtype): eligible kernels = ${active.joinToString(", ")}."
        }
    }

    private fun unusedSummary(variant: ArmBuildVariant, features: List<String>): String {
        val compiledUnused = features.filter { it in variant.compiledFeatures }
        return if (compiledUnused.isEmpty()) {
            "no extra tuned extensions compiled"
        } else {
            "${compiledUnused.joinToString("/")} compiled but unused on this tensor type"
        }
    }
}

/**
 * Deterministic, non-private synthetic 16 kHz PCM16 test fixture for reproducible
 * cross-build encoder timing across ARM-0/1/2/3 APKs without storing any user audio.
 *
 * Uses a bounded multi-tone harmonic speech-band envelope so every encoder stage
 * (conv1, conv2, self-attention, MLP across all 1500 frames) executes identically.
 */
object SyntheticBenchmarkFixture {
    const val SAMPLE_RATE_HZ = 16_000
    const val DEFAULT_DURATION_MS = 4_500

    fun generateSpeechBandPcm16(durationMs: Int = DEFAULT_DURATION_MS): ShortArray {
        val safeMs = durationMs.coerceIn(500, 15_000)
        val count = (safeMs * SAMPLE_RATE_HZ) / 1000
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE_HZ.toDouble()
            val env = 0.55 + 0.45 * sin(2.0 * PI * 3.2 * t)
            val wave =
                0.50 * sin(2.0 * PI * 180.0 * t) +
                    0.30 * sin(2.0 * PI * 520.0 * t) +
                    0.20 * sin(2.0 * PI * 1240.0 * t)
            val sample = (wave * env * 12000.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = sample.toShort()
        }
        return out
    }
}
