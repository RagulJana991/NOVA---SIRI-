#ifndef NOVA_WHISPER_ENGINE_H
#define NOVA_WHISPER_ENGINE_H

#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>

struct whisper_context;

namespace nova::whisper {

/**
 * Lifecycle status reported by the native whisper.cpp foundation wrapper.
 * Mirrors Kotlin WhisperEngineState names without claiming unachieved states.
 */
enum class NativeStatus : int32_t {
    NotInitialized = 0,
    NativeReady = 1,
    ModelMissing = 2,
    ModelLoading = 3,
    ModelReady = 4,
    Transcribing = 5,
    Cancelled = 6,
    Error = 7,
    Released = 8
};

struct NativeInfoSnapshot {
    bool initialized = false;
    bool modelLoaded = false;
    bool isMultilingual = false;
    NativeStatus status = NativeStatus::NotInitialized;
    int32_t configuredThreads = 4;
    int32_t modelVocabSize = 0;
    int32_t modelAudioCtx = 0;
    std::string whisperVersion;
    std::string pinnedRevision;
    std::string backendName;
    std::string cpuFeatures;
    std::string systemInfo;
    std::string modelType;
    std::string lastError;
};

/**
 * Thread-safe, leak-free wrapper around the pinned whisper.cpp C API.
 *
 * Phase 1D.2 scope:
 * - Native initialization, metadata/CPU-feature reporting, and idempotent cleanup.
 * - Real CPU-only model loading (whisper_init_from_file_with_params), model info
 *   (multilingual, readable type, vocab, audio ctx), and safe unload (whisper_free).
 * - Duplicate load prevention & concurrent unload/release protection.
 * - Never returns fabricated transcription results.
 * - Never logs audio, paths with private content, or transcript text.
 */
class WhisperEngine {
public:
    WhisperEngine();
    ~WhisperEngine();

    WhisperEngine(const WhisperEngine&) = delete;
    WhisperEngine& operator=(const WhisperEngine&) = delete;

    // Initializes native diagnostics state (does NOT load any model file).
    bool initialize(int32_t defaultThreads);

    // Configures worker thread count for future inference calls (clamped to [1, 16]).
    bool setThreadCount(int32_t threadCount);

    // Loads a verified GGML model file using CPU backend (use_gpu = false).
    // Safe against concurrent calls and duplicate loads.
    bool loadModel(const std::string& modelPath);

    // Frees loaded whisper_context if present without unloading the shared library.
    void unloadModel();

    // Cooperative cancel flag hook for future whisper_full abort callbacks.
    void requestCancel();

    // Idempotent cleanup: frees any loaded model context and marks engine released.
    void release();

    NativeInfoSnapshot snapshot() const;

private:
    static std::string detectRuntimeCpuFeatures();
    static int32_t clampThreads(int32_t requested);
    void freeContextLocked();

    mutable std::mutex mutex_;
    whisper_context* ctx_ = nullptr;
    bool initialized_ = false;
    bool loading_ = false;
    bool released_ = false;
    bool releaseRequestedDuringLoad_ = false;
    bool isMultilingual_ = false;
    int32_t modelVocabSize_ = 0;
    int32_t modelAudioCtx_ = 0;
    std::atomic<bool> cancelRequested_{false};
    NativeStatus status_ = NativeStatus::NotInitialized;
    int32_t configuredThreads_ = 4;
    std::string whisperVersion_;
    std::string pinnedRevision_;
    std::string backendName_;
    std::string cpuFeatures_;
    std::string systemInfo_;
    std::string modelType_;
    std::string lastError_;
};

}  // namespace nova::whisper

#endif  // NOVA_WHISPER_ENGINE_H
