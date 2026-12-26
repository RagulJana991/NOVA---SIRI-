#include <jni.h>

#include <memory>
#include <mutex>
#include <string>

#include "whisper_engine.h"

namespace {

std::mutex g_engine_mutex;
std::shared_ptr<nova::whisper::WhisperEngine> g_engine;

std::shared_ptr<nova::whisper::WhisperEngine> ensureEngineLocked() {
    if (!g_engine) {
        g_engine = std::make_shared<nova::whisper::WhisperEngine>();
    }
    return g_engine;
}

jstring toJString(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeInitialize(
        JNIEnv* /*env*/,
        jobject /*thiz*/,
        jint defaultThreads) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    auto engine = ensureEngineLocked();
    return engine->initialize(static_cast<int32_t>(defaultThreads)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetStatusCode(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return static_cast<jint>(nova::whisper::NativeStatus::NotInitialized);
    }
    return static_cast<jint>(g_engine->snapshot().status);
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetWhisperVersion(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return toJString(env, "Not initialized");
    }
    const auto snap = g_engine->snapshot();
    return toJString(env, snap.whisperVersion.empty() ? "Not initialized" : snap.whisperVersion);
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetPinnedRevision(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    auto engine = ensureEngineLocked();
    return toJString(env, engine->snapshot().pinnedRevision);
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetBackendInfo(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    auto engine = ensureEngineLocked();
    return toJString(env, engine->snapshot().backendName);
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetCpuFeatures(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return toJString(env, "Unavailable");
    }
    const auto snap = g_engine->snapshot();
    return toJString(env, snap.cpuFeatures.empty() ? "Unavailable" : snap.cpuFeatures);
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetSystemInfo(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return toJString(env, "Unavailable");
    }
    const auto snap = g_engine->snapshot();
    return toJString(env, snap.systemInfo.empty() ? "Unavailable" : snap.systemInfo);
}

JNIEXPORT jboolean JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeSetThreadCount(
        JNIEnv* /*env*/,
        jobject /*thiz*/,
        jint threadCount) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return JNI_FALSE;
    }
    return g_engine->setThreadCount(static_cast<int32_t>(threadCount)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetConfiguredThreads(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return 0;
    }
    return static_cast<jint>(g_engine->snapshot().configuredThreads);
}

JNIEXPORT jboolean JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeLoadModel(
        JNIEnv* env,
        jobject /*thiz*/,
        jstring modelPath) {
    std::shared_ptr<nova::whisper::WhisperEngine> engine;
    std::string path;
    {
        std::lock_guard<std::mutex> lock(g_engine_mutex);
        if (!g_engine || modelPath == nullptr) {
            return JNI_FALSE;
        }
        const char* chars = env->GetStringUTFChars(modelPath, nullptr);
        if (chars == nullptr) {
            return JNI_FALSE;
        }
        path.assign(chars);
        env->ReleaseStringUTFChars(modelPath, chars);
        engine = g_engine;
    }
    // shared_ptr keeps engine alive if nativeRelease() runs concurrently during disk I/O.
    return engine->loadModel(path) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeUnloadModel(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine != nullptr) {
        g_engine->unloadModel();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeIsModelLoaded(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return JNI_FALSE;
    }
    return g_engine->snapshot().modelLoaded ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeIsMultilingual(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return JNI_FALSE;
    }
    return g_engine->snapshot().isMultilingual ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetModelType(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return toJString(env, "Not loaded");
    }
    const auto snap = g_engine->snapshot();
    return toJString(env, snap.modelType.empty() ? "Not loaded" : snap.modelType);
}

JNIEXPORT jint JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetModelVocabSize(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return 0;
    }
    return static_cast<jint>(g_engine->snapshot().modelVocabSize);
}

JNIEXPORT jint JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetModelAudioCtx(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return 0;
    }
    return static_cast<jint>(g_engine->snapshot().modelAudioCtx);
}

JNIEXPORT void JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeRequestCancel(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine != nullptr) {
        g_engine->requestCancel();
    }
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetLastError(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr) {
        return toJString(env, "");
    }
    return toJString(env, g_engine->snapshot().lastError);
}

JNIEXPORT void JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeRelease(
        JNIEnv* /*env*/,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine) {
        g_engine->release();
        g_engine.reset();
    }
}

}  // extern "C"
