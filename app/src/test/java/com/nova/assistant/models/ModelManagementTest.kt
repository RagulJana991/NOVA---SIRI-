package com.nova.assistant.models

import com.nova.assistant.core.Clock
import com.nova.assistant.models.ModelIntegrityVerifier.toHexLower
import com.nova.assistant.speech.asr.WhisperDiagnosticsProvider
import com.nova.assistant.speech.asr.WhisperMemorySnapshot
import com.nova.assistant.speech.asr.WhisperNativeBridge
import com.nova.assistant.speech.asr.WhisperNativeGateway
import com.nova.assistant.speech.asr.WhisperSpeechRecognizer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class ModelManagementTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeClock(var nowMs: Long = 1_000L) : Clock {
        override fun currentTimeMillis(): Long = nowMs
    }

    private class FakeDiagProvider : WhisperDiagnosticsProvider {
        override fun deviceAbi(): String = "arm64-v8a"
        override fun availableProcessors(): Int = 8
        override fun readMemorySnapshot(): WhisperMemorySnapshot = WhisperMemorySnapshot()
    }

    private class FakeMemoryProvider(var pssKb: Long = 50_000L) : ModelMemoryProvider {
        override fun readSnapshot(): ModelMemorySnapshot = ModelMemorySnapshot(
            availableSystemBytes = 2_000_000_000L,
            totalSystemBytes = 7_660_000_000L,
            novaPssKb = pssKb,
            novaRssKb = pssKb + 100_000L,
            nativeHeapAllocatedBytes = 12L * 1024L * 1024L,
            javaHeapUsedBytes = 6L * 1024L * 1024L
        )
    }

    private class FakeWhisperNative(
        var initOk: Boolean = true,
        var loadOk: Boolean = true
    ) : WhisperNativeGateway {
        var loaded = false
        var initialized = false
        var modelLoaded = false
        var loadCalls = 0
        var unloadCalls = 0
        var threads = 4
        var lastErr = ""

        override fun loadLibrary(): Boolean {
            loaded = true
            return true
        }

        override fun isLibraryLoaded(): Boolean = loaded

        override fun initialize(defaultThreads: Int): Boolean {
            if (!initOk) {
                lastErr = "Native init failed"
                return false
            }
            initialized = true
            threads = defaultThreads
            return true
        }

        override fun getStatusCode(): Int = when {
            modelLoaded -> WhisperNativeBridge.STATUS_MODEL_READY
            initialized -> WhisperNativeBridge.STATUS_NATIVE_READY
            else -> WhisperNativeBridge.STATUS_NOT_INITIALIZED
        }

        override fun getWhisperVersion(): String = "1.9.6"
        override fun getPinnedRevision(): String = "v1.9.6 (96ec4d9)"
        override fun getBuildVariant(): String = "ARM-0 (portable)"
        override fun getCompiledOptimizations(): String = "NEON, FMA, FP16_FORMAT_IEEE"
        override fun getBackendInfo(): String = "CPU (ggml portable arm64)"
        override fun getCpuFeatures(): String = "ASIMD, I8MM"
        override fun getFallbackStatus(): String = "Portable baseline (no extra ISA required)"
        override fun isFallbackRequired(): Boolean = false
        override fun getActiveKernelInfo(): String = if (modelLoaded) "ggml_vec_dot_f16_f32" else "Not loaded"
        override fun getModelDataType(): String = if (modelLoaded) "MOSTLY_F16 (ftype=1)" else "Not loaded"
        override fun getSystemInfo(): String = "CPU test"
        override fun setThreadCount(threadCount: Int): Boolean {
            threads = threadCount
            return true
        }

        override fun getConfiguredThreads(): Int = threads

        override fun loadModel(modelPath: String): Boolean {
            loadCalls += 1
            if (!loadOk) {
                lastErr = "Simulated native load failure"
                return false
            }
            modelLoaded = true
            return true
        }

        override fun unloadModel() {
            unloadCalls += 1
            modelLoaded = false
        }

        override fun isModelLoaded(): Boolean = modelLoaded
        override fun isMultilingual(): Boolean = modelLoaded
        override fun getModelType(): String = if (modelLoaded) "base" else "Not loaded"
        override fun getModelVocabSize(): Int = if (modelLoaded) 51865 else 0
        override fun getModelAudioCtx(): Int = if (modelLoaded) 1500 else 0
        override fun transcribe(pcmSamples: FloatArray, sampleCount: Int, languageCode: String): Int =
            WhisperNativeBridge.TRANSCRIBE_NOT_READY
        override fun getLastTranscriptText(): String = ""
        override fun getLastDetectedLanguage(): String = ""
        override fun getLastSegmentCount(): Int = 0
        override fun getLastMaxNoSpeechProb(): Float = 0f
        override fun getInferenceProgress(): Int = -1
        override fun getLastInferenceDurationMs(): Long = 0L
        override fun getLastMelMs(): Double = 0.0
        override fun getLastEncodeMs(): Double = 0.0
        override fun getLastDecodeMs(): Double = 0.0
        override fun getLastBatchdMs(): Double = 0.0
        override fun getLastPromptMs(): Double = 0.0
        override fun getLastSampleMs(): Double = 0.0
        override fun getLastExtractMs(): Double = 0.0
        override fun clearLastTranscript() = Unit
        override fun requestCancel() = Unit
        override fun getLastError(): String = lastErr
        override fun release() {
            modelLoaded = false
            initialized = false
        }
    }

    private fun syntheticGgmlBytes(size: Int = 1024, seedByte: Byte = 0x42): ByteArray {
        val bytes = ByteArray(size) { seedByte }
        // Little-endian GGML magic 0x67676d6c -> 'l', 'm', 'g', 'g'
        bytes[0] = 0x6c
        bytes[1] = 0x6d
        bytes[2] = 0x67
        bytes[3] = 0x67
        return bytes
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHexLower()

    private fun syntheticDescriptor(
        validBytes: ByteArray,
        supported: Boolean = true,
        maxBytes: Long = validBytes.size.toLong() + 1024L
    ): ModelDescriptor = ModelDescriptor(
        id = "synthetic-whisper-test",
        name = "Synthetic Whisper Test",
        variant = "test",
        type = ModelType.WHISPER,
        format = "GGML",
        repoUrl = "https://example.invalid/repo",
        revision = "0000000000000000000000000000000000000000",
        license = "MIT",
        canonicalFileName = "ggml-test.bin",
        expectedSizeBytes = validBytes.size.toLong(),
        maxImportBytes = maxBytes,
        expectedSha256 = sha256(validBytes),
        isSupported = supported
    )

    @Test
    fun validModelImportVerifyAndAtomicPromotionSucceed() {
        val valid = syntheticGgmlBytes(2048)
        val desc = syntheticDescriptor(valid)
        val storage = FileModelStorage(tempFolder.newFolder("models"), availableBytesProvider = { 500_000_000L })
        val importer = ModelImporter(storage) { 12345L }

        val result = importer.importFromStream(
            descriptor = desc,
            openStream = { ByteArrayInputStream(valid) },
            reportedSizeBytes = valid.size.toLong()
        )
        assertTrue(result is ImportResult.Success)
        val file = storage.modelFile(desc)
        assertTrue(file.exists())
        assertEquals(valid.size.toLong(), file.length())
        assertNotNull(storage.readMetadata(desc))
        assertTrue(ModelIntegrityVerifier.verifyFile(file, desc) is IntegrityResult.Valid)
    }

    @Test
    fun invalidChecksumTruncatedEmptyAndUnsupportedFilesAreRejected() {
        val valid = syntheticGgmlBytes(2048, seedByte = 0x11)
        val desc = syntheticDescriptor(valid)
        val storage = FileModelStorage(tempFolder.newFolder("models2"), availableBytesProvider = { 500_000_000L })
        val importer = ModelImporter(storage)

        // Wrong checksum (same size & valid GGML magic)
        val wrongChecksum = syntheticGgmlBytes(2048, seedByte = 0x22)
        val r1 = importer.importFromStream(desc, { ByteArrayInputStream(wrongChecksum) })
        assertTrue(r1 is ImportResult.Failure)
        assertFalse(storage.modelFile(desc).exists())

        // Truncated file
        val truncated = valid.copyOf(1000)
        val r2 = importer.importFromStream(desc, { ByteArrayInputStream(truncated) })
        assertTrue(r2 is ImportResult.Failure)

        // Empty file
        val r3 = importer.importFromStream(desc, { ByteArrayInputStream(ByteArray(0)) })
        assertTrue(r3 is ImportResult.Failure)

        // Invalid magic header
        val badMagic = ByteArray(2048) { 0x55 }
        val r4 = importer.importFromStream(desc, { ByteArrayInputStream(badMagic) })
        assertTrue(r4 is ImportResult.Failure)

        // Unsupported model descriptor
        val unsupported = syntheticDescriptor(valid, supported = false)
        val r5 = importer.importFromStream(unsupported, { ByteArrayInputStream(valid) })
        assertTrue(r5 is ImportResult.Failure)
    }

    @Test
    fun insufficientStorageAndCancellationCleanTempFilesAndPreserveExistingModel() {
        val valid = syntheticGgmlBytes(2048)
        val desc = syntheticDescriptor(valid)
        val root = tempFolder.newFolder("models3")

        // First install valid model.
        val okStorage = FileModelStorage(root, availableBytesProvider = { 500_000_000L })
        assertTrue(ModelImporter(okStorage).importFromStream(desc, { ByteArrayInputStream(valid) }) is ImportResult.Success)
        val installedFile = okStorage.modelFile(desc)

        // Replacement fails due to insufficient storage -> existing preserved.
        val lowStorage = FileModelStorage(root, availableBytesProvider = { 1024L })
        val failLow = ModelImporter(lowStorage).importFromStream(desc, { ByteArrayInputStream(valid) })
        assertTrue(failLow is ImportResult.Failure && failLow.preservedExistingModel)
        assertTrue(installedFile.exists())

        // Replacement fails due to bad checksum -> existing preserved & no temp file left.
        val bad = syntheticGgmlBytes(2048, seedByte = 0x77)
        val failBad = ModelImporter(okStorage).importFromStream(desc, { ByteArrayInputStream(bad) })
        assertTrue(failBad is ImportResult.Failure && failBad.preservedExistingModel)
        assertEquals(sha256(valid), sha256(installedFile.readBytes()))

        // Cancelled import -> temp file removed.
        val cancelled = ModelImporter(okStorage).importFromStream(
            descriptor = desc,
            openStream = { ByteArrayInputStream(valid) },
            isCancelled = { true }
        )
        assertTrue(cancelled is ImportResult.Cancelled)
        assertFalse(okStorage.createTempFile(desc).exists())

        // Abandoned temp file cleaned on startup.
        val staleTemp = okStorage.createTempFile(desc)
        staleTemp.writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(1, okStorage.cleanupTempFiles(desc))
        assertFalse(staleTemp.exists())

        // Interrupted I/O stream -> existing preserved.
        val brokenStream: () -> InputStream = {
            object : InputStream() {
                override fun read(): Int = throw IOException("Disk removed")
            }
        }
        val failIo = ModelImporter(okStorage).importFromStream(desc, brokenStream)
        assertTrue(failIo is ImportResult.Failure && failIo.preservedExistingModel)
        assertTrue(installedFile.exists())
    }

    @Test
    fun lifecycleTransitionsCyclesDuplicateLoadAndRestartRestore() = runTest {
        val valid = syntheticGgmlBytes(2048)
        val desc = syntheticDescriptor(valid)
        val root = tempFolder.newFolder("models4")
        val storage = FileModelStorage(root, availableBytesProvider = { 500_000_000L })
        val native = FakeWhisperNative()
        val recognizer = WhisperSpeechRecognizer(native, FakeDiagProvider())
        val dispatcher = StandardTestDispatcher(testScheduler)
        val clock = FakeClock(1_000L)

        val vm = ModelManagementViewModel(
            storage = storage,
            importer = ModelImporter(storage),
            nativeBridge = native,
            recognizer = recognizer,
            memoryProvider = FakeMemoryProvider(),
            descriptor = desc,
            ioDispatcher = dispatcher,
            clock = clock,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        assertEquals(ModelLifecycleState.NOT_INSTALLED, vm.uiState.value.lifecycleState)
        assertFalse(vm.loadModel()) // Cannot load when not installed.

        // Import valid synthetic model.
        assertTrue(vm.startImport({ ByteArrayInputStream(valid) }, valid.size.toLong()))
        // Concurrent import rejected while busy.
        assertFalse(vm.startImport({ ByteArrayInputStream(valid) }, valid.size.toLong()))
        advanceUntilIdle()
        assertEquals(ModelLifecycleState.INSTALLED, vm.uiState.value.lifecycleState)
        assertFalse(vm.uiState.value.isLoadedInMemory)

        // Load model & verify multilingual metadata.
        assertTrue(vm.loadModel())
        assertFalse(vm.loadModel()) // Duplicate load blocked.
        advanceUntilIdle()
        assertEquals(ModelLifecycleState.READY, vm.uiState.value.lifecycleState)
        assertTrue(vm.uiState.value.isLoadedInMemory)
        assertFalse(vm.uiState.value.isBusy)
        assertTrue(vm.uiState.value.canUnload)
        assertTrue(vm.uiState.value.canRemove)
        assertTrue(vm.uiState.value.loadedModelInfo.isMultilingual)

        // Unload model -> file remains installed on disk.
        assertTrue(vm.unloadModel())
        advanceUntilIdle()
        assertEquals(ModelLifecycleState.INSTALLED, vm.uiState.value.lifecycleState)
        assertFalse(vm.uiState.value.isLoadedInMemory)
        assertTrue(storage.modelFile(desc).exists())

        // 5 load/unload cycles complete cleanly and leave unloaded.
        assertTrue(vm.runLoadUnloadCycles(5))
        advanceUntilIdle()
        assertEquals(5, vm.uiState.value.cycleMetrics.size)
        assertEquals(ModelLifecycleState.INSTALLED, vm.uiState.value.lifecycleState)
        assertFalse(vm.uiState.value.isLoadedInMemory)

        // Recreate VM (simulating app restart / process death) -> restores INSTALLED, never auto-loads.
        val restartedVm = ModelManagementViewModel(
            storage = storage,
            importer = ModelImporter(storage),
            nativeBridge = native,
            recognizer = WhisperSpeechRecognizer(native, FakeDiagProvider()),
            memoryProvider = FakeMemoryProvider(),
            descriptor = desc,
            ioDispatcher = dispatcher,
            clock = clock,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )
        assertEquals(ModelLifecycleState.INSTALLED, restartedVm.uiState.value.lifecycleState)
        assertFalse(restartedVm.uiState.value.isLoadedInMemory)

        // Removal requires confirmation and deletes only private copy.
        restartedVm.requestRemoveConfirmation()
        assertTrue(restartedVm.uiState.value.isConfirmRemoveVisible)
        assertTrue(restartedVm.confirmRemoveInstalledModel())
        advanceUntilIdle()
        assertEquals(ModelLifecycleState.NOT_INSTALLED, restartedVm.uiState.value.lifecycleState)
        assertFalse(storage.modelFile(desc).exists())
    }

    @Test
    fun failedNativeInitKeepsVerifiedModelOnDiskAndReportsError() = runTest {
        val valid = syntheticGgmlBytes(2048)
        val desc = syntheticDescriptor(valid)
        val storage = FileModelStorage(tempFolder.newFolder("models5"), availableBytesProvider = { 500_000_000L })
        assertTrue(ModelImporter(storage).importFromStream(desc, { ByteArrayInputStream(valid) }) is ImportResult.Success)

        val failingNative = FakeWhisperNative(initOk = false)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val vm = ModelManagementViewModel(
            storage = storage,
            importer = ModelImporter(storage),
            nativeBridge = failingNative,
            recognizer = WhisperSpeechRecognizer(failingNative, FakeDiagProvider()),
            memoryProvider = FakeMemoryProvider(),
            descriptor = desc,
            ioDispatcher = dispatcher,
            scopeOverride = kotlinx.coroutines.CoroutineScope(dispatcher)
        )

        assertTrue(vm.loadModel())
        advanceUntilIdle()
        assertEquals(ModelLifecycleState.ERROR, vm.uiState.value.lifecycleState)
        assertFalse(vm.uiState.value.isLoadedInMemory)
        assertFalse(vm.uiState.value.isBusy)
        assertTrue(vm.uiState.value.canLoad)
        assertTrue(vm.uiState.value.canRemove)
        assertNotNull(vm.uiState.value.errorMessage)
        assertTrue(storage.modelFile(desc).exists())
        assertNull(vm.uiState.value.cycleMetrics.firstOrNull())
    }
}
