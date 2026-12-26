#include <jni.h>

#include <mutex>
#include <string>

#include "whisper_engine.h"

namespace {

std::mutex g_engine_mutex;
nova::whisper::WhisperEngine* g_engine = nullptr;

nova::whisper::WhisperEngine& ensureEngineLocked() {
    if (g_engine == nullptr) {
        g_engine = new nova::whisper::WhisperEngine();
    }
    return *g_engine;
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
    auto& engine = ensureEngineLocked();
    return engine.initialize(static_cast<int32_t>(defaultThreads)) ? JNI_TRUE : JNI_FALSE;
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
    auto& engine = ensureEngineLocked();
    return toJString(env, engine.snapshot().pinnedRevision);
}

JNIEXPORT jstring JNICALL
Java_com_nova_assistant_speech_asr_WhisperNativeBridge_nativeGetBackendInfo(
        JNIEnv* env,
        jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    auto& engine = ensureEngineLocked();
    return toJString(env, engine.snapshot().backendName);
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
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_engine == nullptr || modelPath == nullptr) {
        return JNI_FALSE;
    }
    const char* chars = env->GetStringUTFChars(modelPath, nullptr);
    if (chars == nullptr) {
        return JNI_FALSE;
    }
    const bool loaded = g_engine->loadModel(chars);
    env->ReleaseStringUTFChars(modelPath, chars);
    return loaded ? JNI_TRUE : JNI_FALSE;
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
    if (g_engine != nullptr) {
        g_engine->release();
        delete g_engine;
        g_engine = nullptr;
    }
}

}  // extern "C"
