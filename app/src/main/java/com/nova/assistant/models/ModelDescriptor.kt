package com.nova.assistant.models

import androidx.compose.runtime.Immutable

/**
 * Immutable metadata describing a pinned offline model artifact.
 * All integrity checks validate against these application-owned constants —
 * never against user-supplied filenames or extensions alone.
 */
@Immutable
data class ModelDescriptor(
    val id: String,
    val name: String,
    val variant: String,
    val type: ModelType,
    val format: String,
    val repoUrl: String,
    val revision: String,
    val license: String,
    val canonicalFileName: String,
    val expectedSizeBytes: Long,
    val maxImportBytes: Long,
    val expectedSha256: String,
    val isSupported: Boolean
) {
    val shortRevision: String
        get() = revision.take(7)
}
