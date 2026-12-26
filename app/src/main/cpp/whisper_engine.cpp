#include "whisper_engine.h"

#include <algorithm>
#include <chrono>
#include <cctype>
#include <cstdio>
#include <cstring>
#include <sstream>
#include <vector>

#include "ggml.h"
#include "whisper.h"

#if defined(__aarch64__) && defined(__linux__)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif

namespace nova::whisper {

namespace {

#ifndef NOVA_WHISPER_PINNED_TAG
#define NOVA_WHISPER_PINNED_TAG "unknown"
#endif

#ifndef NOVA_WHISPER_PINNED_COMMIT
#define NOVA_WHISPER_PINNED_COMMIT "unknown"
#endif

// Privacy boundary: suppress whisper.cpp internal stdout/stderr logging of audio/transcripts.
void silentLogCallback(ggml_log_level /*level*/, const char* /*text*/, void* /*user_data*/) {
}

struct CapturedStageTimings {
    double melMs = 0.0;
    double sampleMs = 0.0;
    double encodeMs = 0.0;
    double decodeMs = 0.0;
    double batchdMs = 0.0;
    double promptMs = 0.0;
};

// Parses ONLY numeric timing lines emitted by whisper_print_timings().
// Drops every other message so no text/tokens can ever be retained or printed.
void timingCaptureCallback(ggml_log_level /*level*/, const char* text, void* user_data) {
    if (text == nullptr || user_data == nullptr) return;
    auto* out = static_cast<CapturedStageTimings*>(user_data);
    double val = 0.0;
    if (const char* p = std::strstr(text, "mel time =")) {
        if (std::sscanf(p, "mel time = %lf ms", &val) == 1) out->melMs = val;
    } else if (const char* p = std::strstr(text, "sample time =")) {
        if (std::sscanf(p, "sample time = %lf ms", &val) == 1) out->sampleMs = val;
    } else if (const char* p = std::strstr(text, "encode time =")) {
        if (std::sscanf(p, "encode time = %lf ms", &val) == 1) out->encodeMs = val;
    } else if (const char* p = std::strstr(text, "decode time =")) {
        if (std::sscanf(p, "decode time = %lf ms", &val) == 1) out->decodeMs = val;
    } else if (const char* p = std::strstr(text, "batchd time =")) {
        if (std::sscanf(p, "batchd time = %lf ms", &val) == 1) out->batchdMs = val;
    } else if (const char* p = std::strstr(text, "prompt time =")) {
        if (std::sscanf(p, "prompt time = %lf ms", &val) == 1) out->promptMs = val;
    }
}

std::string trimAscii(const std::string& input) {
    size_t start = 0;
    while (start < input.size() && std::isspace(static_cast<unsigned char>(input[start]))) {
        ++start;
    }
    size_t end = input.size();
    while (end > start && std::isspace(static_cast<unsigned char>(input[end - 1]))) {
        --end;
    }
    return input.substr(start, end - start);
}

}  // namespace

WhisperEngine::WhisperEngine() {
    pinnedRevision_ = std::string(NOVA_WHISPER_PINNED_TAG) + " (" +
                      std::string(NOVA_WHISPER_PINNED_COMMIT).substr(0, 7) + ")";
    backendName_ = "CPU (ggml portable arm64)";
}

WhisperEngine::~WhisperEngine() {
    release();
}

int32_t WhisperEngine::clampThreads(int32_t requested) {
    return std::max<int32_t>(1, std::min<int32_t>(requested, 16));
}

bool WhisperEngine::abortCallbackThunk(void* userData) {
    auto* self = static_cast<WhisperEngine*>(userData);
    return (self != nullptr) && self->cancelRequested_.load(std::memory_order_relaxed);
}

void WhisperEngine::progressCallbackThunk(
    ::whisper_context* /*ctx*/,
    ::whisper_state* /*state*/,
    int progress,
    void* userData) {
    auto* self = static_cast<WhisperEngine*>(userData);
    if (self != nullptr) {
        self->progressPercent_.store(std::clamp(progress, 0, 100), std::memory_order_relaxed);
    }
}

bool WhisperEngine::initialize(int32_t defaultThreads) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (initialized_ && !released_) {
        return true;
    }

    whisper_log_set(&silentLogCallback, nullptr);

    const char* version = whisper_version();
    whisperVersion_ = (version != nullptr && version[0] != '\0') ? version : "unknown";

    const char* sysInfo = whisper_print_system_info();
    systemInfo_ = (sysInfo != nullptr && sysInfo[0] != '\0') ? sysInfo : "Unavailable";

    cpuFeatures_ = detectRuntimeCpuFeatures();
    configuredThreads_ = clampThreads(defaultThreads);
    cancelRequested_.store(false);
    progressPercent_.store(-1);
    released_ = false;
    releaseRequestedDuringOp_ = false;
    initialized_ = true;
    status_ = (ctx_ != nullptr) ? NativeStatus::ModelReady : NativeStatus::NativeReady;
    lastError_.clear();
    return true;
}

bool WhisperEngine::setThreadCount(int32_t threadCount) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!initialized_ || released_) {
        lastError_ = "Native engine is not initialized.";
        return false;
    }
    if (transcribing_) {
        lastError_ = "Cannot change threads during active transcription.";
        return false;
    }
    if (threadCount < 1 || threadCount > 16) {
        lastError_ = "Thread count must be between 1 and 16.";
        return false;
    }
    configuredThreads_ = threadCount;
    lastError_.clear();
    return true;
}

bool WhisperEngine::loadModel(const std::string& modelPath) {
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!initialized_ || released_) {
            lastError_ = "Cannot load model before native initialization.";
            return false;
        }
        if (loading_ || transcribing_) {
            lastError_ = "Engine is busy with another operation.";
            return false;
        }
        if (ctx_ != nullptr) {
            lastError_ = "A Whisper model context is already loaded. Unload it first.";
            return false;
        }
        if (modelPath.empty()) {
            status_ = NativeStatus::ModelMissing;
            lastError_ = "No verified model path provided.";
            return false;
        }
        loading_ = true;
        releaseRequestedDuringOp_ = false;
        status_ = NativeStatus::ModelLoading;
        lastError_.clear();
    }

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = false;
    whisper_context* newCtx = whisper_init_from_file_with_params(modelPath.c_str(), cparams);

    std::lock_guard<std::mutex> lock(mutex_);
    loading_ = false;

    if (releaseRequestedDuringOp_ || released_) {
        if (newCtx != nullptr) {
            whisper_free(newCtx);
        }
        releaseRequestedDuringOp_ = false;
        status_ = NativeStatus::Released;
        lastError_ = "Model load aborted because native engine was released.";
        return false;
    }

    if (newCtx == nullptr) {
        status_ = NativeStatus::Error;
        lastError_ = "whisper_init_from_file_with_params failed to load model.";
        return false;
    }

    ctx_ = newCtx;
    isMultilingual_ = (whisper_is_multilingual(ctx_) != 0);
    const char* readableType = whisper_model_type_readable(ctx_);
    modelType_ = (readableType != nullptr && readableType[0] != '\0') ? readableType : "unknown";
    modelVocabSize_ = static_cast<int32_t>(whisper_model_n_vocab(ctx_));
    modelAudioCtx_ = static_cast<int32_t>(whisper_model_n_audio_ctx(ctx_));
    status_ = NativeStatus::ModelReady;
    lastError_.clear();
    return true;
}

void WhisperEngine::unloadModel() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (loading_ || transcribing_) {
        lastError_ = "Cannot unload model while engine is busy.";
        return;
    }
    freeContextLocked();
    clearTranscriptLocked();
    if (initialized_ && !released_) {
        status_ = NativeStatus::NativeReady;
        lastError_.clear();
    }
}

TranscribeResultCode WhisperEngine::transcribe(
    const float* pcmSamples,
    int32_t sampleCount,
    const std::string& languageCode) {
    whisper_context* ctxSnapshot = nullptr;
    int32_t threadsSnapshot = 4;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!initialized_ || released_ || ctx_ == nullptr) {
            lastError_ = "Whisper model is not loaded.";
            return TranscribeResultCode::NotReady;
        }
        if (loading_ || transcribing_) {
            lastError_ = "Inference or model loading is already in progress.";
            return TranscribeResultCode::Busy;
        }
        if (pcmSamples == nullptr || sampleCount <= 0 || sampleCount > 240000) {
            lastError_ = "Invalid PCM sample buffer length.";
            return TranscribeResultCode::InvalidInput;
        }
        transcribing_ = true;
        releaseRequestedDuringOp_ = false;
        cancelRequested_.store(false);
        progressPercent_.store(0);
        clearTranscriptLocked();
        ctxSnapshot = ctx_;
        threadsSnapshot = configuredThreads_;
        status_ = NativeStatus::Transcribing;
        lastError_.clear();
    }

    const bool autoLang = languageCode.empty() || languageCode == "auto";
    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threadsSnapshot;
    params.language = autoLang ? nullptr : languageCode.c_str();
    params.detect_language = false;
    params.translate = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.single_segment = false;
    params.print_special = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.abort_callback = &WhisperEngine::abortCallbackThunk;
    params.abort_callback_user_data = this;
    params.progress_callback = &WhisperEngine::progressCallbackThunk;
    params.progress_callback_user_data = this;

    whisper_reset_timings(ctxSnapshot);
    const auto startTime = std::chrono::steady_clock::now();
    const int rc = whisper_full(ctxSnapshot, params, pcmSamples, sampleCount);
    const auto endTime = std::chrono::steady_clock::now();
    const int64_t durationMs = std::chrono::duration_cast<std::chrono::milliseconds>(endTime - startTime).count();

    CapturedStageTimings stageTimings{};
    whisper_log_set(&timingCaptureCallback, &stageTimings);
    whisper_print_timings(ctxSnapshot);
    whisper_log_set(&silentLogCallback, nullptr);

    const bool wasCancelled = cancelRequested_.load(std::memory_order_relaxed);
    std::string combinedText;
    std::string detectedLang;
    int32_t segCount = 0;
    float maxNoSpeech = 0.0f;
    double extractMs = 0.0;

    if (!wasCancelled && rc == 0) {
        const auto extStart = std::chrono::steady_clock::now();
        segCount = static_cast<int32_t>(whisper_full_n_segments(ctxSnapshot));
        std::ostringstream oss;
        for (int32_t i = 0; i < segCount; ++i) {
            const char* segText = whisper_full_get_segment_text(ctxSnapshot, i);
            if (segText != nullptr) {
                oss << segText;
            }
            const float noSpeech = whisper_full_get_segment_no_speech_prob(ctxSnapshot, i);
            if (noSpeech > maxNoSpeech) {
                maxNoSpeech = noSpeech;
            }
        }
        combinedText = trimAscii(oss.str());
        const int langId = whisper_full_lang_id(ctxSnapshot);
        const char* langStr = whisper_lang_str(langId);
        if (langStr != nullptr) {
            detectedLang = langStr;
        }
        const auto extEnd = std::chrono::steady_clock::now();
        extractMs = std::chrono::duration_cast<std::chrono::microseconds>(extEnd - extStart).count() / 1000.0;
    }

    std::lock_guard<std::mutex> lock(mutex_);
    transcribing_ = false;
    progressPercent_.store(-1);

    if (releaseRequestedDuringOp_ || released_) {
        freeContextLocked();
        clearTranscriptLocked();
        releaseRequestedDuringOp_ = false;
        status_ = NativeStatus::Released;
        lastError_ = "Transcription aborted because native engine was released.";
        return TranscribeResultCode::Cancelled;
    }

    if (wasCancelled) {
        clearTranscriptLocked();
        lastTranscript_.code = TranscribeResultCode::Cancelled;
        lastTranscript_.inferenceDurationMs = durationMs;
        status_ = NativeStatus::ModelReady;
        lastError_.clear();
        return TranscribeResultCode::Cancelled;
    }

    if (rc != 0) {
        clearTranscriptLocked();
        lastTranscript_.code = TranscribeResultCode::Error;
        lastTranscript_.inferenceDurationMs = durationMs;
        status_ = NativeStatus::ModelReady;
        lastError_ = "Native whisper_full failed (code=" + std::to_string(rc) + ").";
        return TranscribeResultCode::Error;
    }

    const bool isNoSpeech = combinedText.empty() || segCount <= 0 || maxNoSpeech >= 0.75f;
    lastTranscript_.code = isNoSpeech ? TranscribeResultCode::NoSpeech : TranscribeResultCode::Success;
    lastTranscript_.text = isNoSpeech ? "" : combinedText;
    lastTranscript_.detectedLanguage = detectedLang;
    lastTranscript_.segmentCount = segCount;
    lastTranscript_.maxNoSpeechProb = maxNoSpeech;
    lastTranscript_.inferenceDurationMs = durationMs;
    lastTranscript_.melMs = stageTimings.melMs;
    lastTranscript_.encodeMs = stageTimings.encodeMs;
    lastTranscript_.decodeMs = stageTimings.decodeMs;
    lastTranscript_.batchdMs = stageTimings.batchdMs;
    lastTranscript_.promptMs = stageTimings.promptMs;
    lastTranscript_.sampleMs = stageTimings.sampleMs;
    lastTranscript_.extractMs = extractMs;
    status_ = NativeStatus::ModelReady;
    lastError_.clear();
    return lastTranscript_.code;
}

void WhisperEngine::requestCancel() {
    cancelRequested_.store(true, std::memory_order_relaxed);
}

int32_t WhisperEngine::getInferenceProgress() const {
    return progressPercent_.load(std::memory_order_relaxed);
}

void WhisperEngine::clearLastTranscript() {
    std::lock_guard<std::mutex> lock(mutex_);
    clearTranscriptLocked();
}

void WhisperEngine::clearTranscriptLocked() {
    lastTranscript_ = TranscriptSnapshot{};
}

void WhisperEngine::release() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (loading_ || transcribing_) {
        cancelRequested_.store(true, std::memory_order_relaxed);
        releaseRequestedDuringOp_ = true;
        released_ = true;
        initialized_ = false;
        status_ = NativeStatus::Released;
        lastError_.clear();
        return;
    }
    if (released_ && ctx_ == nullptr) {
        return;  // Idempotent cleanup.
    }
    freeContextLocked();
    clearTranscriptLocked();
    cancelRequested_.store(false);
    progressPercent_.store(-1);
    initialized_ = false;
    released_ = true;
    status_ = NativeStatus::Released;
    lastError_.clear();
}

void WhisperEngine::freeContextLocked() {
    if (ctx_ != nullptr) {
        whisper_free(ctx_);
        ctx_ = nullptr;
    }
    isMultilingual_ = false;
    modelVocabSize_ = 0;
    modelAudioCtx_ = 0;
    modelType_.clear();
}

NativeInfoSnapshot WhisperEngine::snapshot() const {
    std::lock_guard<std::mutex> lock(mutex_);
    NativeInfoSnapshot snap;
    snap.initialized = initialized_;
    snap.modelLoaded = (ctx_ != nullptr);
    snap.isMultilingual = isMultilingual_;
    snap.status = status_;
    snap.configuredThreads = configuredThreads_;
    snap.modelVocabSize = modelVocabSize_;
    snap.modelAudioCtx = modelAudioCtx_;
    snap.whisperVersion = whisperVersion_;
    snap.pinnedRevision = pinnedRevision_;
    snap.backendName = backendName_;
    snap.cpuFeatures = cpuFeatures_;
    snap.systemInfo = systemInfo_;
    snap.modelType = modelType_;
    snap.lastError = lastError_;
    return snap;
}

TranscriptSnapshot WhisperEngine::lastTranscript() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return lastTranscript_;
}

std::string WhisperEngine::detectRuntimeCpuFeatures() {
#if defined(__aarch64__) && defined(__linux__)
    const unsigned long hwcap = getauxval(AT_HWCAP);
    const unsigned long hwcap2 = getauxval(AT_HWCAP2);
    std::vector<const char*> flags;

#ifdef HWCAP_ASIMD
    if (hwcap & HWCAP_ASIMD) flags.push_back("ASIMD");
#endif
#ifdef HWCAP_FPHP
    if (hwcap & HWCAP_FPHP) flags.push_back("FPHP");
#endif
#ifdef HWCAP_ASIMDHP
    if (hwcap & HWCAP_ASIMDHP) flags.push_back("ASIMDHP");
#endif
#ifdef HWCAP_ASIMDDP
    if (hwcap & HWCAP_ASIMDDP) flags.push_back("ASIMDDP");
#endif
#ifdef HWCAP_SVE
    if (hwcap & HWCAP_SVE) flags.push_back("SVE");
#endif
#ifdef HWCAP2_SVE2
    if (hwcap2 & HWCAP2_SVE2) flags.push_back("SVE2");
#endif
#ifdef HWCAP2_I8MM
    if (hwcap2 & HWCAP2_I8MM) flags.push_back("I8MM");
#endif
#ifdef HWCAP2_BF16
    if (hwcap2 & HWCAP2_BF16) flags.push_back("BF16");
#endif
#ifdef HWCAP2_SME
    if (hwcap2 & HWCAP2_SME) flags.push_back("SME");
#endif

    if (flags.empty()) {
        return "None reported";
    }
    std::ostringstream out;
    for (size_t i = 0; i < flags.size(); ++i) {
        if (i > 0) out << ", ";
        out << flags[i];
    }
    return out.str();
#else
    return "Non-ARM64 target";
#endif
}

}  // namespace nova::whisper
