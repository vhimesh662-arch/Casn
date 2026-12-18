package com.captionstudio.data.models

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object ModelsWorkScheduler {
    private const val COMPATIBILITY_CHECK_WORK = "silent_compatibility_check"

    fun scheduleSilentChecks(context: Context) {
        val appContext = context.applicationContext
        val request = PeriodicWorkRequestBuilder<CompatibilityCheckWorker>(24, TimeUnit.HOURS)
            .addTag("silent_check")
            .build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            COMPATIBILITY_CHECK_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
