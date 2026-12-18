package com.captionstudio.app

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import com.captionstudio.data.models.ModelsWorkScheduler

class CaptionStudioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The isolated speech host process shares this Application; only the
        // main UI process should enqueue background maintenance work.
        if (isMainProcess()) {
            ModelsWorkScheduler.scheduleSilentChecks(this)
        }
    }

    private fun isMainProcess(): Boolean {
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            val pid = Process.myPid()
            runCatching {
                (getSystemService(ACTIVITY_SERVICE) as? ActivityManager)
                    ?.runningAppProcesses
                    ?.firstOrNull { it.pid == pid }
                    ?.processName
            }.getOrNull()
        }
        return current == null || current == packageName
    }
}
