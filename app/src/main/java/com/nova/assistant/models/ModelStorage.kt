package com.nova.assistant.models

import android.content.Context
import android.os.StatFs
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Abstraction for app-private, non-backed-up offline model storage.
 */
interface ModelStorage {
    fun modelDir(descriptor: ModelDescriptor): File
    fun modelFile(descriptor: ModelDescriptor): File
    fun createTempFile(descriptor: ModelDescriptor): File
    fun availableBytes(): Long?
    fun storageUsageBytes(descriptor: ModelDescriptor): Long
    fun readMetadata(descriptor: ModelDescriptor): ModelMetadataRecord?
    fun writeMetadata(descriptor: ModelDescriptor, record: ModelMetadataRecord)
    fun promoteAtomically(tempFile: File, targetFile: File): Boolean
    fun cleanupTempFiles(descriptor: ModelDescriptor): Int
    fun removeInstalledModel(descriptor: ModelDescriptor): Boolean
}

class FileModelStorage(
    private val rootDir: File,
    private val availableBytesProvider: () -> Long? = {
        try {
            rootDir.mkdirs()
            StatFs(rootDir.absolutePath).availableBytes
        } catch (_: Throwable) {
            null
        }
    }
) : ModelStorage {

    companion object {
        const val TEMP_SUFFIX = ".importing.tmp"
        const val META_FILE_NAME = "model.meta"
        const val STORAGE_SAFETY_MARGIN_BYTES = 32L * 1024L * 1024L // 32 MiB

        fun createAppPrivate(context: Context): FileModelStorage {
            val base = File(context.applicationContext.noBackupFilesDir, "models")
            return FileModelStorage(rootDir = base)
        }
    }

    override fun modelDir(descriptor: ModelDescriptor): File =
        File(rootDir, descriptor.id).apply { mkdirs() }

    override fun modelFile(descriptor: ModelDescriptor): File =
        File(modelDir(descriptor), descriptor.canonicalFileName)

    override fun createTempFile(descriptor: ModelDescriptor): File {
        val dir = modelDir(descriptor)
        return File(dir, "${descriptor.canonicalFileName}$TEMP_SUFFIX")
    }

    override fun availableBytes(): Long? = availableBytesProvider()

    override fun storageUsageBytes(descriptor: ModelDescriptor): Long {
        val dir = File(rootDir, descriptor.id)
        if (!dir.exists() || !dir.isDirectory) return 0L
        return dir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }

    override fun readMetadata(descriptor: ModelDescriptor): ModelMetadataRecord? {
        val metaFile = File(File(rootDir, descriptor.id), META_FILE_NAME)
        if (!metaFile.exists() || !metaFile.isFile) return null
        return try {
            val props = Properties()
            metaFile.inputStream().use { props.load(it) }
            val modelId = props.getProperty("modelId") ?: return null
            val revision = props.getProperty("revision") ?: return null
            val sizeBytes = props.getProperty("sizeBytes")?.toLongOrNull() ?: return null
            val sha256 = props.getProperty("verifiedSha256") ?: return null
            val verifiedAt = props.getProperty("verifiedAtEpochMs")?.toLongOrNull() ?: 0L
            ModelMetadataRecord(
                modelId = modelId,
                revision = revision,
                sizeBytes = sizeBytes,
                verifiedSha256 = sha256,
                verifiedAtEpochMs = verifiedAt
            )
        } catch (_: Throwable) {
            null
        }
    }

    override fun writeMetadata(descriptor: ModelDescriptor, record: ModelMetadataRecord) {
        val dir = modelDir(descriptor)
        val tempMeta = File(dir, "$META_FILE_NAME.tmp")
        val targetMeta = File(dir, META_FILE_NAME)
        val props = Properties().apply {
            setProperty("modelId", record.modelId)
            setProperty("revision", record.revision)
            setProperty("sizeBytes", record.sizeBytes.toString())
            setProperty("verifiedSha256", record.verifiedSha256)
            setProperty("verifiedAtEpochMs", record.verifiedAtEpochMs.toString())
        }
        tempMeta.outputStream().use { props.store(it, "Nova verified offline model metadata") }
        promoteAtomically(tempMeta, targetMeta)
    }

    override fun promoteAtomically(tempFile: File, targetFile: File): Boolean {
        if (!tempFile.exists()) return false
        return try {
            try {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun cleanupTempFiles(descriptor: ModelDescriptor): Int {
        val dir = File(rootDir, descriptor.id)
        if (!dir.exists() || !dir.isDirectory) return 0
        var removed = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(TEMP_SUFFIX) || file.name.endsWith(".tmp"))) {
                if (file.delete()) removed += 1
            }
        }
        return removed
    }

    override fun removeInstalledModel(descriptor: ModelDescriptor): Boolean {
        val dir = File(rootDir, descriptor.id)
        if (!dir.exists()) return true
        cleanupTempFiles(descriptor)
        val modelDeleted = File(dir, descriptor.canonicalFileName).let { !it.exists() || it.delete() }
        val metaDeleted = File(dir, META_FILE_NAME).let { !it.exists() || it.delete() }
        return modelDeleted && metaDeleted
    }
}
