package com.nova.assistant.speech.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArmBackendPolicyTest {

    @Test
    fun parseRuntimeFeatures_normalizesAndHandlesUnavailable() {
        assertEquals(emptySet<String>(), ArmBackendPolicy.parseRuntimeFeatures(""))
        assertEquals(emptySet<String>(), ArmBackendPolicy.parseRuntimeFeatures("Unavailable"))
        assertEquals(emptySet<String>(), ArmBackendPolicy.parseRuntimeFeatures("None reported"))
        assertEquals(
            setOf("ASIMD", "FPHP", "ASIMDHP", "ASIMDDP", "I8MM", "BF16"),
            ArmBackendPolicy.parseRuntimeFeatures("ASIMD, FPHP, ASIMDHP, ASIMDDP, I8MM, BF16")
        )
    }

    @Test
    fun selectSafeVariant_keepsPreferredWhenAllFeaturesPresent() {
        val full = setOf("ASIMD", "FPHP", "ASIMDHP", "ASIMDDP", "I8MM", "BF16")
        val res = ArmBackendPolicy.selectSafeVariant(ArmBuildVariant.ARM3_I8MM, full)
        assertEquals(ArmBuildVariant.ARM3_I8MM, res.selected)
        assertFalse(res.usedFallback)
        assertTrue(res.missingForPreferred.isEmpty())
    }

    @Test
    fun selectSafeVariant_fallsBackWhenI8mmMissing() {
        val noI8mm = setOf("ASIMD", "FPHP", "ASIMDHP", "ASIMDDP")
        val res = ArmBackendPolicy.selectSafeVariant(ArmBuildVariant.ARM3_I8MM, noI8mm)
        assertEquals(ArmBuildVariant.ARM2_DOTPROD, res.selected)
        assertTrue(res.usedFallback)
        assertEquals(listOf("I8MM"), res.missingForPreferred)
    }

    @Test
    fun selectSafeVariant_fallsBackToArm1WhenDotprodMissing() {
        val fp16Only = setOf("ASIMD", "FPHP", "ASIMDHP")
        val res = ArmBackendPolicy.selectSafeVariant(ArmBuildVariant.ARM3_I8MM, fp16Only)
        assertEquals(ArmBuildVariant.ARM1_FP16, res.selected)
        assertTrue(res.usedFallback)
        assertEquals(listOf("ASIMDDP", "I8MM"), res.missingForPreferred)
    }

    @Test
    fun selectSafeVariant_fallsBackToPortableWhenNoOptionalFeaturesPresent() {
        val base = setOf("ASIMD")
        val res = ArmBackendPolicy.selectSafeVariant(ArmBuildVariant.ARM2_DOTPROD, base)
        assertEquals(ArmBuildVariant.ARM0_PORTABLE, res.selected)
        assertTrue(res.usedFallback)
        assertEquals(listOf("ASIMDDP", "ASIMDHP", "FPHP"), res.missingForPreferred)
    }

    @Test
    fun describeApplicableFeatures_truthfullyReportsUnusedFeaturesOnF16Model() {
        val desc = ArmBackendPolicy.describeApplicableFeatures(ArmBuildVariant.ARM3_I8MM, modelFtype = 1)
        assertTrue(desc.contains("ggml_vec_dot_f16_f32"))
        assertTrue(desc.contains("unused on this tensor type"))
        assertTrue(desc.contains("FP16_VA"))
        assertTrue(desc.contains("DOTPROD"))
        assertTrue(desc.contains("I8MM"))
    }

    @Test
    fun describeApplicableFeatures_reportsEligibleKernelsOnQuantizedModel() {
        val desc = ArmBackendPolicy.describeApplicableFeatures(ArmBuildVariant.ARM3_I8MM, modelFtype = 2)
        assertTrue(desc.contains("DOTPROD"))
        assertTrue(desc.contains("I8MM"))
    }

    @Test
    fun defaultThreadCount_remainsFour() {
        assertEquals(4, WhisperConfig.DEFAULT_THREAD_COUNT)
    }

    @Test
    fun syntheticBenchmarkFixture_isDeterministicAndBounded() {
        val a = SyntheticBenchmarkFixture.generateSpeechBandPcm16(4_500)
        val b = SyntheticBenchmarkFixture.generateSpeechBandPcm16(4_500)
        assertEquals(72_000, a.size)
        assertTrue(a.contentEquals(b))
        // Non-silent speech-band energy
        assertTrue(a.any { it > 1_000 })
        assertTrue(a.any { it < -1_000 })
    }

    @Test
    fun fromId_unknownFallsBackToPortable() {
        assertEquals(ArmBuildVariant.ARM0_PORTABLE, ArmBuildVariant.fromId("unknown"))
        assertEquals(ArmBuildVariant.ARM0_PORTABLE, ArmBuildVariant.fromId(null))
        assertEquals(ArmBuildVariant.ARM1_FP16, ArmBuildVariant.fromId("arm1"))
        assertEquals(ArmBuildVariant.ARM2_DOTPROD, ArmBuildVariant.fromId("ARM2"))
        assertEquals(ArmBuildVariant.ARM3_I8MM, ArmBuildVariant.fromId("arm3"))
    }
}
