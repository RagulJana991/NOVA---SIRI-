#ifndef NOVA_WHISPER_ENGINE_H
#define NOVA_WHISPER_ENGINE_H

#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>

struct whisper_context;
struct whisper_state;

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

enum class TranscribeResultCode : int32_t {
    Success = 0,
    NoSpeech = 1,
    Cancelled = 2,
    Error = 3,
    NotReady = 4,
    Busy = 5,
    InvalidInput = 6
};

struct NativeInfoSnapshot {
    bool initialized = false;
    bool modelLoaded = false;
    bool isMultilingual = false;
    bool fallbackRequired = false;
    NativeStatus status = NativeStatus::NotInitialized;
    int32_t configuredThreads = 4;
    int32_t modelVocabSize = 0;
    int32_t modelAudioCtx = 0;
    int32_t modelFtype = -1;
    std::string whisperVersion;
    std::string pinnedRevision;
    std::string buildVariant;
    std::string compiledOptimizations;
    std::string backendName;
    std::string cpuFeatures;
    std::string fallbackStatus;
    std::string activeKernelInfo;
    std::string modelDataType;
    std::string systemInfo;
    std::string modelType;
    std::string lastError;
};

struct TranscriptSnapshot {
    TranscribeResultCode code = TranscribeResultCode::NotReady;
    std::string text;
    std::string detectedLanguage;
    int32_t segmentCount = 0;
    float maxNoSpeechProb = 0.0f;
    int64_t inferenceDurationMs = 0;
    double melMs = 0.0;
    double encodeMs = 0.0;
    double decodeMs = 0.0;
    double batchdMs = 0.0;
    double promptMs = 0.0;
    double sampleMs = 0.0;
    double extractMs = 0.0;
};

/**
 * Thread-safe, leak-free wrapper around the pinned whisper.cpp C API.
 *
 * Phase 1D.3 scope:
 * - Native initialization, metadata/CPU-feature reporting, and idempotent cleanup.
 * - Real CPU-only model loading (whisper_init_from_file_with_params), model info,
 *   and safe unload (whisper_free).
 * - Real offline transcription via whisper_full() with greedy decoding, no_context,
 *   translate=false, cooperative abort_callback, and real progress_callback.
 * - Strict serialization preventing concurrent inference, unload, or use-after-release.
 * - Never logs audio, paths with private content, or transcript text.
 */
class WhisperEngine {
public:
    WhisperEngine();
    ~WhisperEngine();

    WhisperEngine(const WhisperEngine&) = delete;
    WhisperEngine& operator=(const WhisperEngine&) = delete;

    bool initialize(int32_t defaultThreads);
    bool setThreadCount(int32_t threadCount);
    bool loadModel(const std::string& modelPath);
    void unloadModel();

    // Runs whisper_full() synchronously on the caller's background thread.
    // languageCode: "en", "ta", or ""/"auto" for automatic detection.
    TranscribeResultCode transcribe(
        const float* pcmSamples,
        int32_t sampleCount,
        const std::string& languageCode);

    // Cooperative cancel flag read by whisper.cpp abort_callback.
    void requestCancel();

    // Real progress percent [0..100] reported by whisper_progress_callback, or -1 if unavailable.
    int32_t getInferenceProgress() const;

    // Clears last transcript buffer from native memory.
    void clearLastTranscript();

    // Idempotent cleanup: aborts active inference if needed, frees context safely.
    void release();

    NativeInfoSnapshot snapshot() const;
    TranscriptSnapshot lastTranscript() const;

private:
    static std::string detectRuntimeCpuFeatures();
    static std::string checkRequiredCpuFeatures();
    static std::string describeModelFtype(int32_t ftype);
    static std::string describeActiveKernelPath(int32_t ftype);
    static int32_t clampThreads(int32_t requested);
    static bool abortCallbackThunk(void* userData);
    static void progressCallbackThunk(
        ::whisper_context* ctx,
        ::whisper_state* state,
        int progress,
        void* userData);
    void freeContextLocked();
    void clearTranscriptLocked();

    mutable std::mutex mutex_;
    whisper_context* ctx_ = nullptr;
    bool initialized_ = false;
    bool loading_ = false;
    bool transcribing_ = false;
    bool released_ = false;
    bool releaseRequestedDuringOp_ = false;
    bool isMultilingual_ = false;
    bool fallbackRequired_ = false;
    int32_t modelVocabSize_ = 0;
    int32_t modelAudioCtx_ = 0;
    int32_t modelFtype_ = -1;
    std::atomic<bool> cancelRequested_{false};
    std::atomic<int32_t> progressPercent_{-1};
    NativeStatus status_ = NativeStatus::NotInitialized;
    int32_t configuredThreads_ = 4;
    std::string whisperVersion_;
    std::string pinnedRevision_;
    std::string buildVariant_;
    std::string compiledOptimizations_;
    std::string backendName_;
    std::string cpuFeatures_;
    std::string fallbackStatus_;
    std::string activeKernelInfo_;
    std::string modelDataType_;
    std::string systemInfo_;
    std::string modelType_;
    std::string lastError_;
    TranscriptSnapshot lastTranscript_;
};

}  // namespace nova::whisper

#endif  // NOVA_WHISPER_ENGINE_H
