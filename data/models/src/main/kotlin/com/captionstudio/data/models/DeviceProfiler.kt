package com.captionstudio.data.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.StatFs

data class DeviceProfile(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val freeStorageBytes: Long,
    val thermalStatus: Int,
    val isLowRam: Boolean,
    val canRunHeavyEngine: Boolean,
    val isOverheating: Boolean,
)

object DeviceProfiler {
    private const val GIB = 1024L * 1024L * 1024L

    fun read(context: Context): DeviceProfile {
        val appContext = context.applicationContext
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)

        val totalRam = memoryInfo.totalMem.coerceAtLeast(0L)
        val availableRam = memoryInfo.availMem.coerceAtLeast(0L)

        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } else {
            0
        }

        val freeStorage = runCatching {
            StatFs(appContext.filesDir.path).availableBytes
        }.getOrDefault(0L)

        val isOverheating = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

        val isLowRam = totalRam in 1 until 4 * GIB
        val canRunHeavyEngine = totalRam >= 6 * GIB && !isOverheating

        return DeviceProfile(
            totalRamBytes = totalRam,
            availableRamBytes = availableRam,
            freeStorageBytes = freeStorage,
            thermalStatus = thermalStatus,
            isLowRam = isLowRam,
            canRunHeavyEngine = canRunHeavyEngine,
            isOverheating = isOverheating,
        )
    }
}
