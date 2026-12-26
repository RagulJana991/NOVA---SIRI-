package com.nova.assistant.models

/**
 * Authoritative registry of pinned, verified local model specifications.
 * No model weights are downloaded or bundled in the APK.
 */
object ModelRegistry {

    val WHISPER_BASE_MULTILINGUAL = ModelDescriptor(
        id = "whisper-base-multilingual",
        name = "Whisper Base Multilingual",
        variant = "base (multilingual)",
        type = ModelType.WHISPER,
        format = "GGML",
        repoUrl = "https://huggingface.co/ggerganov/whisper.cpp",
        revision = "fb5ed9369c26eaf08392504d8446da431e0fffb9",
        license = "MIT License (OpenAI Whisper weights / ggml format)",
        canonicalFileName = "ggml-base.bin",
        expectedSizeBytes = 147_951_465L,
        maxImportBytes = 160_000_000L,
        expectedSha256 = "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe",
        isSupported = true
    )

    val supportedModels: List<ModelDescriptor> = listOf(WHISPER_BASE_MULTILINGUAL)

    fun findById(id: String): ModelDescriptor? =
        supportedModels.firstOrNull { it.id == id }
}
