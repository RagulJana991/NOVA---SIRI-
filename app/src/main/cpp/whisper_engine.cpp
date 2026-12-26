#include "whisper_engine.h"

#include <algorithm>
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

// Privacy boundary: suppress whisper.cpp internal stdout/stderr logging.
void silentLogCallback(ggml_log_level /*level*/, const char* /*text*/, void* /*user_data*/) {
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
    released_ = false;
    releaseRequestedDuringLoad_ = false;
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
        if (loading_) {
            lastError_ = "Model load is already in progress.";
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
        releaseRequestedDuringLoad_ = false;
        status_ = NativeStatus::ModelLoading;
        lastError_.clear();
    }

    // Load outside mutex so snapshot()/release() cannot deadlock during disk I/O.
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = false;
    whisper_context* newCtx = whisper_init_from_file_with_params(modelPath.c_str(), cparams);

    std::lock_guard<std::mutex> lock(mutex_);
    loading_ = false;

    if (releaseRequestedDuringLoad_ || released_) {
        if (newCtx != nullptr) {
            whisper_free(newCtx);
        }
        releaseRequestedDuringLoad_ = false;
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
    if (loading_) {
        lastError_ = "Cannot unload model while loading is in progress.";
        return;
    }
    freeContextLocked();
    if (initialized_ && !released_) {
        status_ = NativeStatus::NativeReady;
        lastError_.clear();
    }
}

void WhisperEngine::requestCancel() {
    cancelRequested_.store(true);
}

void WhisperEngine::release() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (loading_) {
        releaseRequestedDuringLoad_ = true;
    }
    if (released_ && ctx_ == nullptr) {
        return;  // Idempotent cleanup.
    }
    freeContextLocked();
    cancelRequested_.store(false);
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
