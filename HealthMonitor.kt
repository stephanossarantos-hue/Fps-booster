
package com.example.fpsboost

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.view.WindowManager

data class DeviceHealth(
    val batteryTempC: Float?,
    val batteryLevel: Int,
    val isCharging: Boolean,
    val thermalStatus: Int,
    val thermalHeadroom: Float?,
    val availRamMb: Long,
    val totalRamMb: Long,
    val lowMemory: Boolean,
    val freeStorageGb: Float,
    val totalStorageGb: Float,
    val cpuCores: Int,
    val currentRefreshRate: Float
)

class HealthMonitor(private val context: Context) {

    private val powerManager =
        context.getSystemService(PowerManager::class.java)

    private val activityManager =
        context.getSystemService(ActivityManager::class.java)

    private val windowManager =
        context.getSystemService(WindowManager::class.java)

    fun readSnapshot(): DeviceHealth {
        val batteryIntent = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )

        val rawTemp = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_TEMPERATURE,
            Int.MIN_VALUE
        )

        val tempC = if (rawTemp != null && rawTemp != Int.MIN_VALUE) {
            rawTemp / 10f
        } else null

        val level = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_LEVEL, -1
        ) ?: -1

        val scale = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_SCALE, 100
        ) ?: 100

        val pct = if (level >= 0 && scale > 0) {
            (level * 100) / scale
        } else -1

        val status = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_STATUS, -1
        ) ?: -1

        val charging =
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val thermalStatus =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                powerManager?.currentThermalStatus ?: -1
            } else -1

        val headroom =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                powerManager?.getThermalHeadroom(10)
                    ?.takeIf { it.isFinite() && it >= 0f }
            } else null

        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)

        val stat = StatFs(Environment.getDataDirectory().path)

        val freeStorageGb =
            stat.availableBytes / (1024f * 1024f * 1024f)

        val totalStorageGb =
            stat.totalBytes / (1024f * 1024f * 1024f)

        @Suppress("DEPRECATION")
        val refreshRate = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display?.refreshRate ?: 60f
            } else {
                windowManager?.defaultDisplay?.refreshRate ?: 60f
            }
        } catch (_: Exception) {
            60f
        }

        return DeviceHealth(
            batteryTempC = tempC,
            batteryLevel = pct,
            isCharging = charging,
            thermalStatus = thermalStatus,
            thermalHeadroom = headroom,
            availRamMb = memInfo.availMem / (1024 * 1024),
            totalRamMb = memInfo.totalMem / (1024 * 1024),
            lowMemory = memInfo.lowMemory,
            freeStorageGb = freeStorageGb,
            totalStorageGb = totalStorageGb,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            currentRefreshRate = refreshRate
        )
    }

    fun thermalLabel(status: Int): String = when (status) {
        -1 -> "Unavailable"
        PowerManager.THERMAL_STATUS_NONE -> "Cool (None)"
        PowerManager.THERMAL_STATUS_LIGHT -> "Warm (Light)"
        PowerManager.THERMAL_STATUS_MODERATE -> "Hot (Moderate)"
        PowerManager.THERMAL_STATUS_SEVERE -> "Overheating (Severe)"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown Risk"
        else -> "Unknown"
    }

    fun isOverheating(snapshot: DeviceHealth): Boolean {
        val tempHot = (snapshot.batteryTempC ?: 0f) >= 42f

        val statusHot =
            snapshot.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE &&
            snapshot.thermalStatus != -1

        return tempHot || statusHot
    }
}
