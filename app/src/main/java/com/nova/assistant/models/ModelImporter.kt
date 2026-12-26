package com.nova.assistant.models

import com.nova.assistant.models.ModelIntegrityVerifier.toHexLower
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

data class ImportProgress(
    val bytesCopied: Long,
    val totalBytes: Long,
    val stage: ModelLifecycleState
)

sealed class ImportResult {
    data class Success(
        val record: ModelMetadataRecord,
        val destinationPath: String
    ) : ImportResult()

    data class Cancelled(val bytesCopied: Long) : ImportResult()

    data class Failure(val reason: String, val preservedExistingModel: Boolean) : ImportResult()
}

/**
 * Streams a user-selected offline model file into app-private non-backed-up storage,
 * verifying format header, bounded size, exact size, and SHA-256 checksum on the fly.
 *
 * Guarantees:
 * - Never loads the entire file into Kotlin heap memory.
 * - Never deletes or modifies the user's original source file.
 * - Promotes atomically from a same-directory temp file only after verification succeeds.
 * - Preserves any existing valid installed model if replacement fails or is cancelled.
 */
class ModelImporter(
    private val storage: ModelStorage,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() }
) {

    fun importFromStream(
        descriptor: ModelDescriptor,
        openStream: () -> InputStream?,
        reportedSizeBytes: Long? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (ImportProgress) -> Unit = {}
    ): ImportResult {
        val existingModel = storage.modelFile(descriptor)
        val hasExistingValid = existingModel.exists() && storage.readMetadata(descriptor) != null

        if (!descriptor.isSupported) {
            return ImportResult.Failure(
                reason = "Unsupported model: ${descriptor.name} (${descriptor.type.label}).",
                preservedExistingModel = hasExistingValid
            )
        }

        if (reportedSizeBytes != null && reportedSizeBytes > descriptor.maxImportBytes) {
            return ImportResult.Failure(
                reason = "Selected file ($reportedSizeBytes bytes) exceeds maximum allowed size (${descriptor.maxImportBytes} bytes).",
                preservedExistingModel = hasExistingValid
            )
        }

        val available = storage.availableBytes()
        val required = descriptor.expectedSizeBytes + FileModelStorage.STORAGE_SAFETY_MARGIN_BYTES
        if (available != null && available < required) {
            return ImportResult.Failure(
                reason = "Insufficient storage (${available / (1024 * 1024)} MiB free; need at least ${required / (1024 * 1024)} MiB).",
                preservedExistingModel = hasExistingValid
            )
        }

        // Remove stale temp files before starting a fresh import.
        storage.cleanupTempFiles(descriptor)
        val tempFile = storage.createTempFile(descriptor)

        val stream = try {
            openStream()
        } catch (_: SecurityException) {
            return ImportResult.Failure(
                reason = "File access permission was revoked or denied.",
                preservedExistingModel = hasExistingValid
            )
        } catch (e: IOException) {
            return ImportResult.Failure(
                reason = "Failed to open selected file: ${e.message ?: "I/O error"}",
                preservedExistingModel = hasExistingValid
            )
        }

        if (stream == null) {
            return ImportResult.Failure(
                reason = "Unable to open selected file (provider returned null stream).",
                preservedExistingModel = hasExistingValid
            )
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(ModelIntegrityVerifier.STREAM_BUFFER_BYTES)
        var bytesCopied = 0L
        var lastReportedBytes = -1L
        var checkedMagic = false
        val totalForProgress = reportedSizeBytes?.takeIf { it > 0L } ?: descriptor.expectedSizeBytes

        try {
            stream.use { input ->
                FileOutputStream(tempFile, false).use { output ->
                    while (true) {
                        if (isCancelled()) {
                            tempFile.delete()
                            return ImportResult.Cancelled(bytesCopied)
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break

                        if (!checkedMagic && descriptor.format.equals("GGML", ignoreCase = true)) {
                            if (!ModelIntegrityVerifier.hasValidGgmlMagic(buffer, read)) {
                                tempFile.delete()
                                return ImportResult.Failure(
                                    reason = "Invalid file format (missing GGML header). Existing model preserved.",
                                    preservedExistingModel = hasExistingValid
                                )
                            }
                            checkedMagic = true
                        }

                        val nextTotal = bytesCopied + read
                        if (nextTotal > descriptor.maxImportBytes) {
                            tempFile.delete()
                            return ImportResult.Failure(
                                reason = "File exceeds maximum allowed import size (${descriptor.maxImportBytes} bytes).",
                                preservedExistingModel = hasExistingValid
                            )
                        }

                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        bytesCopied = nextTotal

                        // Throttle progress callbacks (~every 1 MiB) to keep UI smooth.
                        if (lastReportedBytes < 0L || bytesCopied - lastReportedBytes >= 1_048_576L) {
                            lastReportedBytes = bytesCopied
                            onProgress(
                                ImportProgress(
                                    bytesCopied = bytesCopied,
                                    totalBytes = totalForProgress,
                                    stage = ModelLifecycleState.IMPORTING
                                )
                            )
                        }
                    }
                    output.flush()
                    try {
                        output.fd.sync()
                    } catch (_: Throwable) {
                        // Safe best-effort fsync.
                    }
                }
            }
        } catch (_: SecurityException) {
            tempFile.delete()
            return ImportResult.Failure(
                reason = "File access revoked during import.",
                preservedExistingModel = hasExistingValid
            )
        } catch (e: IOException) {
            tempFile.delete()
            return ImportResult.Failure(
                reason = "Import interrupted by I/O error: ${e.message ?: "unknown"}",
                preservedExistingModel = hasExistingValid
            )
        }

        if (isCancelled()) {
            tempFile.delete()
            return ImportResult.Cancelled(bytesCopied)
        }

        onProgress(
            ImportProgress(
                bytesCopied = bytesCopied,
                totalBytes = descriptor.expectedSizeBytes,
                stage = ModelLifecycleState.VERIFYING
            )
        )

        if (bytesCopied == 0L) {
            tempFile.delete()
            return ImportResult.Failure(
                reason = "Selected file is empty (0 bytes).",
                preservedExistingModel = hasExistingValid
            )
        }

        if (bytesCopied != descriptor.expectedSizeBytes) {
            tempFile.delete()
            return ImportResult.Failure(
                reason = "File size mismatch: got $bytesCopied bytes, expected ${descriptor.expectedSizeBytes} bytes (truncated or wrong model variant).",
                preservedExistingModel = hasExistingValid
            )
        }

        val actualSha256 = digest.digest().toHexLower()
        if (!ModelIntegrityVerifier.constantTimeEqualsHex(actualSha256, descriptor.expectedSha256)) {
            tempFile.delete()
            return ImportResult.Failure(
                reason = "SHA-256 checksum mismatch. File rejected before native loading.",
                preservedExistingModel = hasExistingValid
            )
        }

        val promoted = storage.promoteAtomically(tempFile, existingModel)
        if (!promoted) {
            tempFile.delete()
            return ImportResult.Failure(
                reason = "Failed to promote verified model into private storage.",
                preservedExistingModel = hasExistingValid
            )
        }

        val record = ModelMetadataRecord(
            modelId = descriptor.id,
            revision = descriptor.revision,
            sizeBytes = bytesCopied,
            verifiedSha256 = actualSha256,
            verifiedAtEpochMs = clockEpochMs()
        )
        storage.writeMetadata(descriptor, record)
        return ImportResult.Success(record = record, destinationPath = existingModel.absolutePath)
    }
}
