package com.nova.assistant.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure Kotlin formatting and unit-conversion utilities for Nova diagnostics.
 */
object DiagnosticsFormatting {
    const val UNAVAILABLE = "Unavailable"
    const val BYTES_PER_MIB = 1024.0 * 1024.0
    const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
    const val BYTES_PER_DECIMAL_GB = 1_000_000_000.0

    fun formatGiB(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return UNAVAILABLE
        val gib = bytes.toDouble() / BYTES_PER_GIB
        return String.format(Locale.US, "%.2f GiB", gib)
    }

    fun formatMiB(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return UNAVAILABLE
        val mib = bytes.toDouble() / BYTES_PER_MIB
        return String.format(Locale.US, "%.0f MiB", mib)
    }

    fun formatStorageGB(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return UNAVAILABLE
        val gb = bytes.toDouble() / BYTES_PER_DECIMAL_GB
        return if (gb >= 100.0) {
            String.format(Locale.US, "%.1f GB", gb)
        } else {
            String.format(Locale.US, "%.2f GB", gb)
        }
    }

    fun formatMemoryBytesAdaptive(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return UNAVAILABLE
        return if (bytes >= (BYTES_PER_GIB.toLong())) {
            formatGiB(bytes)
        } else {
            formatMiB(bytes)
        }
    }

    fun calculateBatteryPercent(level: Int, scale: Int): Int? {
        if (level < 0 || scale <= 0) return null
        val pct = (level.toLong() * 100L) / scale.toLong()
        return pct.coerceIn(0L, 100L).toInt()
    }

    fun formatBatteryPercent(percent: Int?): String {
        if (percent == null || percent !in 0..100) return UNAVAILABLE
        return "$percent%"
    }

    fun formatTextOrUnavailable(value: String?): String {
        val cleaned = value?.trim()
        return if (cleaned.isNullOrEmpty() || cleaned.equals("unknown", ignoreCase = true)) {
            UNAVAILABLE
        } else {
            cleaned
        }
    }

    fun formatSocSummary(manufacturer: String?, model: String?): String {
        val cleanMfg = formatTextOrUnavailable(manufacturer)
        val cleanModel = formatTextOrUnavailable(model)
        return when {
            cleanMfg == UNAVAILABLE && cleanModel == UNAVAILABLE -> UNAVAILABLE
            cleanMfg == UNAVAILABLE -> cleanModel
            cleanModel == UNAVAILABLE -> cleanMfg
            else -> "$cleanMfg $cleanModel"
        }
    }

    fun calculateUsedFraction(totalBytes: Long?, availableBytes: Long?): Float? {
        if (totalBytes == null || availableBytes == null || totalBytes <= 0L || availableBytes < 0L) {
            return null
        }
        val clampedAvail = availableBytes.coerceAtMost(totalBytes)
        val used = (totalBytes - clampedAvail).toDouble()
        return (used / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun formatLowMemoryStatus(isLowMemory: Boolean?): String = when (isLowMemory) {
        true -> "Low Memory"
        false -> "Normal"
        null -> UNAVAILABLE
    }

    fun formatTimestamp(epochMillis: Long?): String {
        if (epochMillis == null || epochMillis <= 0L) return UNAVAILABLE
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
        return formatter.format(Date(epochMillis))
    }
}
