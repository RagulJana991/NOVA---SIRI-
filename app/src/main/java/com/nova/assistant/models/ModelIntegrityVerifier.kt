package com.nova.assistant.models

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

sealed class IntegrityResult {
    data class Valid(val sha256Hex: String, val sizeBytes: Long) : IntegrityResult()
    data class Invalid(val reason: String, val actualSha256Hex: String? = null, val actualSizeBytes: Long = 0L) : IntegrityResult()
}

/**
 * Streaming SHA-256 and basic format/size verifier for offline model files.
 * Never loads the full model file into heap memory.
 */
object ModelIntegrityVerifier {

    const val STREAM_BUFFER_BYTES = 64 * 1024 // 64 KiB bounded buffer

    // GGML magic header: 0x67676d6c in little-endian ('l', 'm', 'g', 'g').
    private val GGML_MAGIC_LE = byteArrayOf(0x6c, 0x6d, 0x67, 0x67)

    fun hasValidGgmlMagic(headerBytes: ByteArray, length: Int): Boolean {
        if (length < GGML_MAGIC_LE.size) return false
        for (i in GGML_MAGIC_LE.indices) {
            if (headerBytes[i] != GGML_MAGIC_LE[i]) return false
        }
        return true
    }

    fun constantTimeEqualsHex(actual: String, expected: String): Boolean {
        val a = actual.lowercase(Locale.US)
        val b = expected.lowercase(Locale.US)
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    fun ByteArray.toHexLower(): String {
        val chars = CharArray(size * 2)
        val hex = "0123456789abcdef"
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }

    /**
     * Verifies an existing file on disk by streaming in bounded chunks.
     */
    fun verifyFile(
        file: File,
        descriptor: ModelDescriptor,
        isCancelled: () -> Boolean = { false }
    ): IntegrityResult {
        if (!descriptor.isSupported) {
            return IntegrityResult.Invalid("Unsupported model descriptor: ${descriptor.id}")
        }
        if (!file.exists() || !file.isFile) {
            return IntegrityResult.Invalid("Model file does not exist.")
        }
        val length = file.length()
        if (length == 0L) {
            return IntegrityResult.Invalid("Model file is empty (0 bytes).", actualSizeBytes = 0L)
        }
        if (length > descriptor.maxImportBytes) {
            return IntegrityResult.Invalid(
                "File exceeds maximum allowed size (${descriptor.maxImportBytes} bytes).",
                actualSizeBytes = length
            )
        }
        if (length != descriptor.expectedSizeBytes) {
            return IntegrityResult.Invalid(
                "Unexpected file size: $length bytes (expected ${descriptor.expectedSizeBytes} bytes).",
                actualSizeBytes = length
            )
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var totalRead = 0L
        var checkedMagic = false

        FileInputStream(file).use { input ->
            while (true) {
                if (isCancelled()) {
                    return IntegrityResult.Invalid("Verification cancelled.", actualSizeBytes = totalRead)
                }
                val read = input.read(buffer)
                if (read <= 0) break
                if (!checkedMagic && descriptor.format.equals("GGML", ignoreCase = true)) {
                    if (!hasValidGgmlMagic(buffer, read)) {
                        return IntegrityResult.Invalid(
                            "Invalid GGML file header (unsupported or corrupted file).",
                            actualSizeBytes = read.toLong()
                        )
                    }
                    checkedMagic = true
                }
                digest.update(buffer, 0, read)
                totalRead += read
            }
        }

        val actualSha = digest.digest().toHexLower()
        if (totalRead != descriptor.expectedSizeBytes) {
            return IntegrityResult.Invalid(
                "Truncated read: $totalRead bytes (expected ${descriptor.expectedSizeBytes} bytes).",
                actualSha256Hex = actualSha,
                actualSizeBytes = totalRead
            )
        }
        if (!constantTimeEqualsHex(actualSha, descriptor.expectedSha256)) {
            return IntegrityResult.Invalid(
                "SHA-256 checksum mismatch.",
                actualSha256Hex = actualSha,
                actualSizeBytes = totalRead
            )
        }
        return IntegrityResult.Valid(sha256Hex = actualSha, sizeBytes = totalRead)
    }
}
