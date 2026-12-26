package com.nova.assistant.speech.asr

/**
 * Configuration and pinned upstream metadata for whisper.cpp native integration.
 */
data class WhisperConfig(
    val threadCount: Int = DEFAULT_THREAD_COUNT
) {
    companion object {
        const val PINNED_TAG = "v1.9.6"
        const val PINNED_COMMIT_FULL = "96ec4d9823e9d0211944172da35f9f29134af990"
        const val PINNED_COMMIT_SHORT = "96ec4d9"
        const val UPSTREAM_REPO = "https://github.com/ggml-org/whisper.cpp"
        const val LICENSE_NAME = "MIT License (ggml authors)"
        const val CPU_BACKEND_LABEL = "CPU (ggml portable arm64)"
        const val NATIVE_LIB_NAME = "nova_whisper"

        const val MIN_THREADS = 1
        const val MAX_THREADS = 16
        const val DEFAULT_THREAD_COUNT = 4

        fun isValidThreadCount(threads: Int): Boolean = threads in MIN_THREADS..MAX_THREADS

        fun recommendThreads(availableProcessors: Int): Int {
            if (availableProcessors <= 0) return DEFAULT_THREAD_COUNT
            // Conservative default leaving headroom for UI and Android system threads.
            return (availableProcessors / 2).coerceIn(MIN_THREADS, DEFAULT_THREAD_COUNT)
        }
    }
}
