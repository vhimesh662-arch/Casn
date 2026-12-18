package com.captionstudio.data.models

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Silent periodic compatibility check. It verifies installed pack integrity
 * markers and records a local device profile; it never shows notifications or
 * interrupts the user.
 */
class CompatibilityCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        runCatching { ModelRepository.getInstance(context).verifyAllSilently() }
        runCatching {
            val profile = DeviceProfiler.read(context)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                .putInt(KEY_THERMAL, profile.thermalStatus)
                .putBoolean(KEY_HEAVY_OK, profile.canRunHeavyEngine)
                .putLong(KEY_FREE_STORAGE, profile.freeStorageBytes)
                .apply()
        }
        return Result.success()
    }

    companion object {
        const val PREFS_NAME = "compatibility_check"
        const val KEY_LAST_CHECK = "last_check_ms"
        const val KEY_THERMAL = "thermal_status"
        const val KEY_HEAVY_OK = "heavy_engine_ok"
        const val KEY_FREE_STORAGE = "free_storage_bytes"
    }
}
