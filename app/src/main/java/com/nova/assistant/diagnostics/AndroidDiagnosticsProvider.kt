package com.nova.assistant.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.nova.assistant.core.Clock
import com.nova.assistant.core.DiagnosticsFormatting
import com.nova.assistant.core.EngineStatus
import com.nova.assistant.core.SystemClockProvider

/**
 * Reads live, non-identifying runtime hardware and permission state from Android APIs.
 *
 * Privacy guarantees:
 * - Never accesses serial numbers, IMEI, Android ID, MAC addresses, or account data.
 * - Never hardcodes benchmark values.
 * - Never requests runtime permissions or initializes audio/AI/network components.
 */
class AndroidDiagnosticsProvider(
    context: Context,
    private val clock: Clock = SystemClockProvider
) : DiagnosticsProvider {

    private val appContext = context.applicationContext

    override fun capture(): HardwareDiagnosticsSnapshot {
        val memoryInfo = readMemoryInfo()
        val storageStats = readInternalStorageStats()
        val batteryInfo = readBatteryInfo()

        return HardwareDiagnosticsSnapshot(
            capturedAtMillis = clock.currentTimeMillis(),
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            androidRelease = Build.VERSION.RELEASE,
            apiLevel = Build.VERSION.SDK_INT,
            cpuArchitecture = Build.SUPPORTED_ABIS.firstOrNull(),
            processorCount = Runtime.getRuntime().availableProcessors().takeIf { it > 0 },
            socManufacturer = readSocManufacturer(),
            socModel = readSocModel(),
            advertisedMemoryBytes = readAdvertisedMemory(memoryInfo),
            kernelTotalMemoryBytes = memoryInfo?.totalMem?.takeIf { it > 0L },
            availableMemoryBytes = memoryInfo?.availMem?.takeIf { it >= 0L },
            lowMemory = memoryInfo?.lowMemory,
            lowMemoryThresholdBytes = memoryInfo?.threshold?.takeIf { it >= 0L },
            availableInternalStorageBytes = storageStats?.first,
            totalInternalStorageBytes = storageStats?.second,
            batteryPercent = batteryInfo.first,
            chargingState = batteryInfo.second,
            thermalState = readThermalState(),
            microphonePermission = readMicrophonePermissionState(),
            wakeWordEngineStatus = EngineStatus.NOT_CONFIGURED,
            speechRecognitionStatus = EngineStatus.NOT_CONFIGURED,
            localLlmStatus = EngineStatus.NOT_CONFIGURED,
            offlineTtsStatus = EngineStatus.NOT_CONFIGURED
        )
    }

    private fun readMemoryInfo(): ActivityManager.MemoryInfo? {
        return try {
            val activityManager =
                appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    ?: return null
            ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readAdvertisedMemory(memoryInfo: ActivityManager.MemoryInfo?): Long? {
        if (memoryInfo == null) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            memoryInfo.advertisedMem.takeIf { it > 0L }
        } else {
            null
        }
    }

    private fun readSocManufacturer(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MANUFACTURER.takeUnless {
                it.isNullOrBlank() || it.equals(Build.UNKNOWN, ignoreCase = true)
            }
        } else {
            null
        }
    }

    private fun readSocModel(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeUnless {
                it.isNullOrBlank() || it.equals(Build.UNKNOWN, ignoreCase = true)
            }
        } else {
            null
        }
    }

    private fun readInternalStorageStats(): Pair<Long, Long>? {
        return try {
            val statFs = StatFs(appContext.filesDir.absolutePath)
            val available = statFs.availableBytes.takeIf { it >= 0L } ?: return null
            val total = statFs.totalBytes.takeIf { it > 0L } ?: return null
            available to total
        } catch (_: Throwable) {
            null
        }
    }

    private fun readBatteryInfo(): Pair<Int?, ChargingState> {
        return try {
            val intentFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryIntent = appContext.registerReceiver(null, intentFilter)
                ?: return null to ChargingState.UNAVAILABLE
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val percent = DiagnosticsFormatting.calculateBatteryPercent(level, scale)
            val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val chargingState = when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING -> ChargingState.CHARGING
                BatteryManager.BATTERY_STATUS_DISCHARGING -> ChargingState.DISCHARGING
                BatteryManager.BATTERY_STATUS_FULL -> ChargingState.FULL
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> ChargingState.NOT_CHARGING
                else -> ChargingState.UNAVAILABLE
            }
            percent to chargingState
        } catch (_: Throwable) {
            null to ChargingState.UNAVAILABLE
        }
    }

    private fun readThermalState(): ThermalState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return ThermalState.UNAVAILABLE
        }
        return try {
            val powerManager =
                appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    ?: return ThermalState.UNAVAILABLE
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> ThermalState.NONE
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalState.LIGHT
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalState.SEVERE
                PowerManager.THERMAL_STATUS_CRITICAL -> ThermalState.CRITICAL
                PowerManager.THERMAL_STATUS_EMERGENCY -> ThermalState.EMERGENCY
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalState.SHUTDOWN
                else -> ThermalState.UNAVAILABLE
            }
        } catch (_: Throwable) {
            ThermalState.UNAVAILABLE
        }
    }

    private fun readMicrophonePermissionState(): PermissionState {
        return try {
            val result = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO
            )
            if (result == PackageManager.PERMISSION_GRANTED) {
                PermissionState.GRANTED
            } else {
                PermissionState.NOT_GRANTED
            }
        } catch (_: Throwable) {
            PermissionState.UNAVAILABLE
        }
    }
}
