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

#ifndef NOVA_ARM_VARIANT_LABEL
#define NOVA_ARM_VARIANT_LABEL "ARM-0 (portable)"
#endif

#ifndef NOVA_ARM_BACKEND_LABEL
#define NOVA_ARM_BACKEND_LABEL "CPU (ggml portable arm64)"
#endif

#ifndef NOVA_ARM_COMPILED_OPTS
#define NOVA_ARM_COMPILED_OPTS "NEON, FMA, FP16_FORMAT_IEEE"
#endif

#ifndef NOVA_ARM_REQ_FP16
#define NOVA_ARM_REQ_FP16 0
#endif

#ifndef NOVA_ARM_REQ_DOTPROD
#define NOVA_ARM_REQ_DOTPROD 0
#endif

#ifndef NOVA_ARM_REQ_I8MM
#define NOVA_ARM_REQ_I8MM 0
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
    buildVariant_ = NOVA_ARM_VARIANT_LABEL;
    compiledOptimizations_ = NOVA_ARM_COMPILED_OPTS;
    backendName_ = NOVA_ARM_BACKEND_LABEL;
    fallbackStatus_ = "Pending initialization";
    activeKernelInfo_ = "Not loaded (inspects model ftype on load)";
    modelDataType_ = "Not loaded";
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

    // Runtime CPU safety guard: check required ISA extensions BEFORE calling
    // any whisper.cpp / ggml function that may have been compiled with -march=...
    cpuFeatures_ = detectRuntimeCpuFeatures();
    const std::string missingFeatures = checkRequiredCpuFeatures();
    if (!missingFeatures.empty()) {
        fallbackRequired_ = true;
        fallbackStatus_ = "Fallback required (missing: " + missingFeatures + ")";
        status_ = NativeStatus::Error;
        initialized_ = false;
        lastError_ = "CPU lacks required ISA extensions for " + buildVariant_ +
                     " (" + missingFeatures + "). Use ARM-0 portable fallback build.";
        return false;
    }

    fallbackRequired_ = false;
#if (NOVA_ARM_REQ_FP16 || NOVA_ARM_REQ_DOTPROD || NOVA_ARM_REQ_I8MM)
    fallbackStatus_ = "Not required (required CPU features verified)";
#else
    fallbackStatus_ = "Portable baseline (no extra ISA required)";
#endif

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
    modelFtype_ = static_cast<int32_t>(whisper_model_ftype(ctx_));
    modelDataType_ = describeModelFtype(modelFtype_);
    activeKernelInfo_ = describeActiveKernelPath(modelFtype_);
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
    modelFtype_ = -1;
    modelType_.clear();
    modelDataType_ = "Not loaded";
    activeKernelInfo_ = "Not loaded (inspects model ftype on load)";
}

NativeInfoSnapshot WhisperEngine::snapshot() const {
    std::lock_guard<std::mutex> lock(mutex_);
    NativeInfoSnapshot snap;
    snap.initialized = initialized_;
    snap.modelLoaded = (ctx_ != nullptr);
    snap.isMultilingual = isMultilingual_;
    snap.fallbackRequired = fallbackRequired_;
    snap.status = status_;
    snap.configuredThreads = configuredThreads_;
    snap.modelVocabSize = modelVocabSize_;
    snap.modelAudioCtx = modelAudioCtx_;
    snap.modelFtype = modelFtype_;
    snap.whisperVersion = whisperVersion_;
    snap.pinnedRevision = pinnedRevision_;
    snap.buildVariant = buildVariant_;
    snap.compiledOptimizations = compiledOptimizations_;
    snap.backendName = backendName_;
    snap.cpuFeatures = cpuFeatures_;
    snap.fallbackStatus = fallbackStatus_;
    snap.activeKernelInfo = activeKernelInfo_;
    snap.modelDataType = modelDataType_;
    snap.systemInfo = systemInfo_;
    snap.modelType = modelType_;
    snap.lastError = lastError_;
    return snap;
}

TranscriptSnapshot WhisperEngine::lastTranscript() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return lastTranscript_;
}

std::string WhisperEngine::checkRequiredCpuFeatures() {
#if !(NOVA_ARM_REQ_FP16 || NOVA_ARM_REQ_DOTPROD || NOVA_ARM_REQ_I8MM)
    return "";
#elif defined(__aarch64__) && defined(__linux__)
    const unsigned long hwcap = getauxval(AT_HWCAP);
    const unsigned long hwcap2 = getauxval(AT_HWCAP2);
    std::vector<const char*> missing;

#if NOVA_ARM_REQ_FP16
    bool hasFp16 = true;
#ifdef HWCAP_FPHP
    hasFp16 = hasFp16 && ((hwcap & HWCAP_FPHP) != 0);
#else
    hasFp16 = false;
#endif
#ifdef HWCAP_ASIMDHP
    hasFp16 = hasFp16 && ((hwcap & HWCAP_ASIMDHP) != 0);
#else
    hasFp16 = false;
#endif
    if (!hasFp16) missing.push_back("FPHP/ASIMDHP");
#endif

#if NOVA_ARM_REQ_DOTPROD
#ifdef HWCAP_ASIMDDP
    if ((hwcap & HWCAP_ASIMDDP) == 0) missing.push_back("ASIMDDP");
#else
    missing.push_back("ASIMDDP");
#endif
#endif

#if NOVA_ARM_REQ_I8MM
#ifdef HWCAP2_I8MM
    if ((hwcap2 & HWCAP2_I8MM) == 0) missing.push_back("I8MM");
#else
    missing.push_back("I8MM");
#endif
#endif

    if (missing.empty()) return "";
    std::ostringstream out;
    for (size_t i = 0; i < missing.size(); ++i) {
        if (i > 0) out << ", ";
        out << missing[i];
    }
    return out.str();
#else
    return "ARM64 runtime hwcap unavailable";
#endif
}

std::string WhisperEngine::describeModelFtype(int32_t ftype) {
    switch (ftype) {
        case 0: return "F32 (ftype=0, unquantized)";
        case 1: return "MOSTLY_F16 (ftype=1, F16 weights / F32 biases)";
        case 2: return "MOSTLY_Q4_0 (ftype=2, quantized)";
        case 3: return "MOSTLY_Q4_1 (ftype=3, quantized)";
        case 7: return "MOSTLY_Q8_0 (ftype=7, quantized)";
        case 8: return "MOSTLY_Q5_0 (ftype=8, quantized)";
        case 9: return "MOSTLY_Q5_1 (ftype=9, quantized)";
        case 10: return "MOSTLY_Q2_K (ftype=10, quantized)";
        case 11: return "MOSTLY_Q3_K_S (ftype=11, quantized)";
        case 12: return "MOSTLY_Q3_K_M (ftype=12, quantized)";
        case 13: return "MOSTLY_Q3_K_L (ftype=13, quantized)";
        case 14: return "MOSTLY_Q4_K_S (ftype=14, quantized)";
        case 15: return "MOSTLY_Q4_K_M (ftype=15, quantized)";
        case 16: return "MOSTLY_Q5_K_S (ftype=16, quantized)";
        case 17: return "MOSTLY_Q5_K_M (ftype=17, quantized)";
        case 18: return "MOSTLY_Q6_K (ftype=18, quantized)";
        default: return ftype >= 0 ? ("ftype=" + std::to_string(ftype)) : "Not loaded";
    }
}

std::string WhisperEngine::describeActiveKernelPath(int32_t ftype) {
    if (ftype == 1) {
        return "ggml_vec_dot_f16_f32 -> F16->F32 widen + NEON F32 FMA (DOTPROD/I8MM/FP16_VA unused on F16)";
    }
    if (ftype == 0) {
        return "ggml_vec_dot_f32 -> NEON F32 FMA";
    }
    if (ftype >= 2) {
        return "Quantized ggml vec_dot (DOTPROD/I8MM/REPACK eligible if compiled)";
    }
    return "Not loaded";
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
