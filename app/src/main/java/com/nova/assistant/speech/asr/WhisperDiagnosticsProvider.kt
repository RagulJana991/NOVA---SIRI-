package com.nova.assistant.speech.asr

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug

/**
 * Provides runtime ABI, processor count, and memory metrics without collecting unique device IDs.
 */
interface WhisperDiagnosticsProvider {
    fun deviceAbi(): String
    fun availableProcessors(): Int
    fun readMemorySnapshot(): WhisperMemorySnapshot
}

class AndroidWhisperDiagnosticsProvider(
    context: Context
) : WhisperDiagnosticsProvider {

    private val appContext = context.applicationContext
    private val activityManager =
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    override fun deviceAbi(): String =
        Build.SUPPORTED_ABIS.firstOrNull()?.takeIf { it.isNotBlank() } ?: "Unavailable"

    override fun availableProcessors(): Int =
        Runtime.getRuntime().availableProcessors().coerceAtLeast(0)

    override fun readMemorySnapshot(): WhisperMemorySnapshot {
        val memInfo = ActivityManager.MemoryInfo()
        val hasSysMem = try {
            if (activityManager != null) {
                activityManager.getMemoryInfo(memInfo)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }

        val pssKb = try {
            Debug.getPss().takeIf { it >= 0L }
        } catch (_: Throwable) {
            null
        }

        val nativeHeapBytes = try {
            Debug.getNativeHeapAllocatedSize().takeIf { it >= 0L }
        } catch (_: Throwable) {
            null
        }

        return WhisperMemorySnapshot(
            availableSystemBytes = if (hasSysMem) memInfo.availMem else null,
            totalSystemBytes = if (hasSysMem) memInfo.totalMem else null,
            lowMemory = if (hasSysMem) memInfo.lowMemory else null,
            novaPssKb = pssKb,
            nativeHeapAllocatedBytes = nativeHeapBytes
        )
    }
}
